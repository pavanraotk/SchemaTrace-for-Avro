package io.github.pavanraotk.schematrace.git;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import java.util.stream.Collectors;

/**
 * Reads a file as it was at a Git reference, without a checkout.
 *
 * <p>Only {@code rev-parse}, {@code rev-list}, {@code config --list}, {@code ls-tree}, {@code cat-file} and {@code for-each-ref} are run. These read the
 * object database: they do not touch the index or working tree, and run no hooks, filters or diff drivers. Arguments never pass through a shell.
 */
public final class GitBaselineReader {

    static final int MAX_BYTES = 8_000_000;
    private static final int MAX_VERSIONS = 500;
    private static final int MAX_TAGS = 5_000;
    /** More than Git adds around each object it prints. */
    private static final int BATCH_OVERHEAD = 200;
    /** Where released schemas are expected, most trusted first. */
    private static final List<String> MAIN_BRANCHES = List.of("refs/remotes/origin/HEAD", "refs/remotes/origin/main",
            "refs/remotes/origin/master", "refs/heads/main", "refs/heads/master");

    /** Stands in for the main branch where there is none: whatever is checked out. */
    public static final String NO_MAIN_BRANCH = "HEAD";

    public enum Failure {
        GIT_UNAVAILABLE,
        NOT_A_REPOSITORY,
        UNKNOWN_REFERENCE,
        FILE_NOT_AT_REFERENCE,
        NOT_A_REGULAR_FILE,
        TOO_LARGE,
        NOT_UTF8,
        /** Includes objects absent from a partial clone, which are never downloaded. */
        UNREADABLE,
        TIMED_OUT,
        CANCELLED
    }

    public sealed interface Result {

        /** @param commit full hash the reference resolved to */
        record Found(String reference, String commit, String repositoryPath, String text) implements Result {}

        record NotFound(Failure failure) implements Result {}
    }

    /**
     * One distinct content the file has had.
     *
     * @param label a tag, or the start of a commit hash if no tag holds this content
     * @param blob identifies the content, so it never changes
     * @param size in bytes
     */
    public record Version(String label, String commit, String blob, long size) {}

    /** Why some versions could not be listed. */
    public enum Gap { SHALLOW_CLONE, NOT_DOWNLOADED, TOO_MANY }

    public sealed interface History {

        /**
         * @param branch the main branch that was followed, or {@link #NO_MAIN_BRANCH}
         * @param versions newest first on that branch, then any found only in tags
         * @param gaps empty if every version on the branch and in the tags, at this path, is listed
         */
        record Listed(String branch, List<Version> versions, Set<Gap> gaps) implements History {}

        record Failed(Failure failure) implements History {}
    }

    private static final class GitException extends Exception {
        private final transient Failure failure;

        GitException(Failure failure) {
            super(failure.name());
            this.failure = failure;
        }
    }

    private final Path git;
    private final Duration timeout;

    /** @param git absolute path of the git executable, chosen by the caller */
    public GitBaselineReader(Path git, Duration timeout) {
        if (!git.isAbsolute()) {
            throw new IllegalArgumentException("git path must be absolute");
        }
        this.git = git;
        this.timeout = timeout;
    }

    /**
     * Blocks, so call it from a background thread.
     *
     * @param file working file whose history is wanted; its folder must exist
     * @param reference HEAD, a local branch, a tag or a commit
     */
    public Result read(Path file, String reference, BooleanSupplier cancelled) {
        // A leading dash would be read as an option. Git does not allow such reference names either.
        if (reference.isBlank() || reference.startsWith("-")) {
            return new Result.NotFound(Failure.UNKNOWN_REFERENCE);
        }
        Path folder = file.toAbsolutePath().getParent();
        try {
            // Git computes the prefix, so symbolic links and nested modules need no path arithmetic here.
            String prefix = text(run(folder, cancelled, Failure.NOT_A_REPOSITORY, "rev-parse", "--show-prefix")).strip();
            String path = prefix + file.getFileName();
            String commit = text(run(folder, cancelled, Failure.UNKNOWN_REFERENCE,
                    "rev-parse", "--verify", "--quiet", reference + "^{commit}")).strip();
            // Format: <mode> SP <type> SP <object> SP+ <size> TAB <path>
            String entry = text(run(folder, cancelled, Failure.UNREADABLE,
                    "--literal-pathspecs", "ls-tree", "-z", "-l", "--full-tree", commit, "--", path));
            if (entry.isEmpty()) {
                return new Result.NotFound(Failure.FILE_NOT_AT_REFERENCE);
            }
            String[] parts = entry.substring(0, entry.indexOf('\t')).split(" +");
            if (!parts[0].startsWith("100")) {
                return new Result.NotFound(Failure.NOT_A_REGULAR_FILE);
            }
            if (parts[3].equals("BAD")) { // The object is not in this clone.
                return new Result.NotFound(Failure.UNREADABLE);
            }
            if (Long.parseLong(parts[3]) > MAX_BYTES) {
                return new Result.NotFound(Failure.TOO_LARGE);
            }
            byte[] content = run(folder, cancelled, Failure.UNREADABLE, "cat-file", "blob", parts[2]);
            return new Result.Found(reference, commit, path, text(content));
        } catch (GitException e) {
            return new Result.NotFound(e.failure);
        }
    }

    /**
     * Local branches and tags, newest first, in a form {@link #read} accepts. Blocks. Empty if they cannot be listed, which
     * does not stop a reference being typed.
     */
    public List<String> references(Path file, BooleanSupplier cancelled) {
        try {
            // The short form keeps a heads/ or tags/ prefix when a branch and a tag share a name.
            return text(run(file.toAbsolutePath().getParent(), cancelled, Failure.NOT_A_REPOSITORY, "for-each-ref",
                    "--sort=-creatordate", "--count=1000", "--format=%(refname:short)", "refs/heads", "refs/tags"))
                    .lines().filter(name -> !name.isBlank()).toList();
        } catch (GitException e) {
            return List.of();
        }
    }

    /**
     * The branch releases are expected to come from: the remote's main branch as last fetched, else a local one, else HEAD.
     * Blocks.
     */
    public String mainBranch(Path file, BooleanSupplier cancelled) {
        try {
            return shortName(mainReference(file.toAbsolutePath().getParent(), cancelled));
        } catch (GitException e) {
            return NO_MAIN_BRANCH;
        }
    }

    private String mainReference(Path folder, BooleanSupplier cancelled) throws GitException {
        List<String> arguments = new ArrayList<>(List.of("for-each-ref", "--format=%(refname) %(symref)"));
        arguments.addAll(MAIN_BRANCHES);
        List<String> found = text(run(folder, cancelled, Failure.NOT_A_REPOSITORY, arguments.toArray(String[]::new))).lines().toList();
        for (String branch : MAIN_BRANCHES) {
            for (String line : found) {
                String[] names = line.split(" ");
                if (names[0].equals(branch)) {
                    return names.length > 1 ? names[1] : branch;
                }
            }
        }
        return NO_MAIN_BRANCH;
    }

    private static String shortName(String reference) {
        return reference.replaceFirst("^refs/(heads|remotes)/", "");
    }

    /**
     * Finds the versions of a file that were on the main branch or in any local tag. Commits inside merged branches are left
     * out, since work in progress was not released. Earlier paths of a renamed file are not followed. Blocks.
     */
    public History history(Path file, BooleanSupplier cancelled) {
        Path folder = file.toAbsolutePath().getParent();
        try {
            String path = text(run(folder, cancelled, Failure.NOT_A_REPOSITORY, "rev-parse", "--show-prefix")).strip()
                    + file.getFileName();
            if (path.indexOf('\n') >= 0) { // The queries below are separated by line breaks.
                return new History.Failed(Failure.UNREADABLE);
            }
            Set<Gap> gaps = EnumSet.noneOf(Gap.class);
            if (text(run(folder, cancelled, Failure.UNREADABLE, "rev-parse", "--is-shallow-repository")).strip().equals("true")) {
                gaps.add(Gap.SHALLOW_CLONE);
            }
            boolean partial = text(run(folder, cancelled, Failure.UNREADABLE, "config", "--name-only", "--list")).lines()
                    .anyMatch(name -> name.endsWith(".promisor") || name.equals("extensions.partialclone"));
            String branch = mainReference(folder, cancelled);
            List<String> commits = text(run(folder, cancelled, Failure.UNKNOWN_REFERENCE, "--literal-pathspecs", "rev-list",
                    "--first-parent", "--max-count=" + (MAX_TAGS + 1), branch, "--", file.getFileName().toString()))
                    .lines().toList();
            List<String> tags = text(run(folder, cancelled, Failure.UNREADABLE, "for-each-ref", "--sort=-creatordate",
                    "--count=" + (MAX_TAGS + 1), "--format=%(refname) %(refname:short)", "refs/tags")).lines().toList();
            if (commits.size() > MAX_TAGS || tags.size() > MAX_TAGS) {
                gaps.add(Gap.TOO_MANY);
            }

            List<String> queries = new ArrayList<>();
            commits.forEach(commit -> queries.add(commit + ":" + path));
            for (String tag : tags) {
                String name = tag.substring(0, tag.indexOf(' '));
                queries.add(name + ":" + path);
                queries.add(name + "^{commit}");
            }
            List<String> answers = queries.isEmpty() ? List.of() : text(execute(folder, cancelled, Failure.UNREADABLE,
                    String.join("\n", queries) + "\n", "cat-file", "--batch-check=%(objecttype) %(objectname) %(objectsize)")).lines().toList();
            if (answers.size() != queries.size()) {
                return new History.Failed(Failure.UNREADABLE);
            }

            Map<String, Version> byBlob = new LinkedHashMap<>();
            for (int i = 0; i < commits.size(); i++) {
                String commit = commits.get(i);
                String blob = object(answers.get(i), "blob");
                if (blob != null) {
                    byBlob.putIfAbsent(blob, new Version(commit.substring(0, 10), commit, blob, size(answers.get(i))));
                } else if (!text(run(folder, cancelled, Failure.UNREADABLE,
                        "--literal-pathspecs", "ls-tree", "-z", "--full-tree", commit, "--", path)).isEmpty()) {
                    gaps.add(Gap.NOT_DOWNLOADED); // Listed in the commit, so absent rather than deleted there.
                }
            }
            Set<String> tagged = new HashSet<>();
            for (int i = 0; i < tags.size(); i++) {
                String blob = object(answers.get(commits.size() + 2 * i), "blob");
                String commit = object(answers.get(commits.size() + 2 * i + 1), "commit");
                if (blob != null && commit != null) {
                    if (tagged.add(blob)) { // The newest tag holding this content names it.
                        byBlob.put(blob, new Version(tags.get(i).substring(tags.get(i).indexOf(' ') + 1), commit, blob,
                                size(answers.get(commits.size() + 2 * i))));
                    }
                } else if (partial && commit != null) {
                    gaps.add(Gap.NOT_DOWNLOADED); // Git does not say whether the file is absent or only not downloaded.
                }
            }
            List<Version> versions = List.copyOf(byBlob.values());
            if (versions.size() > MAX_VERSIONS) {
                gaps.add(Gap.TOO_MANY);
                versions = versions.subList(0, MAX_VERSIONS);
            }
            return new History.Listed(shortName(branch), versions, gaps);
        } catch (GitException e) {
            return new History.Failed(e.failure);
        }
    }

    private static String object(String answer, String type) {
        return answer.startsWith(type + " ") ? answer.split(" ")[1] : null;
    }

    private static long size(String answer) {
        return Long.parseLong(answer.split(" ")[2]);
    }

    /**
     * Reads versions {@link #history} listed, in the same order. Starting Git once for each would take seconds for a long
     * history, so one process reads as many as fit in {@link #MAX_BYTES}. Blocks.
     */
    public List<Result> read(Path file, List<Version> versions, BooleanSupplier cancelled) {
        List<Result> results = new ArrayList<>();
        List<Version> batch = new ArrayList<>();
        long size = 0;
        for (Version version : versions) {
            long needed = version.size() + BATCH_OVERHEAD;
            if (!batch.isEmpty() && size + needed > MAX_BYTES) {
                results.addAll(readBatch(file, batch, cancelled));
                batch.clear();
                size = 0;
            }
            batch.add(version);
            size += needed;
        }
        results.addAll(readBatch(file, batch, cancelled));
        return results;
    }

    private List<Result> readBatch(Path file, List<Version> versions, BooleanSupplier cancelled) {
        if (versions.size() == 1) {
            return List.of(read(file, versions.getFirst(), cancelled));
        }
        if (versions.isEmpty()) {
            return List.of();
        }
        List<Result> results = new ArrayList<>();
        try {
            String blobs = versions.stream().map(Version::blob).collect(Collectors.joining("\n", "", "\n"));
            // Each answer: <object> SP <type> SP <size> LF <content> LF, or <object> SP missing LF
            byte[] output = execute(file.toAbsolutePath().getParent(), cancelled, Failure.UNREADABLE, blobs, "cat-file", "--batch");
            int at = 0;
            for (Version version : versions) {
                int end = at;
                while (end < output.length && output[end] != '\n') {
                    end++;
                }
                String header = new String(output, at, end - at, StandardCharsets.US_ASCII);
                at = end + 1;
                if (!header.equals(version.blob() + " blob " + version.size())) {
                    if (!header.equals(version.blob() + " missing")) {
                        throw new GitException(Failure.UNREADABLE); // What follows cannot be told apart.
                    }
                    results.add(new Result.NotFound(Failure.UNREADABLE));
                    continue;
                }
                int length = Math.toIntExact(version.size());
                if (at + length >= output.length) {
                    throw new GitException(Failure.UNREADABLE);
                }
                results.add(found(file, version, Arrays.copyOfRange(output, at, at + length)));
                at += length + 1;
            }
            return results;
        } catch (GitException e) {
            return versions.stream().<Result>map(version -> new Result.NotFound(e.failure)).toList();
        }
    }

    private static Result found(Path file, Version version, byte[] content) {
        try {
            return new Result.Found(version.label(), version.commit(), file.getFileName().toString(), text(content));
        } catch (GitException e) {
            return new Result.NotFound(e.failure);
        }
    }

    private Result read(Path file, Version version, BooleanSupplier cancelled) {
        if (version.size() > MAX_BYTES) {
            return new Result.NotFound(Failure.TOO_LARGE);
        }
        try {
            byte[] content = run(file.toAbsolutePath().getParent(), cancelled, Failure.UNREADABLE, "cat-file", "blob", version.blob());
            return found(file, version, content);
        } catch (GitException e) {
            return new Result.NotFound(e.failure);
        }
    }

    private static String text(byte[] bytes) throws GitException {
        try {
            return StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString();
        } catch (CharacterCodingException e) {
            throw new GitException(Failure.NOT_UTF8);
        }
    }

    private byte[] run(Path folder, BooleanSupplier cancelled, Failure onError, String... arguments) throws GitException {
        return execute(folder, cancelled, onError, "", arguments);
    }

    private byte[] execute(Path folder, BooleanSupplier cancelled, Failure onError, String input, String... arguments)
            throws GitException {
        List<String> command = new ArrayList<>(List.of(git.toString()));
        command.addAll(List.of(arguments));
        ProcessBuilder builder = new ProcessBuilder(command)
                .directory(folder.toFile())
                .redirectError(ProcessBuilder.Redirect.DISCARD);
        Map<String, String> environment = builder.environment();
        // Inherited settings such as GIT_DIR could point at another repository.
        environment.keySet().removeIf(name -> name.startsWith("GIT_"));
        environment.put("GIT_OPTIONAL_LOCKS", "0");
        environment.put("GIT_TERMINAL_PROMPT", "0");
        // In a partial clone, reading a missing object downloads it. The first setting stops that from Git 2.45;
        // the second allows no transport at all, which also covers older versions.
        environment.put("GIT_NO_LAZY_FETCH", "1");
        environment.put("GIT_ALLOW_PROTOCOL", "none");

        Process process;
        try {
            process = builder.start();
        } catch (IOException e) {
            throw new GitException(folder.toFile().isDirectory() ? Failure.GIT_UNAVAILABLE : Failure.NOT_A_REPOSITORY);
        }
        try {
            CompletableFuture<byte[]> output = read(process.getInputStream());
            write(process.getOutputStream(), input);
            long deadline = System.nanoTime() + timeout.toNanos();
            while (!process.waitFor(50, TimeUnit.MILLISECONDS)) {
                if (cancelled.getAsBoolean()) {
                    throw new GitException(Failure.CANCELLED);
                }
                if (System.nanoTime() > deadline) {
                    throw new GitException(Failure.TIMED_OUT);
                }
            }
            byte[] bytes = output.join();
            if (cancelled.getAsBoolean()) {
                throw new GitException(Failure.CANCELLED);
            }
            if (process.exitValue() != 0) {
                throw new GitException(onError);
            }
            return bytes;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new GitException(Failure.CANCELLED);
        } catch (IOException | CompletionException e) {
            throw new GitException(Failure.UNREADABLE);
        } finally {
            stop(process);
        }
    }

    /**
     * Stops Git and anything it started, if it is still running. Once a process has ended, its number says nothing: Windows
     * reuses numbers, and remembers a parent's number after the parent is gone. Java would then report unrelated programs,
     * whose dead parent once had this number, as descendants.
     */
    static void stop(Process process) {
        Instant started = process.info().startInstant().orElse(null);
        if (!process.isAlive()) {
            return;
        }
        if (started != null) {
            // Checked again here, because Git may end at any moment.
            process.descendants()
                    .filter(child -> child.info().startInstant().map(each -> !each.isBefore(started)).orElse(false))
                    .forEach(ProcessHandle::destroyForcibly);
        }
        process.destroyForcibly();
    }

    /** On its own thread, because a process that stops reading would block the writer. */
    private static void write(OutputStream stream, String input) throws IOException {
        if (input.isEmpty()) {
            stream.close();
            return;
        }
        Thread.ofVirtual().start(() -> {
            try (stream) {
                stream.write(input.getBytes(StandardCharsets.UTF_8));
            } catch (IOException e) {
                // The process ended early. Its exit code or short output reports that.
            }
        });
    }

    private static CompletableFuture<byte[]> read(InputStream stream) {
        CompletableFuture<byte[]> result = new CompletableFuture<>();
        Thread.ofVirtual().start(() -> {
            try (stream) {
                byte[] bytes = stream.readNBytes(MAX_BYTES + 1);
                if (bytes.length > MAX_BYTES) {
                    throw new IOException("Output too large");
                }
                result.complete(bytes);
            } catch (IOException e) {
                result.completeExceptionally(e);
            }
        });
        return result;
    }
}

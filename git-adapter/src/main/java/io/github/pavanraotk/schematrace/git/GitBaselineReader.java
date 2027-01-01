package io.github.pavanraotk.schematrace.git;

import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;

/**
 * Reads a file as it was at a Git reference, without a checkout.
 *
 * <p>Only {@code rev-parse}, {@code ls-tree}, {@code cat-file} and {@code for-each-ref} are run. These read the object database: they do not touch
 * the index or working tree, and run no hooks, filters or diff drivers. Arguments never pass through a shell.
 */
public final class GitBaselineReader {

    static final int MAX_BYTES = 8_000_000;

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

    private static String text(byte[] bytes) throws GitException {
        try {
            return StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString();
        } catch (CharacterCodingException e) {
            throw new GitException(Failure.NOT_UTF8);
        }
    }

    private byte[] run(Path folder, BooleanSupplier cancelled, Failure onError, String... arguments) throws GitException {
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
            process.getOutputStream().close();
            CompletableFuture<byte[]> output = read(process.getInputStream());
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
            process.descendants().forEach(ProcessHandle::destroyForcibly);
            process.destroyForcibly();
        }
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

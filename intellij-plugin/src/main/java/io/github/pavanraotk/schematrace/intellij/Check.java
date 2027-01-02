package io.github.pavanraotk.schematrace.intellij;

import io.github.pavanraotk.schematrace.core.CompatibilityAnalyzer;
import io.github.pavanraotk.schematrace.core.CompatibilityPolicy;
import io.github.pavanraotk.schematrace.core.HistoryResult;
import io.github.pavanraotk.schematrace.core.ParseResult;
import io.github.pavanraotk.schematrace.core.PolicyFile;
import io.github.pavanraotk.schematrace.core.SchemaReader;
import io.github.pavanraotk.schematrace.git.GitBaselineReader;
import io.github.pavanraotk.schematrace.git.GitBaselineReader.Failure;
import io.github.pavanraotk.schematrace.git.GitBaselineReader.Gap;
import io.github.pavanraotk.schematrace.git.GitBaselineReader.History;
import io.github.pavanraotk.schematrace.git.GitBaselineReader.Result;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.BiConsumer;
import java.util.function.BooleanSupplier;
import org.jetbrains.annotations.Nullable;

/** One run: reads the policy file and the selected versions, and judges the candidate. Blocks, so never run it on the UI thread. */
final class Check {

    /** Stands for versions that exist or may exist but could not be listed. */
    static final String OTHER_VERSIONS = "Other versions";

    /**
     * @param text the candidate as it is in the editor, saved or not
     * @param policyFile the project's policy file, which may not exist
     * @param chosen a policy picked in the tool window but not saved for the team
     * @param single empty to compare with the main branch
     * @param several empty to find the versions in Git
     * @param git null if Git may not be run or was not found, as explained by {@code gitProblem}
     */
    record Request(Path file, String text, @Nullable Path policyFile, Optional<CompatibilityPolicy> chosen,
            String single, List<String> several, @Nullable GitBaselineReader git, String gitProblem) {}

    /** @param commit null if the version could not be read */
    record Source(String reference, @Nullable String commit, @Nullable String text) {}

    /**
     * @param sources what each version in the result was read from, in the same order
     * @param foundIn the main branch whose history and tags gave the versions, or null if the user picked them
     * @param noMainBranch whether what is checked out was used because there is no main branch
     */
    record Outcome(Path file, String candidate, Optional<CompatibilityPolicy> saved, boolean policyFileUnclear,
            HistoryResult result, List<Source> sources, List<String> references, @Nullable String foundIn,
            boolean noMainBranch) {}

    /** In characters. Enough for hundreds of versions of a large schema. */
    private static final int CACHED_TEXT = 16_000_000;
    /** Old versions by Git object name. That name is a hash of the content, so an entry can never be out of date. */
    private static final Map<String, String> TEXTS = new LinkedHashMap<>(16, 0.75f, true);
    private static int cached;

    private Check() {}

    static Outcome run(Request request, BooleanSupplier cancelled) {
        String policyText = readPolicyFile(request.policyFile());
        Optional<CompatibilityPolicy> saved = policyText == null ? Optional.empty() : PolicyFile.read(policyText);
        Optional<CompatibilityPolicy> policy = request.chosen().or(() -> saved);
        boolean transitive = policy.map(CompatibilityPolicy::transitive).orElse(false);

        ParseResult candidate = SchemaReader.read(request.text());
        List<HistoryResult.Compared> compared = new ArrayList<>();
        List<Source> sources = new ArrayList<>();
        BiConsumer<String, Result> compare = (reference, read) -> {
            ParseResult baseline;
            if (read instanceof Result.Found found) {
                baseline = SchemaReader.read(found.text());
                sources.add(new Source(reference, found.commit(), found.text()));
            } else {
                baseline = ParseResult.unavailable(
                        read instanceof Result.NotFound missing ? describe(missing.failure()) : request.gitProblem());
                sources.add(new Source(reference, null, null));
            }
            compared.add(new HistoryResult.Compared(reference, CompatibilityAnalyzer.analyze(baseline, candidate)));
        };
        GitBaselineReader git = request.git();
        String foundIn = null;
        if (transitive && request.several().isEmpty()) {
            History history = git == null ? null : git.history(request.file(), cancelled);
            if (history instanceof History.Listed listed) {
                foundIn = listed.branch();
                List<Result> read = read(git, request.file(), listed.versions(), cancelled);
                for (int i = 0; i < read.size() && !cancelled.getAsBoolean(); i++) {
                    compare.accept(listed.versions().get(i).label(), read.get(i));
                }
                // A version that is known to be missing counts as one that could not be read, so this cannot pass.
                for (Gap gap : listed.gaps()) {
                    sources.add(new Source(OTHER_VERSIONS, null, null));
                    compared.add(new HistoryResult.Compared(OTHER_VERSIONS,
                            CompatibilityAnalyzer.analyze(ParseResult.unavailable(describe(gap)), candidate)));
                }
            } else {
                compare.accept(OTHER_VERSIONS, history instanceof History.Failed failed ? new Result.NotFound(failed.failure()) : null);
            }
        } else {
            String single = !request.single().isEmpty() ? request.single()
                    : git == null ? "HEAD" : git.mainBranch(request.file(), cancelled);
            for (String reference : transitive ? request.several() : List.of(single)) {
                if (cancelled.getAsBoolean()) {
                    break;
                }
                compare.accept(reference, git == null ? null : git.read(request.file(), reference, cancelled));
            }
        }
        boolean noMainBranch = GitBaselineReader.NO_MAIN_BRANCH.equals(foundIn) || !transitive && git != null
                && request.single().isEmpty() && sources.stream().anyMatch(source -> source.commit() != null
                        && source.reference().equals(GitBaselineReader.NO_MAIN_BRANCH));
        List<String> references = request.git() == null ? List.of() : request.git().references(request.file(), cancelled);
        return new Outcome(request.file(), request.text(), saved, policyText != null && saved.isEmpty(),
                HistoryResult.evaluate(policy, compared), List.copyOf(sources), references, foundIn, noMainBranch);
    }

    private static List<Result> read(
            GitBaselineReader git, Path file, List<GitBaselineReader.Version> versions, BooleanSupplier cancelled) {
        Map<String, Result> results = new HashMap<>();
        synchronized (TEXTS) {
            for (GitBaselineReader.Version version : versions) {
                String known = TEXTS.get(version.blob());
                if (known != null) {
                    results.put(version.blob(),
                            new Result.Found(version.label(), version.commit(), file.getFileName().toString(), known));
                }
            }
        }
        List<GitBaselineReader.Version> unread = versions.stream().filter(version -> !results.containsKey(version.blob())).toList();
        List<Result> read = git.read(file, unread, cancelled);
        for (int i = 0; i < unread.size(); i++) {
            results.put(unread.get(i).blob(), read.get(i));
            if (read.get(i) instanceof Result.Found found) {
                remember(unread.get(i).blob(), found.text());
            }
        }
        return versions.stream().map(version -> results.get(version.blob())).toList();
    }

    private static void remember(String blob, String text) {
        synchronized (TEXTS) {
            if (TEXTS.putIfAbsent(blob, text) == null) {
                cached += text.length();
            }
            Iterator<String> oldest = TEXTS.values().iterator();
            while (cached > CACHED_TEXT) {
                cached -= oldest.next().length();
                oldest.remove();
            }
        }
    }

    /** Null if there is no such file. A file that cannot be read counts as unclear rather than absent. */
    private static @Nullable String readPolicyFile(@Nullable Path file) {
        if (file == null || !Files.isRegularFile(file)) {
            return null;
        }
        try {
            return Files.size(file) > 100_000 ? "" : Files.readString(file);
        } catch (IOException e) {
            return "";
        }
    }

    private static String describe(Gap gap) {
        return switch (gap) {
            case SHALLOW_CLONE -> "This is a shallow clone, so older versions may be missing. Nothing is fetched.";
            case NOT_DOWNLOADED -> "Some versions have not been downloaded to this clone. Nothing is fetched.";
            case TOO_MANY -> "There are more versions than can be checked at once. Choose the versions that matter.";
        };
    }

    private static String describe(Failure failure) {
        return switch (failure) {
            case GIT_UNAVAILABLE -> "Git could not be started.";
            case NOT_A_REPOSITORY -> "The schema is not in a Git repository that can be read.";
            case UNKNOWN_REFERENCE -> "No local branch, tag or commit has this name. Nothing is fetched.";
            case FILE_NOT_AT_REFERENCE -> "The schema does not exist at this path in this version.";
            case NOT_A_REGULAR_FILE -> "The path is not an ordinary file in this version.";
            case TOO_LARGE -> "The file is too large in this version.";
            case NOT_UTF8 -> "The file is not UTF-8 text in this version.";
            case UNREADABLE -> "Git could not read this version. It may not have been downloaded.";
            case TIMED_OUT -> "Git took too long to answer.";
            case CANCELLED -> "The check was cancelled.";
        };
    }
}

package io.github.pavanraotk.schematrace.intellij;

import io.github.pavanraotk.schematrace.core.CompatibilityAnalyzer;
import io.github.pavanraotk.schematrace.core.CompatibilityPolicy;
import io.github.pavanraotk.schematrace.core.HistoryResult;
import io.github.pavanraotk.schematrace.core.ParseResult;
import io.github.pavanraotk.schematrace.core.PolicyFile;
import io.github.pavanraotk.schematrace.core.SchemaReader;
import io.github.pavanraotk.schematrace.git.GitBaselineReader;
import io.github.pavanraotk.schematrace.git.GitBaselineReader.Failure;
import io.github.pavanraotk.schematrace.git.GitBaselineReader.Result;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.function.BooleanSupplier;
import org.jetbrains.annotations.Nullable;

/** One run: reads the policy file and the selected versions, and judges the candidate. Blocks, so never run it on the UI thread. */
final class Check {

    /**
     * @param text the candidate as it is in the editor, saved or not
     * @param policyFile the project's policy file, which may not exist
     * @param chosen a policy picked in the tool window but not saved for the team
     * @param git null if Git may not be run or was not found, as explained by {@code gitProblem}
     */
    record Request(Path file, String text, @Nullable Path policyFile, Optional<CompatibilityPolicy> chosen,
            String single, List<String> several, @Nullable GitBaselineReader git, String gitProblem) {}

    /** @param commit null if the version could not be read */
    record Source(String reference, @Nullable String commit, @Nullable String text) {}

    /** @param sources what each version in the result was read from, in the same order */
    record Outcome(Path file, String candidate, Optional<CompatibilityPolicy> saved, boolean policyFileUnclear,
            HistoryResult result, List<Source> sources, List<String> references) {}

    private Check() {}

    static Outcome run(Request request, BooleanSupplier cancelled) {
        String policyText = readPolicyFile(request.policyFile());
        Optional<CompatibilityPolicy> saved = policyText == null ? Optional.empty() : PolicyFile.read(policyText);
        Optional<CompatibilityPolicy> policy = request.chosen().or(() -> saved);
        boolean transitive = policy.map(CompatibilityPolicy::transitive).orElse(false);

        ParseResult candidate = SchemaReader.read(request.text());
        List<HistoryResult.Compared> compared = new ArrayList<>();
        List<Source> sources = new ArrayList<>();
        for (String reference : transitive ? request.several() : List.of(request.single())) {
            if (cancelled.getAsBoolean()) {
                break;
            }
            Result read = request.git() == null ? null : request.git().read(request.file(), reference, cancelled);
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
        }
        List<String> references = request.git() == null ? List.of() : request.git().references(request.file(), cancelled);
        return new Outcome(request.file(), request.text(), saved, policyText != null && saved.isEmpty(),
                HistoryResult.evaluate(policy, compared), List.copyOf(sources), references);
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

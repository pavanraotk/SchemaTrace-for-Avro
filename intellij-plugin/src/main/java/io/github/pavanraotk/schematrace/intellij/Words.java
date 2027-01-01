package io.github.pavanraotk.schematrace.intellij;

import io.github.pavanraotk.schematrace.core.PolicyResult;
import io.github.pavanraotk.schematrace.core.Verdict;

/** How verdicts and commits are written in the tool window. */
final class Words {

    private Words() {}

    static String of(Verdict verdict) {
        return switch (verdict) {
            case COMPATIBLE -> "Compatible";
            case INCOMPATIBLE -> "Incompatible";
            case UNKNOWN -> "Unknown";
        };
    }

    static String of(PolicyResult.Verdict verdict) {
        return verdict.name().replace('_', ' ');
    }

    static String shortCommit(String commit) {
        return commit.substring(0, Math.min(8, commit.length()));
    }
}

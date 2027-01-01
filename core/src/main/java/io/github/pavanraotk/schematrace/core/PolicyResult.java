package io.github.pavanraotk.schematrace.core;

import java.util.List;
import java.util.Locale;
import java.util.Optional;

/**
 * An analysis judged against the team's policy. It adds a verdict and never alters the analysis, whose other failures,
 * warnings and unknown reasons must still be shown.
 *
 * @param policy empty if none has been chosen
 * @param violations failures in a direction the policy requires, explained in terms of the policy
 */
public record PolicyResult(
        Optional<CompatibilityPolicy> policy, Verdict verdict, List<Violation> violations, Analysis analysis) {

    public enum Verdict {
        PASS,
        FAIL,
        UNKNOWN,
        NOT_ENFORCED,
        NOT_CONFIGURED
    }

    public record Violation(Finding finding, String explanation) {}

    public static PolicyResult evaluate(Optional<CompatibilityPolicy> policy, Analysis analysis) {
        if (policy.isEmpty()) {
            return new PolicyResult(policy, Verdict.NOT_CONFIGURED, List.of(), analysis);
        }
        CompatibilityPolicy required = policy.get();
        Verdict verdict = switch (required) {
            case BACKWARD, BACKWARD_TRANSITIVE -> judge(analysis.backward());
            case FORWARD, FORWARD_TRANSITIVE -> judge(analysis.forward());
            case FULL, FULL_TRANSITIVE -> judge(analysis.full());
            case NONE -> Verdict.NOT_ENFORCED;
        };
        List<Violation> violations = analysis.findings().stream()
                .filter(finding -> required.requires(finding.direction()))
                .map(finding -> new Violation(finding, explain(required, finding)))
                .toList();
        return new PolicyResult(policy, verdict, violations, analysis);
    }

    private static Verdict judge(io.github.pavanraotk.schematrace.core.Verdict compatibility) {
        return switch (compatibility) {
            case COMPATIBLE -> Verdict.PASS;
            case INCOMPATIBLE -> Verdict.FAIL;
            case UNKNOWN -> Verdict.UNKNOWN;
        };
    }

    private static String explain(CompatibilityPolicy policy, Finding finding) {
        String direction = policy.requires(Direction.BACKWARD) && policy.requires(Direction.FORWARD)
                ? " in the " + finding.direction().name().toLowerCase(Locale.ROOT) + " direction"
                : "";
        String cause = finding.explanation();
        return policy + " compatibility failed" + direction + " because "
                + Character.toLowerCase(cause.charAt(0)) + cause.substring(1);
    }
}

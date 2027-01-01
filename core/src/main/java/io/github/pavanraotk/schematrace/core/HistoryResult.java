package io.github.pavanraotk.schematrace.core;

import java.util.List;
import java.util.Optional;
import java.util.function.Function;

/**
 * One candidate judged against every selected version. It speaks only for those versions: whether they are all the versions in
 * use cannot be known here.
 */
public record HistoryResult(Optional<CompatibilityPolicy> policy, PolicyResult.Verdict verdict, List<Version> versions) {

    /** @param label how the user selected this version, such as a tag */
    public record Version(String label, PolicyResult result) {}

    public record Compared(String label, Analysis analysis) {}

    /** @param compared one entry per selected version, including those that could not be read */
    public static HistoryResult evaluate(Optional<CompatibilityPolicy> policy, List<Compared> compared) {
        if (compared.size() > 1 && !policy.map(CompatibilityPolicy::transitive).orElse(false)) {
            throw new IllegalArgumentException("Only a transitive policy covers several versions");
        }
        List<Version> versions = compared.stream()
                .map(each -> new Version(each.label(), PolicyResult.evaluate(policy, each.analysis())))
                .toList();
        return new HistoryResult(policy, judge(policy, versions), versions);
    }

    private static PolicyResult.Verdict judge(Optional<CompatibilityPolicy> policy, List<Version> versions) {
        if (policy.isEmpty()) {
            return PolicyResult.Verdict.NOT_CONFIGURED;
        }
        if (policy.get() == CompatibilityPolicy.NONE) {
            return PolicyResult.Verdict.NOT_ENFORCED;
        }
        List<PolicyResult.Verdict> verdicts = versions.stream().map(version -> version.result().verdict()).toList();
        if (verdicts.contains(PolicyResult.Verdict.FAIL)) {
            return PolicyResult.Verdict.FAIL;
        }
        // Nothing to compare with is not a pass.
        return verdicts.isEmpty() || verdicts.contains(PolicyResult.Verdict.UNKNOWN)
                ? PolicyResult.Verdict.UNKNOWN : PolicyResult.Verdict.PASS;
    }

    public Verdict backward() {
        return combined(Analysis::backward);
    }

    public Verdict forward() {
        return combined(Analysis::forward);
    }

    public Verdict full() {
        return combined(Analysis::full);
    }

    private Verdict combined(Function<Analysis, Verdict> direction) {
        return versions.stream().map(version -> direction.apply(version.result().analysis()))
                .reduce(Verdict::and).orElse(Verdict.UNKNOWN);
    }
}

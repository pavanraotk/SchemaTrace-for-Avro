package io.github.pavanraotk.schematrace.intellij;

import com.intellij.icons.AllIcons;
import io.github.pavanraotk.schematrace.core.Analysis;
import io.github.pavanraotk.schematrace.core.CompatibilityPolicy;
import io.github.pavanraotk.schematrace.core.Difference;
import io.github.pavanraotk.schematrace.core.Difference.Step;
import io.github.pavanraotk.schematrace.core.Direction;
import io.github.pavanraotk.schematrace.core.Finding;
import io.github.pavanraotk.schematrace.core.HistoryResult;
import io.github.pavanraotk.schematrace.core.PolicyResult;
import io.github.pavanraotk.schematrace.core.SourcePosition;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.stream.Collectors;
import javax.swing.Icon;
import org.jetbrains.annotations.Nullable;

/**
 * One explanation or change.
 *
 * @param text complete on its own, naming the version and path
 * @param shortText for the structure view, where the groups around it name the version and path
 * @param path null if it is about the version as a whole
 * @param place the levels that lead to a change; empty for anything else
 * @param version index of the version it is about
 * @param reader which of the two schemas {@code position} refers to
 * @param position null if there is no exact line
 */
record Line(Category category, String text, String shortText, @Nullable String path, List<Step> place, int version,
        @Nullable Direction reader, @Nullable SourcePosition position) {

    /** Most serious first. */
    enum Category {
        VIOLATION(AllIcons.General.Error, "breaking"),
        UNKNOWN(AllIcons.General.QuestionDialog, "unknown"),
        RISK(AllIcons.General.Warning, "semantic risk"),
        /** No policy has been chosen, so it is not known whether this matters. */
        UNJUDGED_BREAK(AllIcons.General.Information, "breaking"),
        /** Breaks only a direction the policy does not require. */
        OTHER_BREAK(AllIcons.General.Information, "breaking, not required by the policy"),
        COMPATIBLE(AllIcons.General.InspectionsOK, "compatible");

        final Icon icon;
        final String label;

        Category(Icon icon, String label) {
            this.icon = icon;
            this.label = label;
        }
    }

    static final String COMPATIBLE = "Compatible — no known semantic risk";

    /** Searches names and paths only. Lines without a path say that something could not be checked, so no search hides them. */
    boolean matches(String query) {
        String wanted = query.toLowerCase(Locale.ROOT);
        return path == null || path.toLowerCase(Locale.ROOT).contains(wanted) || place.stream().anyMatch(step ->
                step.previousName() != null && step.previousName().toLowerCase(Locale.ROOT).contains(wanted)
                        || step.level() == Difference.Level.BRANCH && step.name().toLowerCase(Locale.ROOT).contains(wanted));
    }

    /** Policy failures first, then risks the verdict does not cover, then gaps, then failures outside the policy. */
    static List<Line> of(HistoryResult result, int version) {
        HistoryResult.Version compared = result.versions().get(version);
        Analysis analysis = compared.result().analysis();
        String prefix = compared.label() + ": ";
        List<Line> lines = new ArrayList<>();
        List<Finding> violations = new ArrayList<>();
        for (PolicyResult.Violation violation : compared.result().violations()) {
            violations.add(violation.finding());
            lines.add(finding(Category.VIOLATION, prefix + violation.explanation(), version, violation.finding()));
        }
        analysis.warnings().forEach(warning -> lines.add(problem(Category.RISK,
                prefix + "Semantic risk at " + warning.path() + ". " + warning.message(), warning.path(), version, null, null)));
        analysis.unknownReasons().forEach(reason -> lines.add(unknown(prefix, reason, version)));
        analysis.findings().stream().filter(finding -> !violations.contains(finding)).forEach(finding -> lines.add(finding(
                Category.OTHER_BREAK,
                prefix + "Not required by the policy: " + finding.direction() + " fails. " + finding.explanation(), version, finding)));
        return lines;
    }

    /** Every change, each with its effect. */
    static List<Line> changes(HistoryResult result, int version) {
        HistoryResult.Version compared = result.versions().get(version);
        Analysis analysis = compared.result().analysis();
        String prefix = compared.label() + ": ";
        List<Line> lines = new ArrayList<>();
        // Without these, a version that could not be read would look unchanged.
        analysis.unknownReasons().forEach(reason -> lines.add(unknown(prefix, reason, version)));
        for (Difference difference : analysis.differences()) {
            boolean required = result.policy().isPresent() && difference.breaks().stream().anyMatch(result.policy().get()::requires);
            Category category = switch (difference.effect()) {
                case BREAKING -> result.policy().isEmpty() ? Category.UNJUDGED_BREAK
                        : required ? Category.VIOLATION : Category.OTHER_BREAK;
                case RISK -> Category.RISK;
                case HARMLESS -> Category.COMPATIBLE;
                case UNKNOWN -> Category.UNKNOWN;
            };
            Direction side = difference.inBaseline() ? Direction.FORWARD : Direction.BACKWARD;
            String effect = effect(difference, result.policy(), required) + ". ";
            String change = difference.description() + "." + (difference.position() == null
                    ? "" : " (" + side.reader() + " line " + difference.position().line() + ")");
            lines.add(new Line(category, prefix + effect + difference.path() + ": " + change, effect + change,
                    difference.path(), difference.place(), version, side, difference.position()));
        }
        return lines;
    }

    private static String effect(Difference difference, Optional<CompatibilityPolicy> policy, boolean required) {
        return switch (difference.effect()) {
            case BREAKING -> "Breaks " + difference.breaks().stream().sorted().map(Enum::name).collect(Collectors.joining(" and "))
                    + (required || policy.isEmpty() ? "" : ", which the policy does not require");
            case RISK -> "Semantic risk";
            case HARMLESS -> COMPATIBLE;
            case UNKNOWN -> "Effect unknown";
        };
    }

    private static Line finding(Category category, String text, int version, Finding finding) {
        String where = finding.position() == null
                ? " Path: " + finding.path() + "."
                : " (" + finding.direction().reader() + " line " + finding.position().line() + ")";
        return problem(category, text + where, finding.path(), version, finding.direction(), finding.position());
    }

    private static Line unknown(String prefix, String reason, int version) {
        String text = "Unknown. " + reason;
        return new Line(Category.UNKNOWN, prefix + text, text, null, List.of(), version, null, null);
    }

    private static Line problem(Category category, String text, String path, int version, Direction reader, SourcePosition position) {
        return new Line(category, text, text, path, List.of(), version, reader, position);
    }
}

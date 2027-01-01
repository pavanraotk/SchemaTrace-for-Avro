package io.github.pavanraotk.schematrace.intellij;

import com.intellij.icons.AllIcons;
import io.github.pavanraotk.schematrace.core.Analysis;
import io.github.pavanraotk.schematrace.core.Direction;
import io.github.pavanraotk.schematrace.core.Finding;
import io.github.pavanraotk.schematrace.core.HistoryResult;
import io.github.pavanraotk.schematrace.core.PolicyResult;
import io.github.pavanraotk.schematrace.core.SourcePosition;
import java.util.ArrayList;
import java.util.List;
import javax.swing.Icon;
import org.jetbrains.annotations.Nullable;

/**
 * One explanation.
 *
 * @param version index of the version it is about
 * @param reader which of the two schemas {@code position} refers to
 * @param position null if there is no exact line
 */
record Line(Icon icon, String text, int version, @Nullable Direction reader, @Nullable SourcePosition position) {

    /** Policy failures first, then risks the verdict does not cover, then gaps, then failures outside the policy. */
    static List<Line> of(HistoryResult result, int version) {
        HistoryResult.Version compared = result.versions().get(version);
        Analysis analysis = compared.result().analysis();
        String prefix = compared.label() + ": ";
        List<Line> lines = new ArrayList<>();
        List<Finding> violations = new ArrayList<>();
        for (PolicyResult.Violation violation : compared.result().violations()) {
            violations.add(violation.finding());
            lines.add(finding(AllIcons.General.Error, prefix + violation.explanation(), version, violation.finding()));
        }
        analysis.warnings().forEach(warning -> lines.add(new Line(AllIcons.General.Warning,
                prefix + "Semantic risk at " + warning.path() + ". " + warning.message(), version, null, null)));
        analysis.unknownReasons().forEach(reason -> lines.add(
                new Line(AllIcons.General.QuestionDialog, prefix + "Unknown. " + reason, version, null, null)));
        analysis.findings().stream().filter(finding -> !violations.contains(finding)).forEach(finding -> lines.add(finding(
                AllIcons.General.Information,
                prefix + "Not required by the policy: " + finding.direction() + " fails. " + finding.explanation(), version, finding)));
        return lines;
    }

    private static Line finding(Icon icon, String text, int version, Finding finding) {
        String where = finding.position() == null
                ? " Path: " + finding.path() + "."
                : " (" + finding.direction().reader() + " line " + finding.position().line() + ")";
        return new Line(icon, text + where, version, finding.direction(), finding.position());
    }
}

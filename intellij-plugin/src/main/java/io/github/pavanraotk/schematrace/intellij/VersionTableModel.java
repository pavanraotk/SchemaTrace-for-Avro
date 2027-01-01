package io.github.pavanraotk.schematrace.intellij;

import io.github.pavanraotk.schematrace.core.Analysis;
import io.github.pavanraotk.schematrace.core.HistoryResult;
import java.util.List;
import javax.swing.table.AbstractTableModel;
import org.jetbrains.annotations.Nullable;

/** One row for each version checked. */
final class VersionTableModel extends AbstractTableModel {

    private static final List<String> COLUMNS = List.of("Version", "Commit", "Backward", "Forward", "Full", "Policy", "Risks");

    private Check.Outcome outcome;

    /** Wide enough for "Incompatible" and "NOT CONFIGURED". Long branch names are cut off first. */
    static int width(int column) {
        return switch (column) {
            case 1 -> 75;
            case 5 -> 120;
            case 6 -> 50;
            default -> 95;
        };
    }

    void show(@Nullable Check.Outcome shown) {
        outcome = shown;
        fireTableDataChanged();
    }

    @Override
    public int getRowCount() {
        return outcome == null ? 0 : outcome.result().versions().size();
    }

    @Override
    public int getColumnCount() {
        return COLUMNS.size();
    }

    @Override
    public String getColumnName(int column) {
        return COLUMNS.get(column);
    }

    @Override
    public Object getValueAt(int row, int column) {
        HistoryResult.Version version = outcome.result().versions().get(row);
        Analysis analysis = version.result().analysis();
        String commit = outcome.sources().get(row).commit();
        return switch (column) {
            case 0 -> version.label();
            case 1 -> commit == null ? "—" : Words.shortCommit(commit);
            case 2 -> Words.of(analysis.backward());
            case 3 -> Words.of(analysis.forward());
            case 4 -> Words.of(analysis.full());
            case 5 -> Words.of(version.result().verdict());
            default -> analysis.warnings().isEmpty() ? "" : String.valueOf(analysis.warnings().size());
        };
    }
}

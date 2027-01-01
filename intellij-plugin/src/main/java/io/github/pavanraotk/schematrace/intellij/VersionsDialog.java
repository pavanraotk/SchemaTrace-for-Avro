package io.github.pavanraotk.schematrace.intellij;

import com.intellij.openapi.project.Project;
import com.intellij.openapi.ui.DialogWrapper;
import com.intellij.ui.CheckBoxList;
import com.intellij.ui.components.JBLabel;
import com.intellij.ui.components.JBScrollPane;
import com.intellij.ui.components.JBTextField;
import com.intellij.util.ui.JBUI;
import java.awt.BorderLayout;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import javax.swing.JComponent;
import javax.swing.JPanel;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/** Selects the versions a transitive policy is checked against. Nothing is selected on the user's behalf. */
final class VersionsDialog extends DialogWrapper {

    private final CheckBoxList<String> list = new CheckBoxList<>();
    private final JBTextField others = new JBTextField();
    private final List<String> references;

    VersionsDialog(Project project, List<String> references, List<String> selected) {
        super(project);
        this.references = references;
        for (String reference : references) {
            list.addItem(reference, reference, selected.contains(reference));
        }
        others.setText(String.join(" ", selected.stream().filter(each -> !references.contains(each)).toList()));
        setTitle("Versions to Check");
        init();
    }

    List<String> selected() {
        Set<String> chosen = new LinkedHashSet<>();
        for (String reference : references) {
            if (list.isItemSelected(reference)) {
                chosen.add(reference);
            }
        }
        for (String other : others.getText().trim().split("[\\s,]+")) {
            if (!other.isEmpty()) {
                chosen.add(other);
            }
        }
        return new ArrayList<>(chosen);
    }

    @Override
    protected @NotNull JComponent createCenterPanel() {
        JBScrollPane scroll = new JBScrollPane(list);
        scroll.setPreferredSize(JBUI.size(420, 260));
        JPanel bottom = new JPanel(new BorderLayout(0, JBUI.scale(4)));
        bottom.add(new JBLabel("Other commits, separated by spaces:"), BorderLayout.NORTH);
        bottom.add(others, BorderLayout.CENTER);
        JPanel panel = new JPanel(new BorderLayout(0, JBUI.scale(8)));
        panel.add(new JBLabel("Select every version your consumers may still use. Only these are checked."), BorderLayout.NORTH);
        panel.add(scroll, BorderLayout.CENTER);
        panel.add(bottom, BorderLayout.SOUTH);
        return panel;
    }

    @Override
    public @Nullable JComponent getPreferredFocusedComponent() {
        return list;
    }
}

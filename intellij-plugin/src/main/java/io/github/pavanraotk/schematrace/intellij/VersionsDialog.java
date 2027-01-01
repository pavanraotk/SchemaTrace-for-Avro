package io.github.pavanraotk.schematrace.intellij;

import com.intellij.openapi.project.Project;
import com.intellij.openapi.ui.DialogWrapper;
import com.intellij.openapi.ui.ValidationInfo;
import com.intellij.ui.CheckBoxList;
import com.intellij.ui.components.JBCheckBox;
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

/** Replaces the versions found in Git with the user's own choice, or goes back to finding them. */
final class VersionsDialog extends DialogWrapper {

    private final CheckBoxList<String> list = new CheckBoxList<>();
    private final JBTextField others = new JBTextField();
    private final JBCheckBox automatic = new JBCheckBox("Check every version on the main branch and in tags");
    private final List<String> references;

    /** @param selected the user's choice, or what was found in Git if {@code found} */
    VersionsDialog(Project project, List<String> references, List<String> selected, boolean found) {
        super(project);
        this.references = references;
        for (String reference : references) {
            list.addItem(reference, reference, selected.contains(reference));
        }
        others.setText(String.join(" ", selected.stream().filter(each -> !references.contains(each)).toList()));
        automatic.setSelected(found);
        automatic.addActionListener(e -> enableChoice());
        enableChoice();
        setTitle("Versions to Check");
        init();
    }

    private void enableChoice() {
        list.setEnabled(!automatic.isSelected());
        others.setEnabled(!automatic.isSelected());
    }

    /** Empty to find the versions in Git. */
    List<String> selected() {
        return automatic.isSelected() ? List.of() : chosen();
    }

    private List<String> chosen() {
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
        JPanel top = new JPanel(new BorderLayout(0, JBUI.scale(4)));
        top.add(automatic, BorderLayout.NORTH);
        top.add(new JBLabel("Or select the versions your consumers may still use. Only those are then checked:"), BorderLayout.CENTER);
        panel.add(top, BorderLayout.NORTH);
        panel.add(scroll, BorderLayout.CENTER);
        panel.add(bottom, BorderLayout.SOUTH);
        return panel;
    }

    @Override
    protected @Nullable ValidationInfo doValidate() {
        return automatic.isSelected() || !chosen().isEmpty() ? null : new ValidationInfo("Select at least one version", list);
    }

    @Override
    public @Nullable JComponent getPreferredFocusedComponent() {
        return automatic;
    }
}

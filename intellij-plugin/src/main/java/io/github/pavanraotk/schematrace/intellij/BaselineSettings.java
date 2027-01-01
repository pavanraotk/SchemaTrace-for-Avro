package io.github.pavanraotk.schematrace.intellij;

import com.intellij.ide.util.PropertiesComponent;
import com.intellij.openapi.project.Project;
import java.util.List;

/** Which Git references this developer compares with. Kept in the local workspace, unlike the team's policy. */
final class BaselineSettings {

    private static final String PREFIX = "io.github.pavanraotk.schematrace.";
    private static final String SINGLE = PREFIX + "baseline";
    private static final String SEVERAL = PREFIX + "versions";

    private final PropertiesComponent properties;

    BaselineSettings(Project project) {
        properties = PropertiesComponent.getInstance(project);
    }

    String single() {
        return properties.getValue(SINGLE, "HEAD");
    }

    void setSingle(String reference) {
        properties.setValue(SINGLE, reference, "HEAD");
    }

    /** For transitive policies. Empty until the user selects versions: none are assumed. */
    List<String> several() {
        List<String> saved = properties.getList(SEVERAL);
        return saved == null ? List.of() : List.copyOf(saved);
    }

    void setSeveral(List<String> references) {
        properties.setList(SEVERAL, references.isEmpty() ? null : references);
    }
}

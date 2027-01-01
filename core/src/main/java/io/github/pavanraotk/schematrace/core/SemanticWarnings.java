package io.github.pavanraotk.schematrace.core;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import org.apache.avro.LogicalType;
import org.apache.avro.LogicalTypes;
import org.apache.avro.Schema;

/** Finds changes that Avro's schema resolution does not consider. This is not the full semantic diff (ST-004). */
final class SemanticWarnings {

    private final Set<Warning> warnings = new LinkedHashSet<>();
    /** Full names already compared, so recursive types end. */
    private final Set<String> visited = new HashSet<>();

    private SemanticWarnings() {}

    static List<Warning> find(Schema baseline, Schema candidate) {
        SemanticWarnings finder = new SemanticWarnings();
        finder.compare(baseline, candidate, CompatibilityAnalyzer.rootPath(candidate));
        return List.copyOf(finder.warnings);
    }

    private void compare(Schema baseline, Schema candidate, String path) {
        if (baseline.getType() == Schema.Type.UNION || candidate.getType() == Schema.Type.UNION) {
            compareBranches(baseline, candidate, path);
            return;
        }
        compareLogicalType(baseline, candidate, path);
        if (baseline.getType() != candidate.getType()) {
            return;
        }
        switch (candidate.getType()) {
            case ARRAY -> compare(baseline.getElementType(), candidate.getElementType(), path + "[]");
            case MAP -> compare(baseline.getValueType(), candidate.getValueType(), path + "{}");
            case RECORD, ENUM, FIXED -> compareNamed(baseline, candidate, path);
            default -> { }
        }
    }

    private void compareNamed(Schema baseline, Schema candidate, String path) {
        if (!visited.add(baseline.getFullName() + " " + candidate.getFullName())) {
            return;
        }
        if (baseline.getName().equals(candidate.getName()) && !baseline.getFullName().equals(candidate.getFullName())) {
            warnings.add(new Warning(Warning.Code.NAMESPACE_CHANGED, path, "The type changed from "
                    + baseline.getFullName() + " to " + candidate.getFullName()
                    + ". Avro Java accepts this, but generated classes and other tools may treat them as different types."));
        }
        if (candidate.getType() != Schema.Type.RECORD) {
            return;
        }
        for (Schema.Field field : candidate.getFields()) {
            Schema.Field previous = baseline.getField(field.name());
            for (String alias : field.aliases()) {
                previous = previous == null ? baseline.getField(alias) : previous;
            }
            if (previous != null) {
                compare(previous.schema(), field.schema(), path + "." + field.name());
            }
        }
    }

    private void compareBranches(Schema baseline, Schema candidate, String path) {
        List<Schema> unmatched = new ArrayList<>(branches(baseline));
        for (Schema branch : branches(candidate)) {
            for (Schema previous : unmatched) {
                if (previous.getType() == branch.getType() && previous.getName().equals(branch.getName())) {
                    compare(previous, branch, path);
                    unmatched.remove(previous);
                    break;
                }
            }
        }
    }

    private static List<Schema> branches(Schema schema) {
        return schema.getType() == Schema.Type.UNION ? schema.getTypes() : List.of(schema);
    }

    private void compareLogicalType(Schema baseline, Schema candidate, String path) {
        String before = describe(baseline);
        String after = describe(candidate);
        if (!before.equals(after)) {
            warnings.add(new Warning(Warning.Code.LOGICAL_TYPE_CHANGED, path, "The logical type changed from " + before
                    + " to " + after + ". Avro does not convert existing values, so they may be read with a different meaning."));
        }
        if (candidate.getObjectProp(LogicalType.LOGICAL_TYPE_PROP) != null && candidate.getLogicalType() == null) {
            warnings.add(new Warning(Warning.Code.LOGICAL_TYPE_IGNORED, path, "The logical type annotation is unknown to "
                    + "Avro or invalid for this type, so Avro ignores it."));
        }
    }

    private static String describe(Schema schema) {
        LogicalType logical = schema.getLogicalType();
        if (logical instanceof LogicalTypes.Decimal decimal) {
            return "decimal(" + decimal.getPrecision() + ", " + decimal.getScale() + ")";
        }
        Object declared = schema.getObjectProp(LogicalType.LOGICAL_TYPE_PROP);
        return logical != null ? logical.getName() : declared != null ? declared + " (ignored)" : "none";
    }
}

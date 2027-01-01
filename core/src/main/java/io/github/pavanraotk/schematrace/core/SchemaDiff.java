package io.github.pavanraotk.schematrace.core;

import io.github.pavanraotk.schematrace.core.Difference.Effect;
import io.github.pavanraotk.schematrace.core.Difference.Kind;
import io.github.pavanraotk.schematrace.core.ParseResult.Parsed;
import io.github.pavanraotk.schematrace.core.SourceTree.Node;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.Predicate;
import org.apache.avro.AvroRuntimeException;
import org.apache.avro.LogicalType;
import org.apache.avro.LogicalTypes;
import org.apache.avro.Schema;
import org.apache.avro.SchemaCompatibility;
import org.apache.avro.SchemaCompatibility.Incompatibility;
import org.apache.avro.SchemaCompatibility.SchemaIncompatibilityType;

/**
 * Lists what changed, and the risks Avro's schema resolution does not consider. Whether a change breaks a direction is always
 * asked of the Avro engine, about the smallest pair of types that contains the change.
 */
final class SchemaDiff {

    record Result(List<Difference> differences, List<Warning> warnings) {}

    /** A type and its text in one of the two schemas. The text is null where it cannot be matched exactly. */
    private record Side(Parsed source, Schema schema, Node node) {

        Node definition() {
            return ReaderLocator.definition(source, node, schema);
        }

        Node member(String name) {
            Node definition = definition();
            return definition == null ? null : definition.member(name);
        }

        Node fieldNode(Schema.Field field) {
            Node fields = member("fields");
            return fields == null ? null : fields.item(field.pos());
        }

        Side field(Schema.Field field) {
            Node node = fieldNode(field);
            return new Side(source, field.schema(), node == null ? null : node.member("type"));
        }

        Side element() {
            return schema.getType() == Schema.Type.ARRAY
                    ? new Side(source, schema.getElementType(), member("items"))
                    : new Side(source, schema.getValueType(), member("values"));
        }

        List<Side> branches() {
            if (schema.getType() != Schema.Type.UNION) {
                return List.of(this);
            }
            List<Side> branches = new ArrayList<>();
            for (int i = 0; i < schema.getTypes().size(); i++) {
                branches.add(new Side(source, schema.getTypes().get(i), ReaderLocator.branch(node, i)));
            }
            return branches;
        }
    }

    /** What the engine says about one change. */
    private record Answer(Set<Direction> breaks, boolean unanswered) {
        static final Answer ACCEPTED = new Answer(Set.of(), false);
    }

    private static final Set<Schema.Type> CONVERTED = EnumSet.of(Schema.Type.STRING, Schema.Type.BYTES);

    private final Set<Difference> differences = new LinkedHashSet<>();
    private final Set<Warning> warnings = new LinkedHashSet<>();
    /** Pairs of named types already compared, so recursive types end. */
    private final Set<String> visited = new HashSet<>();

    /** The directions in which the type being compared is read at all. A reader that ignores a field never meets its type. */
    private Set<Direction> reading = EnumSet.allOf(Direction.class);
    private final boolean incomplete;

    private SchemaDiff(boolean incomplete) {
        this.incomplete = incomplete;
    }

    /** @param incomplete whether the engine failed to judge the schemas as a whole, so that no change may be called harmless */
    static Result compare(Parsed baseline, Parsed candidate, boolean incomplete) {
        SchemaDiff diff = new SchemaDiff(incomplete);
        diff.compare(new Side(baseline, baseline.schema(), baseline.source().root()),
                new Side(candidate, candidate.schema(), candidate.source().root()),
                CompatibilityAnalyzer.rootPath(candidate.schema()));
        return new Result(List.copyOf(diff.differences), List.copyOf(diff.warnings));
    }

    private void compare(Side before, Side after, String path) {
        if (before.schema().getType() == Schema.Type.UNION || after.schema().getType() == Schema.Type.UNION) {
            compareBranches(before, after, path);
            return;
        }
        compareLogicalType(before, after, path);
        Schema.Type type = after.schema().getType();
        if (before.schema().getType() != type) {
            Answer answer = ask(before.schema(), after.schema(), any -> true);
            String change = describeType(before.schema()) + " to " + describeType(after.schema());
            boolean converted = CONVERTED.contains(before.schema().getType()) && CONVERTED.contains(type);
            if (converted) {
                warnings.add(new Warning(Warning.Code.VALUES_CONVERTED, path, "The type changed from " + change
                        + ". Avro converts the values, and bytes that are not UTF-8 text do not survive that."));
            }
            add(Kind.TYPE_CHANGED, answer, converted, path, "Type changed from " + change, after.node());
            return;
        }
        switch (type) {
            case ARRAY -> compare(before.element(), after.element(), path + "[]");
            case MAP -> compare(before.element(), after.element(), path + "{}");
            case RECORD, ENUM, FIXED -> compareNamed(before, after, path);
            default -> { }
        }
    }

    private void compareBranches(Side before, Side after, String path) {
        List<Side> removed = new ArrayList<>(before.branches());
        List<Side> added = new ArrayList<>(after.branches());
        List<Side> order = List.copyOf(removed);
        List<Integer> positions = new ArrayList<>();
        for (Side branch : after.branches()) {
            Side previous = removed.stream().filter(each -> sameName(each.schema(), branch.schema())).findFirst()
                    .or(() -> removed.stream().filter(each -> aliased(each.schema(), branch.schema())).findFirst()).orElse(null);
            if (previous != null) {
                removed.remove(previous);
                added.remove(branch);
                positions.add(order.indexOf(previous));
                compare(previous, branch, path);
            }
        }
        for (Side branch : added) {
            add(Kind.UNION_CHANGED, askOne(Direction.FORWARD, before.schema(), branch.schema(), any -> true), false, path,
                    "Type " + describeType(branch.schema()) + " is now allowed", after.node());
        }
        for (Side branch : removed) {
            add(Kind.UNION_CHANGED, askOne(Direction.BACKWARD, after.schema(), branch.schema(), any -> true), false, path,
                    "Type " + describeType(branch.schema()) + " is no longer allowed", after.node());
        }
        if (!ascending(positions)) {
            add(Kind.UNION_CHANGED, Answer.ACCEPTED, false, path, "Order of the allowed types changed", after.node());
        }
        if (added.isEmpty() && removed.isEmpty() && before.schema().getType() != after.schema().getType()) {
            add(Kind.UNION_CHANGED, Answer.ACCEPTED, false, path, after.schema().getType() == Schema.Type.UNION
                    ? "Now written as a union with one type" : "No longer written as a union", after.node());
        }
    }

    private void compareNamed(Side before, Side after, String path) {
        Schema baseline = before.schema();
        Schema candidate = after.schema();
        if (!visited.add(baseline.getFullName() + " " + candidate.getFullName() + " " + reading)) {
            return;
        }
        if (!baseline.getFullName().equals(candidate.getFullName())) {
            Answer answer = ask(baseline, candidate, each -> each.getType() == SchemaIncompatibilityType.NAME_MISMATCH
                    && each.getLocation().equals("/name"));
            boolean namespaceOnly = baseline.getName().equals(candidate.getName());
            if (namespaceOnly) {
                warnings.add(new Warning(Warning.Code.NAMESPACE_CHANGED, path, "The type changed from "
                        + baseline.getFullName() + " to " + candidate.getFullName()
                        + ". Avro Java accepts this, but generated classes and other tools may treat them as different types."));
            }
            add(Kind.NAME_CHANGED, answer, namespaceOnly, path,
                    "Type renamed from " + baseline.getFullName() + " to " + candidate.getFullName(), after.member("name"));
        }
        compareAliases(baseline.getAliases(), candidate.getAliases(), Set.of(baseline.getFullName()), path, after.definition());
        switch (candidate.getType()) {
            case RECORD -> compareFields(before, after, path);
            case ENUM -> compareSymbols(before, after, path);
            default -> {
                if (baseline.getFixedSize() != candidate.getFixedSize()) {
                    add(Kind.SIZE_CHANGED, ask(baseline, candidate, any -> true), false, path, "Fixed size changed from "
                            + baseline.getFixedSize() + " to " + candidate.getFixedSize(), after.member("size"));
                }
            }
        }
    }

    private void compareFields(Side before, Side after, String path) {
        Schema baseline = before.schema();
        Schema candidate = after.schema();
        Map<Schema.Field, Schema.Field> previous = new LinkedHashMap<>();
        Set<Schema.Field> removed = new LinkedHashSet<>(baseline.getFields());
        for (Schema.Field field : candidate.getFields()) {
            Schema.Field same = baseline.getField(field.name());
            if (same != null) {
                previous.put(field, same);
                removed.remove(same);
            }
        }
        for (Schema.Field field : candidate.getFields()) {
            if (!previous.containsKey(field)) {
                removed.stream().filter(old -> field.aliases().contains(old.name()) || old.aliases().contains(field.name()))
                        .findFirst().ifPresent(old -> {
                            previous.put(field, old);
                            removed.remove(old);
                        });
            }
        }
        List<Integer> positions = new ArrayList<>();
        for (Schema.Field field : candidate.getFields()) {
            String at = path + "." + field.name();
            Schema.Field old = previous.get(field);
            Node node = after.fieldNode(field);
            if (old == null) {
                add(Kind.FIELD_ADDED, askOne(Direction.BACKWARD, candidate, baseline, missing(field)), false, at,
                        "Field added " + (field.hasDefaultValue() ? "with" : "without") + " a default value", node);
                continue;
            }
            positions.add(old.pos());
            if (!old.name().equals(field.name())) {
                renamed(before, after, old, field, at, node);
            }
            compareAliases(old.aliases(), field.aliases(), Set.of(old.name()), at, node);
            if (old.hasDefaultValue() != field.hasDefaultValue() || !Objects.equals(old.defaultVal(), field.defaultVal())) {
                add(Kind.DEFAULT_CHANGED, Answer.ACCEPTED, false, at, "Default value "
                        + (!old.hasDefaultValue() ? "added" : !field.hasDefaultValue() ? "removed" : "changed")
                        + ". Avro uses a default only when the data has no such field", node);
            }
            Set<Direction> outer = reading;
            reading = EnumSet.copyOf(outer);
            if (!recognises(field, old)) {
                reading.remove(Direction.BACKWARD);
            }
            if (!recognises(old, field)) {
                reading.remove(Direction.FORWARD);
            }
            compare(before.field(old), after.field(field), at);
            reading = outer;
        }
        for (Schema.Field field : removed) {
            Answer answer = askOne(Direction.FORWARD, baseline, candidate, missing(field));
            differences.add(new Difference(Kind.FIELD_REMOVED, effect(answer, false), answer.breaks(),
                    path + "." + field.name(), field.hasDefaultValue()
                            ? "Field removed. Consumers using the baseline schema use its default value instead"
                            : "Field removed. It had no default value",
                    true, position(before.fieldNode(field))));
        }
        if (!ascending(positions)) {
            add(Kind.FIELDS_REORDERED, Answer.ACCEPTED, false, path, "Order of the fields changed", after.definition());
        }
    }

    private static boolean recognises(Schema.Field reader, Schema.Field writer) {
        return reader.name().equals(writer.name()) || reader.aliases().contains(writer.name());
    }

    private void renamed(Side before, Side after, Schema.Field old, Schema.Field field, String path, Node node) {
        Answer backward = recognises(field, old) ? Answer.ACCEPTED
                : askOne(Direction.BACKWARD, after.schema(), before.schema(), missing(field));
        Answer forward = recognises(old, field) ? Answer.ACCEPTED
                : askOne(Direction.FORWARD, before.schema(), after.schema(), missing(old));
        Set<Direction> breaks = EnumSet.noneOf(Direction.class);
        breaks.addAll(backward.breaks());
        breaks.addAll(forward.breaks());
        Answer answer = new Answer(breaks, backward.unanswered() || forward.unanswered());
        boolean risk = false;
        // A reader that accepts the rename without an alias has lost the value: it fills in its own default.
        if (!recognises(field, old) && accepts(Direction.BACKWARD, backward)) {
            valueReplaced(path, old, field, Direction.BACKWARD);
            risk = true;
        }
        if (!recognises(old, field) && accepts(Direction.FORWARD, forward)) {
            valueReplaced(path, old, field, Direction.FORWARD);
            risk = true;
        }
        add(Kind.FIELD_RENAMED, answer, risk, path, "Field renamed from " + old.name(), node);
    }

    private void valueReplaced(String path, Schema.Field old, Schema.Field field, Direction direction) {
        warnings.add(new Warning(Warning.Code.VALUE_REPLACED_BY_DEFAULT, path, "The field was renamed from " + old.name() + " to "
                + field.name() + ". Consumers using the " + direction.reader()
                + " schema do not recognise the other name, so they silently use their default value instead of the one sent."));
    }

    private void compareSymbols(Side before, Side after, String path) {
        Schema baseline = before.schema();
        Schema candidate = after.schema();
        List<String> added = new ArrayList<>(candidate.getEnumSymbols());
        added.removeAll(baseline.getEnumSymbols());
        List<String> removed = new ArrayList<>(baseline.getEnumSymbols());
        removed.removeAll(candidate.getEnumSymbols());
        Predicate<Incompatibility> symbols = each -> each.getType() == SchemaIncompatibilityType.MISSING_ENUM_SYMBOLS;
        Node node = after.member("symbols");
        if (!added.isEmpty()) {
            Answer answer = askOne(Direction.FORWARD, baseline, candidate, symbols);
            add(Kind.SYMBOLS_CHANGED, answer, symbolsReplaced(answer, added, Direction.FORWARD, path), path,
                    "Enum symbols added: " + String.join(", ", added), node);
        }
        if (!removed.isEmpty()) {
            Answer answer = askOne(Direction.BACKWARD, candidate, baseline, symbols);
            add(Kind.SYMBOLS_CHANGED, answer, symbolsReplaced(answer, removed, Direction.BACKWARD, path), path,
                    "Enum symbols removed: " + String.join(", ", removed), node);
        }
        List<Integer> positions = candidate.getEnumSymbols().stream().filter(baseline::hasEnumSymbol)
                .map(baseline::getEnumOrdinal).toList();
        if (!ascending(positions)) {
            add(Kind.SYMBOLS_CHANGED, Answer.ACCEPTED, false, path, "Order of the enum symbols changed", node);
        }
        if (!Objects.equals(baseline.getEnumDefault(), candidate.getEnumDefault())) {
            add(Kind.DEFAULT_CHANGED, Answer.ACCEPTED, false, path, "Enum default "
                    + (baseline.getEnumDefault() == null ? "added" : candidate.getEnumDefault() == null ? "removed" : "changed"),
                    after.definition());
        }
    }

    private boolean symbolsReplaced(Answer answer, List<String> symbols, Direction direction, String path) {
        if (!accepts(direction, answer)) {
            return false;
        }
        warnings.add(new Warning(Warning.Code.VALUE_REPLACED_BY_DEFAULT, path, "Consumers using the " + direction.reader()
                + " schema do not know the enum symbols " + String.join(", ", symbols)
                + ", so they silently read them as the enum's default symbol."));
        return true;
    }

    private void compareAliases(Set<String> before, Set<String> after, Set<String> renamedFrom, String path, Node node) {
        Set<String> added = new TreeSet<>(after);
        added.removeAll(before);
        added.removeAll(renamedFrom);
        Set<String> removed = new TreeSet<>(before);
        removed.removeAll(after);
        if (!added.isEmpty() || !removed.isEmpty()) {
            String change = added.isEmpty() ? "" : " Added: " + String.join(", ", added) + ".";
            change += removed.isEmpty() ? "" : " Removed: " + String.join(", ", removed) + ".";
            add(Kind.ALIASES_CHANGED, Answer.ACCEPTED, false, path, "Aliases changed." + change, node);
        }
    }

    private void compareLogicalType(Side baseline, Side candidate, String path) {
        String before = describeLogicalType(baseline.schema());
        String after = describeLogicalType(candidate.schema());
        if (!before.equals(after)) {
            warnings.add(new Warning(Warning.Code.LOGICAL_TYPE_CHANGED, path, "The logical type changed from " + before
                    + " to " + after + ". Avro does not convert existing values, so they may be read with a different meaning."));
            add(Kind.LOGICAL_TYPE_CHANGED, Answer.ACCEPTED, true, path,
                    "Logical type changed from " + before + " to " + after, candidate.node());
        }
        if (candidate.schema().getObjectProp(LogicalType.LOGICAL_TYPE_PROP) != null
                && candidate.schema().getLogicalType() == null) {
            warnings.add(new Warning(Warning.Code.LOGICAL_TYPE_IGNORED, path, "The logical type annotation is unknown to "
                    + "Avro or invalid for this type, so Avro ignores it."));
        }
    }

    private void add(Kind kind, Answer answer, boolean risk, String path, String description, Node node) {
        differences.add(new Difference(
                kind, effect(answer, risk), answer.breaks(), path, description, false, position(node)));
    }

    private Effect effect(Answer answer, boolean risk) {
        return !answer.breaks().isEmpty() ? Effect.BREAKING
                : risk ? Effect.RISK
                : answer.unanswered() || incomplete ? Effect.UNKNOWN : Effect.HARMLESS;
    }

    private boolean accepts(Direction direction, Answer answer) {
        return reading.contains(direction) && answer.equals(Answer.ACCEPTED);
    }

    private static SourcePosition position(Node node) {
        return node == null ? null : node.position();
    }

    /** For a field the writer does not have. Avro reports some of these, such as an enum with a default, as a wrong type. */
    private static Predicate<Incompatibility> missing(Schema.Field field) {
        String location = "/fields/" + field.pos();
        return each -> each.getLocation().equals(location) || each.getLocation().startsWith(location + "/");
    }

    private Answer ask(Schema baseline, Schema candidate, Predicate<Incompatibility> about) {
        Answer backward = askOne(Direction.BACKWARD, candidate, baseline, about);
        Answer forward = askOne(Direction.FORWARD, baseline, candidate, about);
        Set<Direction> breaks = EnumSet.noneOf(Direction.class);
        breaks.addAll(backward.breaks());
        breaks.addAll(forward.breaks());
        return new Answer(breaks, backward.unanswered() || forward.unanswered());
    }

    private Answer askOne(Direction direction, Schema reader, Schema writer, Predicate<Incompatibility> about) {
        if (!reading.contains(direction)) {
            return Answer.ACCEPTED;
        }
        try {
            return SchemaCompatibility.checkReaderWriterCompatibility(reader, writer).getResult().getIncompatibilities()
                    .stream().anyMatch(about) ? new Answer(Set.of(direction), false) : Answer.ACCEPTED;
        } catch (AvroRuntimeException e) {
            // For example, aliases that match several fields.
            return new Answer(Set.of(), true);
        }
    }

    private static boolean sameName(Schema before, Schema after) {
        return before.getType() == after.getType() && before.getName().equals(after.getName());
    }

    private static boolean aliased(Schema before, Schema after) {
        return before.getType() == after.getType() && switch (after.getType()) {
            case RECORD, ENUM, FIXED -> after.getAliases().contains(before.getFullName())
                    || before.getAliases().contains(after.getFullName());
            default -> false;
        };
    }

    private static boolean ascending(List<Integer> positions) {
        for (int i = 1; i < positions.size(); i++) {
            if (positions.get(i) < positions.get(i - 1)) {
                return false;
            }
        }
        return true;
    }

    private static String describeType(Schema schema) {
        return switch (schema.getType()) {
            case RECORD, ENUM, FIXED -> schema.getFullName();
            default -> schema.getType().getName();
        };
    }

    private static String describeLogicalType(Schema schema) {
        LogicalType logical = schema.getLogicalType();
        if (logical instanceof LogicalTypes.Decimal decimal) {
            return "decimal(" + decimal.getPrecision() + ", " + decimal.getScale() + ")";
        }
        Object declared = schema.getObjectProp(LogicalType.LOGICAL_TYPE_PROP);
        return logical != null ? logical.getName() : declared != null ? declared + " (ignored)" : "none";
    }
}

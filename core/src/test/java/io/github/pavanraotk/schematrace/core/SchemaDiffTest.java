package io.github.pavanraotk.schematrace.core;

import static io.github.pavanraotk.schematrace.core.Schemas.ID;
import static io.github.pavanraotk.schematrace.core.Schemas.analyze;
import static io.github.pavanraotk.schematrace.core.Schemas.decimal;
import static io.github.pavanraotk.schematrace.core.Schemas.field;
import static io.github.pavanraotk.schematrace.core.Schemas.named;
import static io.github.pavanraotk.schematrace.core.Schemas.record;
import static io.github.pavanraotk.schematrace.core.Schemas.symbols;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.pavanraotk.schematrace.core.Difference.Effect;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

class SchemaDiffTest {

    private static final String AMOUNT = field("amount", "\"int\"");

    private static String summary(Analysis analysis) {
        return analysis.differences().stream()
                .map(each -> each.kind() + " " + each.path() + " " + each.effect()
                        + (each.breaks().isEmpty() ? "" : " " + each.breaks()))
                .collect(Collectors.joining("; "));
    }

    private static String enumWithDefault(String... symbols) {
        return symbols(symbols).replace("}", ",\"default\":\"" + symbols[0] + "\"}");
    }

    static Stream<Arguments> changes() {
        String withAlias = "{\"name\":\"total\",\"aliases\":[\"amount\"],\"type\":\"int\"}";
        return Stream.of(
                Arguments.of("nothing", record(ID), record(ID), ""),
                Arguments.of("optional field added", record(ID), record(ID, field("note", "[\"null\",\"string\"]", "null")),
                        "FIELD_ADDED Order.note HARMLESS"),
                Arguments.of("required field added", record(ID), record(ID, AMOUNT),
                        "FIELD_ADDED Order.amount BREAKING [BACKWARD]"),
                Arguments.of("required field removed", record(ID, AMOUNT), record(ID),
                        "FIELD_REMOVED Order.amount BREAKING [FORWARD]"),
                Arguments.of("field with default removed", record(ID, field("amount", "\"int\"", "0")), record(ID),
                        "FIELD_REMOVED Order.amount HARMLESS"),
                Arguments.of("renamed with alias", record(ID, AMOUNT), record(ID, withAlias),
                        "FIELD_RENAMED Order.total BREAKING [FORWARD]"),
                Arguments.of("renamed, and the old reader has a default", record(ID, field("amount", "\"int\"", "0")),
                        record(ID, withAlias), "FIELD_RENAMED Order.total RISK; DEFAULT_CHANGED Order.total HARMLESS"),
                Arguments.of("reordered", record(ID, AMOUNT), record(AMOUNT, ID), "FIELDS_REORDERED Order HARMLESS"),
                Arguments.of("widened", record(AMOUNT), record(field("amount", "\"long\"")),
                        "TYPE_CHANGED Order.amount BREAKING [FORWARD]"),
                Arguments.of("unrelated type", record(AMOUNT), record(field("amount", "\"boolean\"")),
                        "TYPE_CHANGED Order.amount BREAKING [BACKWARD, FORWARD]"),
                Arguments.of("string to bytes", record(field("a", "\"string\"")), record(field("a", "\"bytes\"")),
                        "TYPE_CHANGED Order.a RISK"),
                Arguments.of("default changed", record(field("a", "\"int\"", "1")), record(field("a", "\"int\"", "2")),
                        "DEFAULT_CHANGED Order.a HARMLESS"),
                Arguments.of("made nullable", record(AMOUNT), record(field("amount", "[\"null\",\"int\"]")),
                        "UNION_CHANGED Order.amount BREAKING [FORWARD]"),
                Arguments.of("branch widened", record(field("a", "[\"null\",\"int\"]")), record(field("a", "[\"null\",\"long\"]")),
                        "UNION_CHANGED Order.a BREAKING [FORWARD]; UNION_CHANGED Order.a HARMLESS"),
                Arguments.of("branches reordered", record(field("a", "[\"null\",\"int\"]")),
                        record(field("a", "[\"int\",\"null\"]")), "UNION_CHANGED Order.a HARMLESS"),
                Arguments.of("symbol added", record(field("s", symbols("A", "B"))), record(field("s", symbols("A", "B", "C"))),
                        "SYMBOLS_CHANGED Order.s BREAKING [FORWARD]"),
                Arguments.of("symbol added, and the old reader has a default", record(field("s", enumWithDefault("A", "B"))),
                        record(field("s", enumWithDefault("A", "B", "C"))), "SYMBOLS_CHANGED Order.s RISK"),
                Arguments.of("symbols reordered", record(field("s", symbols("A", "B"))), record(field("s", symbols("B", "A"))),
                        "SYMBOLS_CHANGED Order.s HARMLESS"),
                Arguments.of("decimal scale", record(field("a", decimal(12, 2))), record(field("a", decimal(12, 4))),
                        "LOGICAL_TYPE_CHANGED Order.a RISK"),
                Arguments.of("type renamed", named("A", ID), named("B", ID), "NAME_CHANGED B BREAKING [BACKWARD, FORWARD]"),
                Arguments.of("alias added", record(AMOUNT),
                        record("{\"name\":\"amount\",\"aliases\":[\"sum\"],\"type\":\"int\"}"),
                        "ALIASES_CHANGED Order.amount HARMLESS"),
                Arguments.of("nested in a nullable record and an array",
                        record(field("x", "[\"null\",{\"type\":\"array\",\"items\":" + named("Line", ID) + "}]")),
                        record(field("x", "[\"null\",{\"type\":\"array\",\"items\":" + named("Line", ID, AMOUNT) + "}]")),
                        "FIELD_ADDED Order.x[].amount BREAKING [BACKWARD]"));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("changes")
    void listsEachChangeWithItsEffect(String name, String baseline, String candidate, String expected) {
        assertEquals(expected, summary(analyze(baseline, candidate)));
    }

    @Test
    void pointsAtTheSchemaThatHasTheField() {
        Difference removed = analyze("\n" + record(ID, AMOUNT), record(ID)).differences().getFirst();
        assertTrue(removed.inBaseline());
        assertEquals(2, removed.position().line());
        Difference added = analyze(record(ID), "\n\n" + record(ID, AMOUNT)).differences().getFirst();
        assertFalse(added.inBaseline());
        assertEquals(3, added.position().line());
    }

    @Test
    void neverRepeatsDefaultValues() {
        Analysis analysis = analyze(record(field("a", "\"string\"", "\"secret-1\"")), record(field("a", "\"string\"", "\"secret-2\"")));
        assertFalse(analysis.toString().contains("secret"));
    }

    @Test
    void endsForRecursiveTypes() {
        String node = "{\"type\":\"record\",\"name\":\"Node\",\"fields\":[%s{\"name\":\"next\",\"type\":[\"null\",\"Node\"]}]}";
        assertEquals("FIELD_ADDED Node.amount BREAKING [BACKWARD]",
                summary(analyze(node.formatted(""), node.formatted(AMOUNT + ","))));
    }

    @Test
    void changesTheEngineCannotJudgeAreNotCalledHarmless() {
        String ambiguous = "{\"name\":\"c\",\"aliases\":[\"a\",\"b\"],\"type\":\"int\"}";
        Analysis analysis = analyze(record(field("a", "\"int\""), field("b", "\"int\"")), record(ambiguous));
        assertEquals(Verdict.UNKNOWN, analysis.backward());
        assertTrue(analysis.differences().stream().noneMatch(each -> each.effect() == Effect.HARMLESS), summary(analysis));
    }

    /** The promise behind the label: if the engine rejects a direction, some change says so; if it accepts, none does. */
    @Test
    void labelsAgreeWithTheEngineForRandomSchemas() {
        Random random = new Random(20270101);
        Map<Verdict, Integer> seen = new HashMap<>();
        for (int i = 0; i < 20_000; i++) {
            String baseline = randomRecord(random, "Order", 2);
            String candidate = randomRecord(random, "Order", 2);
            Analysis analysis = analyze(baseline, candidate);
            seen.merge(analysis.full(), 1, Integer::sum);
            for (Direction direction : Direction.values()) {
                Verdict verdict = direction == Direction.BACKWARD ? analysis.backward() : analysis.forward();
                if (verdict != Verdict.UNKNOWN) {
                    assertEquals(verdict == Verdict.INCOMPATIBLE,
                            analysis.differences().stream().anyMatch(each -> each.breaks().contains(direction)),
                            () -> direction + "\n" + baseline + "\n" + candidate + "\n" + summary(analysis));
                }
            }
        }
        assertTrue(seen.getOrDefault(Verdict.COMPATIBLE, 0) > 500 && seen.getOrDefault(Verdict.INCOMPATIBLE, 0) > 500, seen::toString);
    }

    private static String randomRecord(Random random, String name, int depth) {
        List<String> fields = new ArrayList<>();
        for (String field : List.of("a", "b")) {
            if (random.nextInt(5) > 0) {
                boolean renamed = random.nextInt(8) == 0;
                String type = randomType(random, name + field.toUpperCase(), depth);
                String value = type.equals("\"int\"") || type.equals("\"long\"") ? "0"
                        : type.equals("\"string\"") ? "\"\"" : type.startsWith("[\"null\"") ? "null" : null;
                fields.add("{\"name\":\"" + field + (renamed ? "2\",\"aliases\":[\"" + field + "\"]" : "\"") + ",\"type\":" + type
                        + (value != null && random.nextInt(4) > 0 ? ",\"default\":" + value : "") + "}");
            }
        }
        if (random.nextInt(4) == 0) {
            java.util.Collections.reverse(fields);
        }
        return named(name, fields.toArray(String[]::new));
    }

    private static String randomType(Random random, String name, int depth) {
        return switch (random.nextInt(depth == 0 ? 6 : 10)) {
            case 0, 1 -> "\"int\"";
            case 2 -> "\"long\"";
            case 3 -> random.nextInt(3) == 0 ? "\"bytes\"" : "\"string\"";
            case 4 -> {
                String symbols = symbols(random.nextBoolean() ? new String[] {"A", "B"} : new String[] {"A", "B", "C"})
                        .replace("Status", name + "Enum");
                yield random.nextBoolean() ? symbols : symbols.replace("}", ",\"default\":\"A\"}");
            }
            case 5 -> "{\"type\":\"fixed\",\"name\":\"" + name + "Fixed\",\"size\":" + (1 + random.nextInt(2)) + "}";
            case 6, 7 -> randomRecord(random, name + "Record", depth - 1);
            case 8 -> "{\"type\":\"array\",\"items\":" + randomType(random, name, depth - 1) + "}";
            default -> {
                String inner = randomType(random, name, depth - 1);
                yield inner.startsWith("[") ? inner : "[\"null\"," + inner + "]";
            }
        };
    }

    private static List<String> places(String baseline, String candidate) {
        return analyze(baseline, candidate).differences().stream().map(each -> each.place().stream()
                .map(step -> step.level() + " " + step.name() + (step.previousName() == null ? "" : " was " + step.previousName()))
                .collect(Collectors.joining(" > "))).toList();
    }

    @Test
    void placesEachChangeInTheStructureOfTheSchema() {
        String note = field("note", "\"string\"", "\"\"");
        String array = "{\"type\":\"array\",\"items\":%s}";
        String map = "{\"type\":\"map\",\"values\":%s}";
        String line = named("Line", ID);
        String newLine = named("Line", ID, note);
        assertEquals(List.of("ROOT Order > FIELD lines > ITEMS [] > FIELD note"),
                places(record(field("lines", array.formatted(line))), record(field("lines", array.formatted(newLine)))));
        assertEquals(List.of("ROOT Order > FIELD lines > VALUES {} > FIELD note"),
                places(record(field("lines", map.formatted(line))), record(field("lines", map.formatted(newLine)))));
        assertEquals(List.of("ROOT Order > FIELD line > FIELD note"),
                places(record(field("line", "[\"null\"," + line + "]")), record(field("line", "[\"null\"," + newLine + "]"))),
                "A nullable type adds no level");
        String renamed = "{\"name\":\"item\",\"aliases\":[\"line\"],\"type\":" + newLine + "}";
        assertTrue(places(record(field("line", line)), record(renamed)).contains("ROOT Order > FIELD item was line > FIELD note"));
    }

    @Test
    void tellsTheTypesOfAUnionApart() {
        String union = "[" + named("Card", ID) + "," + named("Bank", ID) + "]";
        String note = field("note", "\"string\"", "\"\"");
        String changed = "[" + named("Card", ID, note) + "," + named("Bank", ID, note) + "]";
        assertEquals(List.of("ROOT Order > FIELD method > BRANCH Card > FIELD note", "ROOT Order > FIELD method > BRANCH Bank > FIELD note"),
                places(record(field("method", union)), record(field("method", changed))));
    }

    @Test
    void placesChangesInARecursiveTypeOnce() {
        String child = field("child", "[\"null\",\"Order\"]", "null");
        assertEquals(List.of("ROOT Order > FIELD note"),
                places(record(ID, child), record(ID, child, field("note", "\"string\"", "\"\""))));
    }
}

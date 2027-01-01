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

import java.util.List;
import org.junit.jupiter.api.Test;

class CompatibilityAnalyzerTest {

    private static final String STRING = "\"string\"";

    private static Finding only(Analysis analysis) {
        assertEquals(1, analysis.findings().size(), analysis.findings().toString());
        return analysis.findings().getFirst();
    }

    @Test
    void namesTheEngineVersion() {
        assertEquals("Apache Avro 1.12.2", analyze(record(ID), record(ID)).engine());
    }

    @Test
    void explainsAMissingDefaultInBothDirections() {
        Finding backward = only(analyze(record(ID), record(ID, field("currency", STRING))));
        assertEquals("Order.currency", backward.path());
        assertEquals("The candidate schema adds field Order.currency without a default value."
                + " A consumer using the candidate schema cannot reliably read records written using the baseline schema.",
                backward.explanation());

        Finding forward = only(analyze(record(ID, field("currency", STRING)), record(ID)));
        assertTrue(forward.explanation().startsWith("The candidate schema removes field Order.currency, which has no default"));
        assertTrue(forward.explanation().contains("A consumer using the baseline schema"));
    }

    /** Avro alone reports "reader union lacking writer type: RECORD" here. */
    @Test
    void reportsTheCauseInsideANullableRecord() {
        String before = record(field("line", "[\"null\"," + named("Line", ID) + "]"));
        String after = record(field("line", "[\"null\"," + named("Line", ID, "\n" + field("price", STRING)) + "]"));

        Finding finding = only(analyze(before, after));

        assertEquals("READER_FIELD_MISSING_DEFAULT_VALUE", finding.kind());
        assertEquals("Order.line.price", finding.path());
        assertEquals(new SourcePosition(2, 1), finding.position());
    }

    @Test
    void reportsTheCauseThroughSeveralNullableLevels() {
        String before = record(field("a", "[\"null\"," + named("A", field("b", "[\"null\"," + symbolsWithBreak("X", "Y") + "]")) + "]"));
        String after = record(field("a", "[\"null\"," + named("A", field("b", "[\"null\"," + symbolsWithBreak("X") + "]")) + "]"));

        Finding finding = only(analyze(before, after));

        assertEquals("MISSING_ENUM_SYMBOLS", finding.kind());
        assertEquals("Order.a.b", finding.path());
        assertEquals(2, finding.position().line());
        assertTrue(finding.explanation().contains("[Y]"));
    }

    private static String symbolsWithBreak(String... symbols) {
        return symbols(symbols).replace("\"symbols\":", "\"symbols\":\n");
    }

    /** Avro's branch number is the writer's. Used on the reader, it would point at "int". */
    @Test
    void doesNotUseTheWritersBranchNumber() {
        String before = record(field("u", "[\"null\",\"string\",\"int\"]"));
        String after = record(field("u", "\n[\"null\",\n\"int\"]"));

        Finding finding = only(analyze(before, after));

        assertEquals("MISSING_UNION_BRANCH", finding.kind());
        assertEquals(new SourcePosition(2, 1), finding.position());
    }

    @Test
    void followsNamedReferences() {
        String before = record(field("a", named("Money", ID)), field("b", named("Other", ID).replace("Other", "x.Money")));
        String after = record(field("a", "\n" + named("Money", ID, "\n" + field("scale", "\"int\""))), field("b", "\"Money\""));

        for (Finding finding : analyze(before, after).findings()) {
            assertEquals(3, finding.position().line(), finding.toString());
        }
        assertEquals(List.of("Order.a.scale", "Order.b.scale"),
                analyze(before, after).findings().stream().map(Finding::path).toList());
    }

    @Test
    void findsNestedChangesInArraysAndMaps() {
        String before = record(field("lines", "{\"type\":\"array\",\"items\":" + named("Line", field("tags", "{\"type\":\"map\",\"values\":\"int\"}")) + "}"));
        String after = before.replace("\"values\":\"int\"", "\"values\":\"string\"");

        Analysis analysis = analyze(before, after);

        assertEquals(Verdict.INCOMPATIBLE, analysis.full());
        assertEquals("Order.lines[].tags{}", analysis.findings().getFirst().path());
    }

    @Test
    void handlesRecursiveRecords() {
        String next = field("next", "[\"null\",\"Order\"]");
        Analysis analysis = analyze(record(ID, next), record(ID, next, field("x", STRING)));

        assertEquals(Verdict.INCOMPATIBLE, analysis.backward());
        assertEquals(Verdict.COMPATIBLE, analysis.forward());
        assertEquals("Order.x", only(analysis).path());
    }

    @Test
    void anEnumDefaultMakesAddedSymbolsReadable() {
        String withDefault = symbols("A", "B").replace("]}", "],\"default\":\"A\"}");
        assertEquals(Verdict.COMPATIBLE,
                analyze(record(field("s", withDefault)), record(field("s", symbols("A", "B", "C")))).full());
    }

    @Test
    void ambiguousAliasesAreUnknownRatherThanAnError() {
        Analysis analysis = analyze(record(ID, field("b", STRING)),
                record("{\"name\":\"id\",\"type\":\"string\",\"aliases\":[\"b\"]}"));

        assertEquals(Verdict.UNKNOWN, analysis.backward());
        assertEquals(1, analysis.unknownReasons().size());
        assertFalse(analysis.full() == Verdict.COMPATIBLE);
    }

    @Test
    void fullIsNeverCompatibleUnlessBothDirectionsAre() {
        for (Verdict a : Verdict.values()) {
            for (Verdict b : Verdict.values()) {
                assertEquals(a == Verdict.COMPATIBLE && b == Verdict.COMPATIBLE, a.and(b) == Verdict.COMPATIBLE);
            }
        }
        assertEquals(Verdict.INCOMPATIBLE, Verdict.UNKNOWN.and(Verdict.INCOMPATIBLE));
    }

    @Test
    void warnsWhenDecimalScaleChangesAlthoughAvroAcceptsIt() {
        Analysis analysis = analyze(record(field("d", decimal(10, 2))), record(field("d", "[\"null\"," + decimal(10, 4) + "]")));

        assertEquals(Verdict.COMPATIBLE, analysis.backward());
        Warning warning = analysis.warnings().getFirst();
        assertEquals(Warning.Code.LOGICAL_TYPE_CHANGED, warning.code());
        assertEquals("Order.d", warning.path());
        assertTrue(warning.message().contains("decimal(10, 2) to decimal(10, 4)"));
    }

    @Test
    void warnsAboutTimestampUnitsAndIgnoredAnnotations() {
        String millis = "{\"type\":\"long\",\"logicalType\":\"timestamp-millis\"}";
        assertEquals(Warning.Code.LOGICAL_TYPE_CHANGED,
                analyze(record(field("t", millis)), record(field("t", millis.replace("millis", "micros")))).warnings().getFirst().code());
        // Scale above precision is invalid, and Avro drops the annotation without an error.
        assertTrue(analyze(record(field("d", decimal(10, 2))), record(field("d", decimal(2, 9)))).warnings().stream()
                .anyMatch(warning -> warning.code() == Warning.Code.LOGICAL_TYPE_IGNORED));
    }

    @Test
    void warnsAboutNamespaceChanges() {
        Analysis analysis = analyze(named("a.Order", ID), named("b.Order", ID));

        assertEquals(Verdict.COMPATIBLE, analysis.full());
        assertEquals(Warning.Code.NAMESPACE_CHANGED, analysis.warnings().getFirst().code());
    }

    @Test
    void isDeterministic() {
        String before = record(field("a", "\"int\""), field("b", STRING));
        String after = record(field("a", "\"boolean\""), field("c", STRING), field("d", STRING));
        assertEquals(analyze(before, after), analyze(before, after));
    }

    @Test
    void comparesLargeSchemasQuickly() {
        String[] fields = new String[2000];
        for (int i = 0; i < fields.length; i++) {
            fields[i] = field("f" + i, "[\"null\"," + decimal(10, 2) + "]", "null");
        }
        String large = record(fields);
        long start = System.nanoTime();
        assertEquals(Verdict.COMPATIBLE, analyze(large, large).full());
        long millis = (System.nanoTime() - start) / 1_000_000;
        System.out.println("2000 fields, including JVM warm-up: " + millis + " ms");
        assertTrue(millis < 5_000, millis + " ms");
    }
}

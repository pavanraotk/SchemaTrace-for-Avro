package io.github.pavanraotk.schematrace.core;

import static io.github.pavanraotk.schematrace.core.Schemas.ID;
import static io.github.pavanraotk.schematrace.core.Schemas.field;
import static io.github.pavanraotk.schematrace.core.Schemas.record;
import static io.github.pavanraotk.schematrace.core.Schemas.symbols;
import static io.github.pavanraotk.schematrace.core.Verdict.COMPATIBLE;
import static io.github.pavanraotk.schematrace.core.Verdict.INCOMPATIBLE;
import static io.github.pavanraotk.schematrace.core.Verdict.UNKNOWN;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.stream.Stream;
import org.apache.avro.AvroRuntimeException;
import org.apache.avro.Schema;
import org.apache.avro.generic.GenericDatumReader;
import org.apache.avro.generic.GenericDatumWriter;
import org.apache.avro.io.DecoderFactory;
import org.apache.avro.io.EncoderFactory;
import org.apache.avro.util.RandomData;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

/** Section 8 of the PRD, row by row. The missing Git file row is in GitBaselineReaderTest. */
class CompatibilityMatrixTest {

    private static final String INT = "\"int\"";
    private static final String STRING = "\"string\"";

    static Stream<Arguments> pairs() {
        return Stream.of(
                row("Identical schemas", record(ID), record(ID), COMPATIBLE, COMPATIBLE),
                row("Formatting-only change", record(ID), record(ID).replace(",", ",\n  ").replace(":", " : "), COMPATIBLE, COMPATIBLE),
                row("Field order changed", record(ID, field("n", INT)), record(field("n", INT), ID), COMPATIBLE, COMPATIBLE),
                row("Add nullable field with null default", record(ID), record(ID, field("x", "[\"null\",\"string\"]", "null")), COMPATIBLE, COMPATIBLE),
                row("Add required field with valid default", record(ID), record(ID, field("x", STRING, "\"NZD\"")), COMPATIBLE, COMPATIBLE),
                row("Add field without default", record(ID), record(ID, field("x", STRING)), INCOMPATIBLE, COMPATIBLE),
                row("Remove field without default", record(ID, field("x", STRING)), record(ID), COMPATIBLE, INCOMPATIBLE),
                row("Remove field with default", record(ID, field("x", STRING, "\"\"")), record(ID), COMPATIBLE, COMPATIBLE),
                row("Change int to long", record(field("n", INT)), record(field("n", "\"long\"")), COMPATIBLE, INCOMPATIBLE),
                row("Change long to int", record(field("n", "\"long\"")), record(field("n", INT)), INCOMPATIBLE, COMPATIBLE),
                row("Change int to boolean", record(field("n", INT)), record(field("n", "\"boolean\"")), INCOMPATIBLE, INCOMPATIBLE),
                row("Add enum symbol", record(field("s", symbols("A", "B"))), record(field("s", symbols("A", "B", "C"))), COMPATIBLE, INCOMPATIBLE),
                row("Remove enum symbol", record(field("s", symbols("A", "B", "C"))), record(field("s", symbols("A", "B"))), INCOMPATIBLE, COMPATIBLE),
                row("Rename field", record(field("old", STRING)), record(field("renamed", STRING)), INCOMPATIBLE, INCOMPATIBLE),
                row("Rename field with candidate alias", record(field("old", STRING)),
                        record("{\"name\":\"renamed\",\"type\":\"string\",\"aliases\":[\"old\"]}"), COMPATIBLE, INCOMPATIBLE),
                row("Add union branch", record(field("u", "[\"null\",\"string\"]")), record(field("u", "[\"null\",\"string\",\"int\"]")), COMPATIBLE, INCOMPATIBLE),
                row("Remove union branch", record(field("u", "[\"null\",\"string\",\"int\"]")), record(field("u", "[\"null\",\"string\"]")), INCOMPATIBLE, COMPATIBLE));
    }

    static Stream<Arguments> unanswerable() {
        return Stream.of(
                row("Invalid Avro schema", record(ID), record(field("x", "\"strin g\"")), UNKNOWN, UNKNOWN),
                row("Unresolved external reference", record(ID), record(ID, field("x", "\"com.acme.Money\"")), UNKNOWN, UNKNOWN));
    }

    private static Arguments row(String name, String baseline, String candidate, Verdict backward, Verdict forward) {
        return Arguments.of(name, baseline, candidate, backward, forward);
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource({"pairs", "unanswerable"})
    void matchesTheRequirements(String name, String baseline, String candidate, Verdict backward, Verdict forward) {
        Analysis analysis = Schemas.analyze(baseline, candidate);

        assertEquals(backward, analysis.backward(), "backward");
        assertEquals(forward, analysis.forward(), "forward");
        assertEquals(backward.and(forward), analysis.full(), "full");
        // Every failure is explained at an exact line, and every unknown has a reason.
        assertEquals(backward == INCOMPATIBLE, analysis.findings().stream().anyMatch(f -> f.direction() == Direction.BACKWARD));
        assertEquals(forward == INCOMPATIBLE, analysis.findings().stream().anyMatch(f -> f.direction() == Direction.FORWARD));
        analysis.findings().forEach(finding -> assertNotNull(finding.position(), finding.path()));
        assertEquals(backward == UNKNOWN, !analysis.unknownReasons().isEmpty());
    }

    /** Checks the engine itself: writes random records, then reads them with the other schema. */
    @ParameterizedTest(name = "{0}")
    @MethodSource("pairs")
    void agreesWithRealData(String name, String baseline, String candidate, Verdict backward, Verdict forward) throws IOException {
        assertEquals(backward == COMPATIBLE, canReadAll(candidate, baseline), "backward");
        assertEquals(forward == COMPATIBLE, canReadAll(baseline, candidate), "forward");
    }

    private static boolean canReadAll(String readerText, String writerText) throws IOException {
        Schema reader = new Schema.Parser().parse(readerText);
        Schema writer = new Schema.Parser().parse(writerText);
        int count = 0;
        for (Object datum : new RandomData(writer, 200, 42L)) {
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            var encoder = EncoderFactory.get().binaryEncoder(bytes, null);
            new GenericDatumWriter<>(writer).write(datum, encoder);
            encoder.flush();
            try {
                new GenericDatumReader<>(writer, reader).read(null, DecoderFactory.get().binaryDecoder(bytes.toByteArray(), null));
            } catch (AvroRuntimeException e) {
                return false;
            }
            count++;
        }
        assertEquals(200, count);
        return true;
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("pairs")
    void swappingTheSchemasSwapsTheDirections(String name, String baseline, String candidate, Verdict backward, Verdict forward) {
        if (name.contains("alias")) {
            assertTrue(candidate.contains("aliases")); // Aliases work one way only; also correct once swapped.
        }
        Analysis swapped = Schemas.analyze(candidate, baseline);
        assertEquals(forward, swapped.backward());
        assertEquals(backward, swapped.forward());
        assertFalse(swapped.engine().isBlank());
    }
}

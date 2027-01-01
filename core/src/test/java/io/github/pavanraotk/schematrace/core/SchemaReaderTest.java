package io.github.pavanraotk.schematrace.core;

import static io.github.pavanraotk.schematrace.core.Schemas.ID;
import static io.github.pavanraotk.schematrace.core.Schemas.field;
import static io.github.pavanraotk.schematrace.core.Schemas.record;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.pavanraotk.schematrace.core.ParseResult.Code;
import io.github.pavanraotk.schematrace.core.ParseResult.Failed;
import io.github.pavanraotk.schematrace.core.ParseResult.Parsed;
import org.junit.jupiter.api.Test;

class SchemaReaderTest {

    private static Failed failed(String text) {
        return assertInstanceOf(Failed.class, SchemaReader.read(text));
    }

    @Test
    void neverQuotesDefaultValues() {
        Failed failed = failed(record(field("limit", "\"int\"", "\"s3cret\"")));
        assertEquals(Code.INVALID_SCHEMA, failed.code());
        assertTrue(failed.message().contains("limit"));
        assertFalse(failed.message().contains("s3cret"));
    }

    @Test
    void reportsDuplicateFields() {
        assertEquals("Record Order declares field id more than once.", failed(record(ID, ID)).message());
    }

    @Test
    void namesAnUnresolvedReference() {
        Failed failed = failed(record(field("total", "\"com.acme.Money\"")));
        assertEquals(Code.UNRESOLVED_REFERENCE, failed.code());
        assertTrue(failed.message().contains("com.acme.Money"));
    }

    /** Avro itself accepts this and silently keeps the last value. */
    @Test
    void rejectsRepeatedJsonKeys() {
        assertEquals(Code.INVALID_JSON,
                failed("{\"type\":\"record\",\"name\":\"R\",\"fields\":[{\"name\":\"a\",\"type\":\"int\",\"type\":\"string\"}]}").code());
    }

    @Test
    void rejectsBrokenAndUnsupportedInput() {
        for (String text : new String[] {"", "  ", "{", record(ID) + " x", record(ID) + record(ID), "{}",
                "{\"protocol\":\"P\",\"types\":[],\"messages\":{}}", "record Order { string id; }"}) {
            failed(text);
        }
    }

    @Test
    void boundsSizeAndDepth() {
        assertEquals(Code.TOO_LARGE, failed(" ".repeat(SchemaReader.MAX_CHARACTERS + 1)).code());
        int depth = SourceTree.MAX_DEPTH + 1;
        assertEquals(Code.INVALID_JSON,
                failed("{\"type\":\"array\",\"items\":".repeat(depth) + "\"int\"" + "}".repeat(depth)).code());
    }

    @Test
    void acceptsCommentsAndAByteOrderMark() {
        assertInstanceOf(Parsed.class, SchemaReader.read("\uFEFF// order\n" + record(ID)));
    }

    @Test
    void aDefaultThatLooksLikeATypeIsNotADefinition() {
        String text = record("{\"name\":\"m\",\"type\":{\"type\":\"map\",\"values\":\"string\"},"
                + "\"default\":{\"type\":\"record\",\"name\":\"Fake\"}}");
        Parsed parsed = assertInstanceOf(Parsed.class, SchemaReader.read(text));
        assertEquals(null, parsed.source().definition("Fake"));
    }
}

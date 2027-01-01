package io.github.pavanraotk.schematrace.core;

import org.apache.avro.Schema;

public sealed interface ParseResult {

    record Parsed(Schema schema, SourceTree source) implements ParseResult {}

    /** @param message safe to display and copy: it never repeats default values or schema text */
    record Failed(Code code, String message) implements ParseResult {}

    enum Code {
        /** The text could not be obtained, for example a file that did not exist at a Git reference. */
        UNAVAILABLE,
        TOO_LARGE,
        INVALID_JSON,
        INVALID_SCHEMA,
        UNRESOLVED_REFERENCE
    }

    static Failed unavailable(String message) {
        return new Failed(Code.UNAVAILABLE, message);
    }
}

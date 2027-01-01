package io.github.pavanraotk.schematrace.core;

import io.github.pavanraotk.schematrace.core.ParseResult.Code;
import io.github.pavanraotk.schematrace.core.ParseResult.Failed;
import io.github.pavanraotk.schematrace.core.ParseResult.Parsed;
import java.io.IOException;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.apache.avro.AvroRuntimeException;
import org.apache.avro.Schema;

/** Parses one standalone schema. Each call uses a new Avro parser, so no types leak between the two sides. */
public final class SchemaReader {

    static final int MAX_CHARACTERS = 2_000_000;

    // Avro has no error codes, so its messages are matched. Its text can quote defaults or the whole schema, so only
    // names are taken from it. An unrecognised message still fails, just with a general description.
    private static final Pattern UNDEFINED = Pattern.compile("^Undefined schema: ([\\w.$]+)");
    private static final Pattern BAD_DEFAULT = Pattern.compile("^Invalid default for field (\\w+):");
    private static final Pattern DUPLICATE_FIELD = Pattern.compile("^Duplicate field (\\w+) in record ([\\w.]+)");

    private SchemaReader() {}

    public static ParseResult read(String text) {
        if (text.length() > MAX_CHARACTERS) {
            return new Failed(Code.TOO_LARGE, "The schema is larger than the supported " + MAX_CHARACTERS + " characters.");
        }
        String json = text.startsWith("\uFEFF") ? text.substring(1) : text;
        SourceTree source;
        try {
            source = SourceTree.parse(json);
        } catch (IOException e) {
            return new Failed(Code.INVALID_JSON,
                    "The file is not valid JSON, repeats a JSON key, or is nested too deeply.");
        }
        try {
            return new Parsed(new Schema.Parser().parse(json), source);
        } catch (AvroRuntimeException e) {
            return describe(String.valueOf(e.getMessage()));
        }
    }

    private static Failed describe(String message) {
        Matcher undefined = UNDEFINED.matcher(message);
        if (undefined.find()) {
            return new Failed(Code.UNRESOLVED_REFERENCE,
                    "Type " + undefined.group(1) + " is not defined in this file. External references are not supported.");
        }
        Matcher badDefault = BAD_DEFAULT.matcher(message);
        if (badDefault.find()) {
            return new Failed(Code.INVALID_SCHEMA,
                    "Field " + badDefault.group(1) + " has a default that does not match its type.");
        }
        Matcher duplicate = DUPLICATE_FIELD.matcher(message);
        if (duplicate.find()) {
            return new Failed(Code.INVALID_SCHEMA,
                    "Record " + duplicate.group(2) + " declares field " + duplicate.group(1) + " more than once.");
        }
        return new Failed(Code.INVALID_SCHEMA, "Avro does not accept this as a schema.");
    }
}

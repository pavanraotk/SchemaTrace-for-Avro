package io.github.pavanraotk.schematrace.core;

import org.apache.avro.Schema;
import org.apache.avro.SchemaCompatibility.Incompatibility;

/** Fixed sentences for each engine result. They name types, fields and symbols, but never default values. */
final class Explanations {

    private Explanations() {}

    static String explain(Direction direction, String path, Incompatibility incompatibility) {
        Schema reader = incompatibility.getReaderFragment();
        Schema writer = incompatibility.getWriterFragment();
        String cause = switch (incompatibility.getType()) {
            case READER_FIELD_MISSING_DEFAULT_VALUE -> direction == Direction.BACKWARD
                    ? "The candidate schema adds field " + path + " without a default value."
                    : "The candidate schema removes field " + path + ", which has no default value in the baseline schema.";
            case TYPE_MISMATCH -> "At " + path + ", the " + direction.reader() + " type " + name(reader)
                    + " cannot read the " + direction.writer() + " type " + name(writer) + ".";
            case MISSING_UNION_BRANCH -> "At " + path + ", the " + direction.reader()
                    + " union has no branch that can read every " + direction.writer() + " type ("
                    + incompatibility.getMessage() + ").";
            case MISSING_ENUM_SYMBOLS -> "At " + path + ", the " + direction.reader() + " enum has no default and lacks symbols "
                    + incompatibility.getMessage() + ".";
            case FIXED_SIZE_MISMATCH -> "At " + path + ", the fixed size is " + reader.getFixedSize() + " in the "
                    + direction.reader() + " schema but " + writer.getFixedSize() + " in the " + direction.writer() + " schema.";
            case NAME_MISMATCH -> "At " + path + ", the " + direction.reader() + " type is named " + reader.getFullName()
                    + " but the " + direction.writer() + " type is named " + writer.getFullName() + ".";
        };
        return cause + " A consumer using the " + direction.reader()
                + " schema cannot reliably read records written using the " + direction.writer() + " schema.";
    }

    private static String name(Schema schema) {
        return switch (schema.getType()) {
            case RECORD, ENUM, FIXED -> schema.getFullName();
            default -> schema.getType().getName();
        };
    }
}

package io.github.pavanraotk.schematrace.core;

/** A change the Avro engine accepts but which can still alter meaning. It never changes a verdict. */
public record Warning(Code code, String path, String message) {

    public enum Code {
        /** Avro resolution ignores logical types, so stored values are silently reinterpreted. */
        LOGICAL_TYPE_CHANGED,
        /** Avro ignores an unknown or invalid logicalType annotation without an error. */
        LOGICAL_TYPE_IGNORED,
        /** Avro Java matches these types by short name; generated classes and other tools may not. */
        NAMESPACE_CHANGED
    }
}

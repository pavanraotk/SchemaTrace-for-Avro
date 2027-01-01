package io.github.pavanraotk.schematrace.core;

/** Builds small schemas for tests. */
final class Schemas {

    static final String ID = field("id", "\"string\"");

    private Schemas() {}

    static String record(String... fields) {
        return named("Order", fields);
    }

    static String named(String name, String... fields) {
        return "{\"type\":\"record\",\"name\":\"" + name + "\",\"fields\":[" + String.join(",", fields) + "]}";
    }

    static String field(String name, String type) {
        return "{\"name\":\"" + name + "\",\"type\":" + type + "}";
    }

    static String field(String name, String type, String defaultValue) {
        return "{\"name\":\"" + name + "\",\"type\":" + type + ",\"default\":" + defaultValue + "}";
    }

    static String symbols(String... symbols) {
        return "{\"type\":\"enum\",\"name\":\"Status\",\"symbols\":[\"" + String.join("\",\"", symbols) + "\"]}";
    }

    static String decimal(int precision, int scale) {
        return "{\"type\":\"bytes\",\"logicalType\":\"decimal\",\"precision\":" + precision + ",\"scale\":" + scale + "}";
    }

    static Analysis analyze(String baseline, String candidate) {
        return CompatibilityAnalyzer.analyze(SchemaReader.read(baseline), SchemaReader.read(candidate));
    }
}

package io.github.pavanraotk.schematrace.core;

import java.io.IOException;
import java.io.StringReader;
import java.util.Optional;
import java.util.Properties;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** The text of the project file that holds the team's policy. Reading and writing the file is up to the caller. */
public final class PolicyFile {

    public static final String NAME = "schematrace.properties";

    private static final String KEY = "policy";
    private static final Pattern LINE = Pattern.compile("(?m)^[ \\t]*" + KEY + "[ \\t]*[=:].*$");
    private static final String HEADER = "# The Avro compatibility this team requires, checked by SchemaTrace for Avro.\n";

    private PolicyFile() {}

    /** Empty if there is no policy or it is not recognised, so a typing mistake never becomes some other policy. */
    public static Optional<CompatibilityPolicy> read(String text) {
        Properties properties = new Properties();
        try {
            properties.load(new StringReader(text));
        } catch (IOException | IllegalArgumentException e) {
            return Optional.empty();
        }
        return CompatibilityPolicy.parse(properties.getProperty(KEY, "").strip());
    }

    /** Changes only the policy line, keeping comments and anything else in the file. */
    public static String update(String text, CompatibilityPolicy policy) {
        String line = KEY + "=" + policy.name();
        if (text.isBlank()) {
            return HEADER + line + "\n";
        }
        Matcher existing = LINE.matcher(text);
        if (existing.find()) {
            return existing.replaceAll(line);
        }
        return text + (text.endsWith("\n") ? "" : "\n") + line + "\n";
    }
}

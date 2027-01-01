package io.github.pavanraotk.schematrace.core;

import com.fasterxml.jackson.core.JsonFactory;
import com.fasterxml.jackson.core.JsonLocation;
import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.core.JsonToken;
import com.fasterxml.jackson.core.StreamReadConstraints;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** The schema's JSON with positions, which Avro's own model does not keep. */
public final class SourceTree {

    /** Bounds the recursion in this class, in Avro's parser and in the engine. */
    static final int MAX_DEPTH = 256;

    private static final JsonFactory JSON = JsonFactory.builder()
            // Jackson otherwise keeps the last duplicate, hiding part of the schema from the analysis.
            .enable(com.fasterxml.jackson.core.StreamReadFeature.STRICT_DUPLICATE_DETECTION)
            .streamReadConstraints(StreamReadConstraints.builder().maxNestingDepth(MAX_DEPTH).build())
            .build()
            // Avro accepts comments in .avsc files.
            .enable(JsonParser.Feature.ALLOW_COMMENTS);

    private static final Set<String> NAMED_TYPES = Set.of("record", "error", "enum", "fixed");

    /** Exactly one of text, members and items is non-null. */
    record Node(SourcePosition position, String text, Map<String, Node> members, List<Node> items) {

        Node member(String name) {
            return members == null ? null : members.get(name);
        }

        Node item(int index) {
            return items == null || index < 0 || index >= items.size() ? null : items.get(index);
        }
    }

    private final Node root;
    private final Map<String, Node> definitions = new HashMap<>();

    private SourceTree(Node root) {
        this.root = root;
        indexDefinitions(root, "");
    }

    static SourceTree parse(String text) throws IOException {
        try (JsonParser parser = JSON.createParser(text)) {
            if (parser.nextToken() == null) {
                throw new IOException("Empty document");
            }
            Node root = read(parser);
            if (parser.nextToken() != null) {
                throw new IOException("Content after the end of the schema");
            }
            return new SourceTree(root);
        }
    }

    Node root() {
        return root;
    }

    /** Returns where a named type is defined, or null. */
    Node definition(String fullName) {
        return definitions.get(fullName);
    }

    private static Node read(JsonParser parser) throws IOException {
        JsonLocation location = parser.currentTokenLocation();
        SourcePosition position = new SourcePosition(location.getLineNr(), location.getColumnNr());
        if (parser.currentToken() == JsonToken.START_OBJECT) {
            Map<String, Node> members = new LinkedHashMap<>();
            while (parser.nextToken() != JsonToken.END_OBJECT) {
                String name = parser.currentName();
                parser.nextToken();
                members.put(name, read(parser));
            }
            return new Node(position, null, members, null);
        }
        if (parser.currentToken() == JsonToken.START_ARRAY) {
            List<Node> items = new ArrayList<>();
            while (parser.nextToken() != JsonToken.END_ARRAY) {
                items.add(read(parser));
            }
            return new Node(position, null, null, items);
        }
        return new Node(position, parser.getText(), null, null);
    }

    /** Visits only the places where Avro looks for types, so a default value that resembles a type is never indexed. */
    private void indexDefinitions(Node type, String namespace) {
        if (type == null || type.text() != null) {
            return;
        }
        if (type.items() != null) {
            type.items().forEach(branch -> indexDefinitions(branch, namespace));
            return;
        }
        Node kind = type.member("type");
        if (kind == null || kind.text() == null) {
            indexDefinitions(kind, namespace);
            return;
        }
        String inner = namespace;
        Node name = type.member("name");
        if (NAMED_TYPES.contains(kind.text()) && name != null && name.text() != null) {
            int dot = name.text().lastIndexOf('.');
            Node declared = type.member("namespace");
            if (dot >= 0) {
                inner = name.text().substring(0, dot);
            } else if (declared != null && declared.text() != null) {
                inner = declared.text();
            }
            String shortName = name.text().substring(dot + 1);
            definitions.putIfAbsent(inner.isEmpty() ? shortName : inner + "." + shortName, type);
        }
        Node fields = type.member("fields");
        if (fields != null && fields.items() != null) {
            for (Node field : fields.items()) {
                indexDefinitions(field.member("type"), inner);
            }
        }
        indexDefinitions(type.member("items"), inner);
        indexDefinitions(type.member("values"), inner);
    }
}

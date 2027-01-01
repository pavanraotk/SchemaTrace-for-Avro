package io.github.pavanraotk.schematrace.core;

import io.github.pavanraotk.schematrace.core.ParseResult.Parsed;
import io.github.pavanraotk.schematrace.core.SourceTree.Node;
import java.util.Set;
import org.apache.avro.Schema;

/**
 * Turns the engine's incompatibility location into a readable path and a source position.
 *
 * <p>The location resembles a JSON Pointer into the reader schema, but cannot be used as one: it passes through named
 * references that the text spells only by name, and includes branch numbers belonging to the <em>writer's</em> union.
 */
final class ReaderLocator {

    private static final Set<String> COMPLEX = Set.of("record", "error", "enum", "fixed", "array", "map");

    /** @param node null if the text cannot be matched exactly */
    record Located(String path, Node node) {

        SourcePosition position() {
            return node == null ? null : node.position();
        }
    }

    private ReaderLocator() {}

    /**
     * @param start schema the pointer is relative to, within {@code reader}
     * @param at its text, or null if unknown
     */
    static Located locate(Parsed reader, Schema start, Node at, String prefix, String pointer) {
        Schema schema = start;
        Node node = at;
        Schema.Field field = null;
        StringBuilder path = new StringBuilder(prefix);
        String[] segments = pointer.split("/");
        for (int i = 1; i < segments.length; i++) {
            String segment = segments[i];
            if (segment.isEmpty()) {
                continue;
            }
            if (Character.isDigit(segment.charAt(0))) {
                // A writer union branch: the reader has no such level.
                continue;
            }
            switch (segment) {
                case "fields" -> {
                    int index = Integer.parseInt(segments[++i]);
                    field = schema.getFields().get(index);
                    Node fields = member(definition(reader, node, schema), "fields");
                    node = fields == null ? null : fields.item(index);
                    path.append('.').append(field.name());
                }
                case "type" -> {
                    schema = field.schema();
                    node = member(node, "type");
                }
                case "items" -> {
                    node = member(definition(reader, node, schema), "items");
                    schema = schema.getElementType();
                    path.append("[]");
                }
                case "values" -> {
                    node = member(definition(reader, node, schema), "values");
                    schema = schema.getValueType();
                    path.append("{}");
                }
                case "name", "size", "symbols" -> node = member(definition(reader, node, schema), segment);
                default -> {
                    return new Located(path.toString(), null);
                }
            }
        }
        return new Located(path.toString(), node);
    }

    /** Follows a reference such as {@code "com.acme.Money"} or {@code {"type": "Money"}} to its definition. */
    static Node definition(Parsed reader, Node node, Schema schema) {
        Node current = node;
        while (current != null && current.members() != null) {
            Node type = current.member("type");
            if (type != null && type.text() != null && COMPLEX.contains(type.text())) {
                return current;
            }
            current = type;
        }
        return switch (schema.getType()) {
            case RECORD, ENUM, FIXED -> reader.source().definition(schema.getFullName());
            default -> null;
        };
    }

    /** Returns the text of a union branch, or null. */
    static Node branch(Node union, int index) {
        Node current = union;
        while (current != null && current.members() != null) {
            current = current.member("type");
        }
        return current == null ? null : current.item(index);
    }

    private static Node member(Node node, String name) {
        return node == null ? null : node.member(name);
    }
}

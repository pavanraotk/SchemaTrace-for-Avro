package io.github.pavanraotk.schematrace.core;

/**
 * One reason a direction fails.
 *
 * @param kind the engine's own incompatibility type
 * @param path readable path within the reader schema, such as {@code OrderCreated.lines[].price}
 * @param position position in the reader schema's text, or null if it cannot be mapped exactly
 */
public record Finding(Direction direction, String kind, String path, SourcePosition position, String explanation) {}

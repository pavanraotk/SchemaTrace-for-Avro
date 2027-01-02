package io.github.pavanraotk.schematrace.core;

import java.util.List;
import java.util.Set;

/**
 * One change between the two schemas. Default values are never repeated in the description.
 *
 * @param breaks the directions the Avro engine says this change breaks
 * @param inBaseline whether {@code path} and {@code position} refer to the baseline, as for a removed field
 * @param position null if there is no exact line
 * @param place the same place as {@code path}, one step for each level of the schema, and also naming the type in a union
 */
public record Difference(Kind kind, Effect effect, Set<Direction> breaks, String path, String description,
        boolean inBaseline, SourcePosition position, List<Step> place) {

    /** @param previousName what the baseline calls it, or null if the name is the same or there is only one */
    public record Step(Level level, String name, String previousName) {}

    public enum Level {
        /** The schema's outermost type. */
        ROOT,
        FIELD,
        /** The items of an array. */
        ITEMS,
        /** The values of a map. */
        VALUES,
        /** One type of a union that allows several besides null. */
        BRANCH
    }

    public enum Kind {
        FIELD_ADDED,
        FIELD_REMOVED,
        FIELD_RENAMED,
        FIELDS_REORDERED,
        TYPE_CHANGED,
        UNION_CHANGED,
        SYMBOLS_CHANGED,
        SIZE_CHANGED,
        NAME_CHANGED,
        ALIASES_CHANGED,
        DEFAULT_CHANGED,
        LOGICAL_TYPE_CHANGED
    }

    public enum Effect {
        /** The engine says it breaks at least one direction, whether or not the policy requires that direction. */
        BREAKING,
        /** The engine accepts it, but a value can be read with a different meaning. See the matching {@link Warning}. */
        RISK,
        /** The engine accepts it in both directions, and no known risk applies. It says nothing about application code. */
        HARMLESS,
        /** The engine could not answer. */
        UNKNOWN
    }
}

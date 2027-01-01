package io.github.pavanraotk.schematrace.core;

import java.util.Optional;

/** The compatibility a team requires, as chosen by the user. It is not read from a Schema Registry. */
public enum CompatibilityPolicy {
    BACKWARD,
    FORWARD,
    FULL,
    NONE;

    /** Reads a saved choice. Anything unrecognised counts as not configured, never as some default policy. */
    public static Optional<CompatibilityPolicy> parse(String saved) {
        for (CompatibilityPolicy policy : values()) {
            if (policy.name().equals(saved)) {
                return Optional.of(policy);
            }
        }
        return Optional.empty();
    }

    boolean requires(Direction direction) {
        return switch (this) {
            case BACKWARD -> direction == Direction.BACKWARD;
            case FORWARD -> direction == Direction.FORWARD;
            case FULL -> true;
            case NONE -> false;
        };
    }
}

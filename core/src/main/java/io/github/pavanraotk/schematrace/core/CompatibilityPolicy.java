package io.github.pavanraotk.schematrace.core;

import java.util.Optional;

/** The compatibility a team requires, as chosen by the user. It is not read from a Schema Registry. */
public enum CompatibilityPolicy {
    BACKWARD,
    FORWARD,
    FULL,
    BACKWARD_TRANSITIVE,
    FORWARD_TRANSITIVE,
    FULL_TRANSITIVE,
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

    /** Whether the candidate is judged against every selected version rather than one. */
    public boolean transitive() {
        return switch (this) {
            case BACKWARD_TRANSITIVE, FORWARD_TRANSITIVE, FULL_TRANSITIVE -> true;
            case BACKWARD, FORWARD, FULL, NONE -> false;
        };
    }

    public boolean requires(Direction direction) {
        return switch (this) {
            case BACKWARD, BACKWARD_TRANSITIVE -> direction == Direction.BACKWARD;
            case FORWARD, FORWARD_TRANSITIVE -> direction == Direction.FORWARD;
            case FULL, FULL_TRANSITIVE -> true;
            case NONE -> false;
        };
    }
}

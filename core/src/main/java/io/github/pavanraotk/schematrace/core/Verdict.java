package io.github.pavanraotk.schematrace.core;

public enum Verdict {
    COMPATIBLE,
    INCOMPATIBLE,
    /** The question could not be answered. Never to be presented as compatible. */
    UNKNOWN;

    /** Both must hold, so one failure settles it even if the other is unknown. */
    Verdict and(Verdict other) {
        if (this == INCOMPATIBLE || other == INCOMPATIBLE) {
            return INCOMPATIBLE;
        }
        return this == COMPATIBLE && other == COMPATIBLE ? COMPATIBLE : UNKNOWN;
    }
}

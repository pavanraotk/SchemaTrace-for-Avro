package io.github.pavanraotk.schematrace.core;

import java.util.List;

/** @param unknownReasons why a verdict is unknown; empty when both directions were answered */
public record Analysis(
        Verdict backward,
        Verdict forward,
        Verdict full,
        List<Finding> findings,
        List<Warning> warnings,
        List<String> unknownReasons,
        String engine) {}

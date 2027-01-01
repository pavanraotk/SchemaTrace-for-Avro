package io.github.pavanraotk.schematrace.core;

import java.util.List;

/**
 * @param differences every change found, whatever its effect; empty if either schema could not be read
 * @param unknownReasons why a verdict is unknown; empty when both directions were answered
 */
public record Analysis(
        Verdict backward,
        Verdict forward,
        Verdict full,
        List<Finding> findings,
        List<Warning> warnings,
        List<Difference> differences,
        List<String> unknownReasons,
        String engine) {}

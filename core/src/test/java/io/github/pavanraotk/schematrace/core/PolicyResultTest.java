package io.github.pavanraotk.schematrace.core;

import static io.github.pavanraotk.schematrace.core.Schemas.ID;
import static io.github.pavanraotk.schematrace.core.Schemas.analyze;
import static io.github.pavanraotk.schematrace.core.Schemas.decimal;
import static io.github.pavanraotk.schematrace.core.Schemas.field;
import static io.github.pavanraotk.schematrace.core.Schemas.record;
import static io.github.pavanraotk.schematrace.core.Verdict.COMPATIBLE;
import static io.github.pavanraotk.schematrace.core.Verdict.INCOMPATIBLE;
import static io.github.pavanraotk.schematrace.core.Verdict.UNKNOWN;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;

class PolicyResultTest {

    private static final String STRING = "\"string\"";
    private static final String WITH_CURRENCY = record(ID, field("currency", STRING));

    private static PolicyResult judge(CompatibilityPolicy policy, Analysis analysis) {
        return PolicyResult.evaluate(Optional.of(policy), analysis);
    }

    /** Section 4 of PRD amendment 01, row by row. */
    @ParameterizedTest(name = "{0}: backward {1}, forward {2} -> {3}")
    @CsvSource({
        "FORWARD,  INCOMPATIBLE, COMPATIBLE,   PASS",
        "BACKWARD, INCOMPATIBLE, COMPATIBLE,   FAIL",
        "FULL,     COMPATIBLE,   INCOMPATIBLE, FAIL",
        "FULL,     COMPATIBLE,   COMPATIBLE,   PASS",
        "FORWARD,  UNKNOWN,      COMPATIBLE,   PASS",
        "FORWARD,  COMPATIBLE,   UNKNOWN,      UNKNOWN",
        "FULL,     INCOMPATIBLE, UNKNOWN,      FAIL",
        "FULL,     COMPATIBLE,   UNKNOWN,      UNKNOWN",
        "NONE,     INCOMPATIBLE, INCOMPATIBLE, NOT_ENFORCED",
        ",         COMPATIBLE,   COMPATIBLE,   NOT_CONFIGURED"
    })
    void matchesTheAmendment(CompatibilityPolicy policy, Verdict backward, Verdict forward, PolicyResult.Verdict expected) {
        Analysis analysis = new Analysis(backward, forward, backward.and(forward), List.of(), List.of(), List.of(), List.of(), "test");
        assertEquals(expected, PolicyResult.evaluate(Optional.ofNullable(policy), analysis).verdict());
    }

    @Test
    void explainsAViolationInTermsOfThePolicy() {
        PolicyResult result = judge(CompatibilityPolicy.FORWARD, analyze(WITH_CURRENCY, record(ID)));

        assertEquals(PolicyResult.Verdict.FAIL, result.verdict());
        assertEquals("FORWARD compatibility failed because the candidate schema removes field Order.currency, which has no default"
                + " value in the baseline schema. A consumer using the baseline schema cannot reliably read records written using"
                + " the candidate schema.", result.violations().getFirst().explanation());
    }

    @Test
    void fullNamesTheFailedDirection() {
        PolicyResult result = judge(CompatibilityPolicy.FULL, analyze(WITH_CURRENCY, record(ID)));
        assertTrue(result.violations().getFirst().explanation().startsWith("FULL compatibility failed in the forward direction because"));
    }

    @Test
    void failuresOutsideThePolicyStayVisibleWithoutFailingIt() {
        PolicyResult result = judge(CompatibilityPolicy.FORWARD, analyze(record(ID), WITH_CURRENCY));

        assertEquals(PolicyResult.Verdict.PASS, result.verdict());
        assertTrue(result.violations().isEmpty());
        assertEquals(INCOMPATIBLE, result.analysis().backward());
        assertEquals(1, result.analysis().findings().size());
    }

    @Test
    void changingThePolicyChangesOnlyThePolicyVerdict() {
        Analysis analysis = analyze(record(ID), WITH_CURRENCY);
        PolicyResult forward = judge(CompatibilityPolicy.FORWARD, analysis);
        PolicyResult backward = judge(CompatibilityPolicy.BACKWARD, analysis);

        assertEquals(PolicyResult.Verdict.PASS, forward.verdict());
        assertEquals(PolicyResult.Verdict.FAIL, backward.verdict());
        assertEquals(forward.analysis(), backward.analysis());
    }

    @ParameterizedTest
    @EnumSource(CompatibilityPolicy.class)
    void invalidSchemasNeverPass(CompatibilityPolicy policy) {
        for (Analysis analysis : List.of(analyze("{", record(ID)), analyze(record(ID), record(ID, ID)))) {
            PolicyResult result = judge(policy, analysis);
            assertNotEquals(PolicyResult.Verdict.PASS, result.verdict());
            assertFalse(result.analysis().unknownReasons().isEmpty());
        }
    }

    @ParameterizedTest
    @EnumSource(CompatibilityPolicy.class)
    void warningsStayVisibleWhateverTheVerdict(CompatibilityPolicy policy) {
        PolicyResult result = judge(policy, analyze(record(field("d", decimal(10, 2))), record(field("d", decimal(10, 4)))));
        assertEquals(1, result.analysis().warnings().size());
    }

    /** A real comparison where one direction is unknown and the required one is not. */
    @Test
    void anUnknownOutsideThePolicyDoesNotBlockIt() {
        Analysis analysis = analyze(record(ID, field("b", STRING, "\"\"")),
                record("{\"name\":\"id\",\"type\":\"string\",\"aliases\":[\"b\"]}"));

        assertEquals(UNKNOWN, analysis.backward());
        assertEquals(COMPATIBLE, analysis.forward());
        assertEquals(PolicyResult.Verdict.PASS, judge(CompatibilityPolicy.FORWARD, analysis).verdict());
        assertEquals(PolicyResult.Verdict.UNKNOWN, judge(CompatibilityPolicy.BACKWARD, analysis).verdict());
        assertEquals(1, analysis.unknownReasons().size());
    }

    @ParameterizedTest
    @EnumSource(CompatibilityPolicy.class)
    void aSavedPolicyIsReadBack(CompatibilityPolicy policy) {
        assertEquals(Optional.of(policy), CompatibilityPolicy.parse(policy.name()));
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "forward", "FORWARD_TRANSITIVES", "junk"})
    void anUnrecognisedSavedPolicyIsNotConfigured(String saved) {
        assertEquals(Optional.empty(), CompatibilityPolicy.parse(saved));
        assertEquals(Optional.empty(), CompatibilityPolicy.parse(null));
    }

    /**
     * Why FORWARD alone cannot protect consumers on unknown versions (ST-012): each step passes against the version before
     * it, yet a consumer still on version 1 breaks.
     */
    @Test
    void forwardAgainstTheLatestVersionCanMissAnOlderConsumer() {
        String v1 = record(ID, field("currency", STRING));
        String v2 = record(ID, field("currency", STRING, "\"NZD\""));
        String v3 = record(ID);

        assertEquals(PolicyResult.Verdict.PASS, judge(CompatibilityPolicy.FORWARD, analyze(v1, v2)).verdict());
        assertEquals(PolicyResult.Verdict.PASS, judge(CompatibilityPolicy.FORWARD, analyze(v2, v3)).verdict());
        assertEquals(PolicyResult.Verdict.FAIL, judge(CompatibilityPolicy.FORWARD, analyze(v1, v3)).verdict());
    }
}

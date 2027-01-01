package io.github.pavanraotk.schematrace.core;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Optional;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class HistoryResultTest {

    /** Each letter is one version's result: Compatible, Incompatible or Unknown. */
    private static List<HistoryResult.Compared> versions(String backward, String forward) {
        return Stream.iterate(0, i -> i < backward.length(), i -> i + 1)
                .map(i -> {
                    Verdict back = verdict(backward.charAt(i));
                    Verdict ahead = verdict(forward.charAt(i));
                    return new HistoryResult.Compared("v" + i,
                            new Analysis(back, ahead, back.and(ahead), List.of(), List.of(), List.of(), List.of(), "test"));
                }).toList();
    }

    private static Verdict verdict(char letter) {
        return switch (letter) {
            case 'C' -> Verdict.COMPATIBLE;
            case 'I' -> Verdict.INCOMPATIBLE;
            default -> Verdict.UNKNOWN;
        };
    }

    @ParameterizedTest(name = "{0}: backward {1}, forward {2} -> {3}")
    @CsvSource({
        "FORWARD_TRANSITIVE,  III, CCC, PASS",
        "FORWARD_TRANSITIVE,  CCC, CIC, FAIL",
        "FORWARD_TRANSITIVE,  CCC, CUC, UNKNOWN",
        "FORWARD_TRANSITIVE,  CCC, UIC, FAIL",
        "BACKWARD_TRANSITIVE, CCI, CCC, FAIL",
        "BACKWARD_TRANSITIVE, CCC, III, PASS",
        "FULL_TRANSITIVE,     CCC, CCI, FAIL",
        "FULL_TRANSITIVE,     CCC, CCU, UNKNOWN",
        "FULL_TRANSITIVE,     CCC, CCC, PASS",
        "FORWARD,             C,   I,   FAIL",
        "NONE,                I,   I,   NOT_ENFORCED",
        ",                    C,   C,   NOT_CONFIGURED"
    })
    void anyFailureFailsAndAnyGapIsUnknown(
            CompatibilityPolicy policy, String backward, String forward, PolicyResult.Verdict expected) {
        assertEquals(expected, HistoryResult.evaluate(Optional.ofNullable(policy), versions(backward, forward)).verdict());
    }

    @Test
    void noVersionsIsNotAPass() {
        HistoryResult result = HistoryResult.evaluate(Optional.of(CompatibilityPolicy.FORWARD_TRANSITIVE), List.of());
        assertEquals(PolicyResult.Verdict.UNKNOWN, result.verdict());
        assertEquals(Verdict.UNKNOWN, result.full());
    }

    @Test
    void directionsAreCombinedAcrossVersions() {
        HistoryResult result = HistoryResult.evaluate(
                Optional.of(CompatibilityPolicy.FORWARD_TRANSITIVE), versions("CCI", "CUC"));
        assertEquals(Verdict.INCOMPATIBLE, result.backward());
        assertEquals(Verdict.UNKNOWN, result.forward());
        assertEquals(Verdict.INCOMPATIBLE, result.full());
    }

    @Test
    void anOrdinaryPolicyNeverCoversSeveralVersions() {
        List<HistoryResult.Compared> two = versions("CC", "CC");
        assertThrows(IllegalArgumentException.class,
                () -> HistoryResult.evaluate(Optional.of(CompatibilityPolicy.FORWARD), two));
        assertThrows(IllegalArgumentException.class, () -> HistoryResult.evaluate(Optional.empty(), two));
    }

    @Test
    void thePolicyFileKeepsOtherContent() {
        String created = PolicyFile.update("", CompatibilityPolicy.FORWARD);
        assertEquals(Optional.of(CompatibilityPolicy.FORWARD), PolicyFile.read(created));
        assertEquals("# ours\nother=1\npolicy=FULL_TRANSITIVE\nlast=2\n",
                PolicyFile.update("# ours\nother=1\npolicy = FORWARD\nlast=2\n", CompatibilityPolicy.FULL_TRANSITIVE));
        assertEquals("other=1\npolicy=NONE\n", PolicyFile.update("other=1", CompatibilityPolicy.NONE));
    }

    @Test
    void anUnclearPolicyFileIsNotConfigured() {
        for (String text : List.of("", "policy=", "policy=forward", "policy=FORWARDS", "#policy=FORWARD", "policy=\\u00zz")) {
            assertTrue(PolicyFile.read(text).isEmpty(), text);
        }
        assertEquals(Optional.of(CompatibilityPolicy.BACKWARD), PolicyFile.read("policy : BACKWARD  \r\n"));
    }
}

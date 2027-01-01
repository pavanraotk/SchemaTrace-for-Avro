package io.github.pavanraotk.schematrace.core;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.stream.Collectors;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** Keeps the answers in examples/README.md true. */
class ExamplesTest {

    private static final Path PAYMENTS = Path.of(System.getProperty("schematrace.examples"), "payments");

    private static PolicyResult forward(String baseline, String candidate) throws IOException {
        return PolicyResult.evaluate(Optional.of(CompatibilityPolicy.FORWARD),
                Schemas.analyze(Files.readString(PAYMENTS.resolve(baseline)), Files.readString(PAYMENTS.resolve(candidate))));
    }

    @ParameterizedTest
    @CsvSource({"v1, v2", "v2, v3", "v3, v4"})
    void everyReleaseFollowedThePolicy(String before, String after) throws IOException {
        assertEquals(PolicyResult.Verdict.PASS, forward("history/" + before + ".avsc", "history/" + after + ".avsc").verdict());
    }

    @ParameterizedTest(name = "{0}")
    @CsvSource({
        "add-merchant-id,     PASS, PASS, PASS, PASS, 0",
        "remove-reference,    PASS, PASS, PASS, PASS, 0",
        "remove-currency,     FAIL, FAIL, PASS, PASS, 0",
        "remove-channel,      PASS, FAIL, FAIL, FAIL, 0",
        "add-refunded-status, FAIL, FAIL, FAIL, FAIL, 0",
        "widen-attempt,       FAIL, FAIL, FAIL, FAIL, 0",
        "rename-amount,       FAIL, FAIL, FAIL, FAIL, 0",
        "change-amount-scale, PASS, PASS, PASS, PASS, 1"
    })
    void proposedChangesHaveTheDocumentedAnswers(String change, PolicyResult.Verdict v1, PolicyResult.Verdict v2,
            PolicyResult.Verdict v3, PolicyResult.Verdict v4, int warnings) throws IOException {
        PolicyResult.Verdict[] expected = {v1, v2, v3, v4};
        for (int i = 0; i < expected.length; i++) {
            PolicyResult result = forward("history/v" + (i + 1) + ".avsc", "changes/" + change + ".avsc");
            assertEquals(expected[i], result.verdict(), "against v" + (i + 1));
            assertEquals(warnings, result.analysis().warnings().size());
        }
    }

    @ParameterizedTest(name = "{0}")
    @CsvSource({
        "add-merchant-id,     merchantId,    BREAKING",
        "remove-reference,    reference,     HARMLESS",
        "remove-currency,     currency,      HARMLESS",
        "remove-channel,      channel,       BREAKING",
        "add-refunded-status, status,        BREAKING",
        "widen-attempt,       attempt,       BREAKING",
        "rename-amount,       settledAmount, BREAKING",
        "change-amount-scale, amount,        RISK"
    })
    void proposedChangesAreListedAgainstTheLatestVersion(String change, String field, Difference.Effect effect) throws IOException {
        List<Difference> differences = forward("history/v4.avsc", "changes/" + change + ".avsc").analysis().differences();
        assertEquals(1, differences.size(), differences::toString);
        assertEquals("PaymentSettled." + field, differences.getFirst().path());
        assertEquals(effect, differences.getFirst().effect());
    }

    @ParameterizedTest(name = "{0}")
    @CsvSource({
        "add-merchant-id,     PASS, ''",
        "remove-reference,    PASS, ''",
        "remove-currency,     FAIL, v1 v2",
        "remove-channel,      FAIL, v2 v3 v4",
        "add-refunded-status, FAIL, v1 v2 v3 v4",
        "change-amount-scale, PASS, ''"
    })
    void transitiveChecksNameTheVersionsThatFail(String change, PolicyResult.Verdict expected, String failing) throws IOException {
        List<HistoryResult.Compared> compared = new ArrayList<>();
        for (String version : List.of("v1", "v2", "v3", "v4")) {
            compared.add(new HistoryResult.Compared(version,
                    forward("history/" + version + ".avsc", "changes/" + change + ".avsc").analysis()));
        }
        HistoryResult result = HistoryResult.evaluate(Optional.of(CompatibilityPolicy.FORWARD_TRANSITIVE), compared);
        assertEquals(expected, result.verdict());
        assertEquals(failing, result.versions().stream()
                .filter(version -> version.result().verdict() == PolicyResult.Verdict.FAIL)
                .map(HistoryResult.Version::label).collect(Collectors.joining(" ")));
    }
}

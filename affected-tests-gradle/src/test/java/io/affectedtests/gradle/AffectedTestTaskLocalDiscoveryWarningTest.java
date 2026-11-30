package io.affectedtests.gradle;

import io.affectedtests.core.AffectedTestsEngine.AffectedTestsResult;
import io.affectedtests.core.AffectedTestsEngine.Buckets;
import io.affectedtests.core.AffectedTestsEngine.EscalationReason;
import io.affectedtests.core.config.Action;
import io.affectedtests.core.config.AffectedTestsConfig;
import io.affectedtests.core.config.Mode;
import io.affectedtests.core.config.Situation;
import org.junit.jupiter.api.Test;

import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AffectedTestTaskLocalDiscoveryWarningTest {

    private static AffectedTestsResult makeResult(Situation situation,
                                                  Action action,
                                                  boolean skipped,
                                                  int fqnCount) {
        Set<String> fqns = new java.util.LinkedHashSet<>();
        for (int i = 0; i < fqnCount; i++) {
            fqns.add("com.example.Test" + i);
        }
        return new AffectedTestsResult(
                fqns, Map.of(),
                Set.of("src/main/java/com/example/Foo.java"),
                Set.of("com.example.Foo"), Set.copyOf(fqns),
                new Buckets(Set.of(), Set.of(),
                        Set.of("src/main/java/com/example/Foo.java"),
                        Set.of(), Set.of()),
                false, skipped,
                situation, action,
                EscalationReason.NONE);
    }

    // ------------------------------------------------------------------
    // v2.2 — Risk C: LOCAL + DISCOVERY_INCOMPLETE + SELECTED WARN gate
    //
    // The instance method that actually emits the WARN is one-liner
    // plumbing over the Gradle logger; all decision logic lives in
    // shouldWarnLocalDiscoveryIncomplete (pure) and the message in
    // formatLocalDiscoveryIncompleteWarning (pure). The tests exercise
    // each guard on the pure gate so a regression on any of the four
    // conditions (mode, situation, action, skipped/empty) surfaces in
    // ms — without requiring a log-capture fixture — and mirrors what
    // the Javadoc already promised.
    // ------------------------------------------------------------------
    private static AffectedTestsConfig configWithMode(Mode mode) {
        return AffectedTestsConfig.builder().mode(mode).build();
    }

    @Test
    void riskCWarnFiresOnLocalDiscoveryIncompleteSelectedWithFqns() {
        // The one combination the v2.2 fix was added for: LOCAL keeps
        // `onDiscoveryIncomplete = SELECTED` by design, so the engine
        // hands back a non-empty partial selection and the task must
        // surface that silently-partial result to the operator.
        AffectedTestsConfig config = configWithMode(Mode.LOCAL);
        AffectedTestsResult result = makeResult(
                Situation.DISCOVERY_INCOMPLETE, Action.SELECTED, false, 3);

        assertTrue(AffectedTestTask.shouldWarnLocalDiscoveryIncomplete(config, result),
                "LOCAL + DISCOVERY_INCOMPLETE + SELECTED + non-empty FQNs is the exact "
                        + "v2.2 Risk C scenario — dropping the WARN here re-opens the silent "
                        + "partial-selection hole that CAR-5190 surfaced");
    }

    @Test
    void riskCWarnSuppressedInCiModeOnIdenticalResult() {
        // CI (and STRICT) default onDiscoveryIncomplete to FULL_SUITE
        // so the engine never hands them a "SELECTED on incomplete
        // discovery" result through the mode default. But a CI
        // operator who explicitly overrode that to SELECTED should
        // still NOT see a LOCAL-branded WARN — it would name the
        // wrong mode and mis-guide the operator. Pin the gate on
        // effectiveMode, not on the situation alone.
        AffectedTestsConfig config = configWithMode(Mode.CI);
        AffectedTestsResult result = makeResult(
                Situation.DISCOVERY_INCOMPLETE, Action.SELECTED, false, 3);

        assertFalse(AffectedTestTask.shouldWarnLocalDiscoveryIncomplete(config, result),
                "CI must never emit the LOCAL-specific WARN — wording names LOCAL's "
                        + "onDiscoveryIncomplete default and would be factually wrong in CI");
    }

    @Test
    void riskCWarnSuppressedOnDiscoverySuccess() {
        // DISCOVERY_SUCCESS with no parse failures is the happy path.
        // The WARN is for parse-failure-induced partial selections
        // specifically — any other situation triggering it would train
        // operators that the signal means nothing.
        AffectedTestsConfig config = configWithMode(Mode.LOCAL);
        AffectedTestsResult result = makeResult(
                Situation.DISCOVERY_SUCCESS, Action.SELECTED, false, 3);

        assertFalse(AffectedTestTask.shouldWarnLocalDiscoveryIncomplete(config, result),
                "DISCOVERY_SUCCESS must never emit the WARN — there is no incomplete "
                        + "discovery to warn about");
    }

    @Test
    void riskCWarnSuppressedOnFullSuiteEscalation() {
        // An operator running LOCAL mode with an explicit
        // `onDiscoveryIncomplete='full_suite'` override gets
        // DISCOVERY_INCOMPLETE + FULL_SUITE. No silent partial
        // selection exists (the full suite will run), so the WARN
        // would contradict the explicit operator choice.
        AffectedTestsConfig config = configWithMode(Mode.LOCAL);
        AffectedTestsResult result = makeResult(
                Situation.DISCOVERY_INCOMPLETE, Action.FULL_SUITE, false, 0);

        assertFalse(AffectedTestTask.shouldWarnLocalDiscoveryIncomplete(config, result),
                "FULL_SUITE escalation removes the under-testing risk — the WARN must "
                        + "NOT fire or it would contradict the operator's explicit choice to "
                        + "escalate");
    }

    @Test
    void riskCWarnSuppressedWhenEngineRewritesToSkipped() {
        // The engine treats SELECTED with nothing to dispatch as
        // skipped=true (`action == SELECTED && situation != DISCOVERY_SUCCESS`
        // → skipped). Without this guard the WARN would fire
        // "(0 test classes)" and then the task would bail before
        // running anything — two contradictory log lines from the
        // same code path.
        AffectedTestsConfig config = configWithMode(Mode.LOCAL);
        AffectedTestsResult result = makeResult(
                Situation.DISCOVERY_INCOMPLETE, Action.SELECTED, true, 0);

        assertFalse(AffectedTestTask.shouldWarnLocalDiscoveryIncomplete(config, result),
                "skipped=true means the engine already routed this run to nothing-to-dispatch "
                        + "— firing the WARN would claim a partial selection was accepted when "
                        + "nothing was actually dispatched");
    }

    @Test
    void riskCWarnSuppressedWhenFqnListIsEmptyWithoutSkipped() {
        // Defensive: should-never-happen but if a future code path
        // lands SELECTED + empty FQNs without the skipped flag, the
        // WARN must still suppress so an operator is never told a
        // zero-count selection was "accepted".
        AffectedTestsConfig config = configWithMode(Mode.LOCAL);
        AffectedTestsResult result = makeResult(
                Situation.DISCOVERY_INCOMPLETE, Action.SELECTED, false, 0);

        assertFalse(AffectedTestTask.shouldWarnLocalDiscoveryIncomplete(config, result),
                "Empty FQN list means no partial selection was actually honoured — the "
                        + "WARN must suppress even if the engine forgot to mark the result skipped");
    }

    @Test
    void riskCWarnMessageNamesMarkerAndEscalationKnob() {
        // The marker substring doubles as a grep target for CI
        // alerting (see LOCAL_DISCOVERY_INCOMPLETE_WARNING_MARKER
        // javadoc) and the message must name the exact knob an
        // operator can flip — anything vaguer sends the operator
        // grepping through the CHANGELOG.
        String message = AffectedTestTask.formatLocalDiscoveryIncompleteWarning(3);

        assertTrue(message.contains(AffectedTestTask.LOCAL_DISCOVERY_INCOMPLETE_WARNING_MARKER),
                "Message must contain the stable marker substring so grep-based alerting "
                        + "keeps working across wording refreshes");
        assertTrue(message.contains("3 test classes"),
                "Plural form must render the count — ambiguity on "
                        + "'how much did we actually accept' defeats the WARN's purpose. Got: "
                        + message);
        assertTrue(message.contains("onDiscoveryIncomplete = 'full_suite'"),
                "Message must name the exact knob so the fix is mechanical, not a "
                        + "CHANGELOG-grep exercise. Got: " + message);
    }

    @Test
    void riskCWarnMessageUsesSingularForExactlyOneFqn() {
        // Plurality drift between "1 test class" and "1 test classes"
        // is the sort of micro-bug that makes the message read like
        // it was written by someone who doesn't use English, and
        // operators lose trust fast. Pin it.
        String message = AffectedTestTask.formatLocalDiscoveryIncompleteWarning(1);

        assertTrue(message.contains("1 test class "),
                "Singular 1 must render as '1 test class' (no trailing s) — got: " + message);
        assertFalse(message.contains("1 test classes"),
                "Plural fallthrough on count=1 would look like a generated-from-template "
                        + "bug and cost the signal its credibility. Got: " + message);
    }
}

package io.affectedtests.gradle;

import io.affectedtests.core.AffectedTestsEngine.AffectedTestsResult;
import io.affectedtests.core.AffectedTestsEngine.Buckets;
import io.affectedtests.core.AffectedTestsEngine.EscalationReason;
import io.affectedtests.core.config.Action;
import io.affectedtests.core.config.AffectedTestsConfig;
import io.affectedtests.core.config.Mode;
import io.affectedtests.core.config.Situation;
import io.affectedtests.core.config.SpringEscalationEffect;
import io.affectedtests.core.discovery.DiscoveryProfile;
import io.affectedtests.core.discovery.KotlinDiagnostics;
import io.affectedtests.core.discovery.SpringEscalation.Kind;
import io.affectedtests.core.discovery.SpringEscalation.Outcome;
import io.affectedtests.core.discovery.SpringEscalation.Trigger;
import org.gradle.api.GradleException;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class AffectedTestTaskSpringEscalationFormatTest {

    private static final AffectedTestsConfig CONFIG = AffectedTestsConfig.builder()
            .baseRef("origin/master").mode(Mode.CI).build();

    private static AffectedTestsResult resultWith(Outcome outcome) {
        return new AffectedTestsResult(
                Set.of(), Map.of(), Set.of(), Set.of(), Set.of(), Buckets.empty(),
                false, false, Situation.DISCOVERY_SUCCESS, Action.SELECTED,
                EscalationReason.NONE, Map.of(), DiscoveryProfile.empty(),
                KotlinDiagnostics.EMPTY, null, outcome);
    }

    private static final Outcome FIRED = new Outcome(SpringEscalationEffect.INTEGRATION_TESTS, List.of(
            new Trigger("src/main/java/com/example/SecurityConfig.java", "Configuration",
                    Kind.CONFIGURATION, SpringEscalationEffect.INTEGRATION_TESTS)));

    @Test
    void textBlockNamesTheFileAnnotationAndDecidingSetting() {
        List<String> lines = new java.util.ArrayList<>();

        AffectedTestTask.appendSpringEscalationBlock(lines, resultWith(FIRED));

        assertEquals(List.of(
                "Spring escalation:",
                "  src/main/java/com/example/SecurityConfig.java — @Configuration"
                        + " → onConfigurationClassChanged = integration_tests"), lines);
    }

    @Test
    void textBlockExplainsWhenAnotherRuleAlreadyWidenedToTheFullSuite() {
        AffectedTestsResult fullSuite = new AffectedTestsResult(
                Set.of(), Map.of(), Set.of(), Set.of(), Set.of(), Buckets.empty(),
                true, false, Situation.DISCOVERY_EMPTY, Action.FULL_SUITE,
                EscalationReason.RUN_ALL_IF_NO_MATCHES, Map.of(), DiscoveryProfile.empty(),
                KotlinDiagnostics.EMPTY, null, FIRED);
        List<String> lines = new java.util.ArrayList<>();

        AffectedTestTask.appendSpringEscalationBlock(lines, fullSuite);

        assertEquals(3, lines.size(), lines.toString());
        assertEquals("  The full suite already includes the integration tests.", lines.get(2));
    }

    @Test
    void textBlockSaysNoPatternMatchedWhenTheFallbackRanTheFullSuite() {
        AffectedTestsResult fallback = new AffectedTestsResult(
                Set.of(), Map.of(), Set.of(), Set.of(), Set.of(), Buckets.empty(),
                true, false, Situation.SPRING_CONFIG_CHANGED, Action.FULL_SUITE,
                EscalationReason.RUN_ALL_ON_SPRING_CONFIG_CHANGE, Map.of(), DiscoveryProfile.empty(),
                KotlinDiagnostics.EMPTY, null, FIRED);
        List<String> lines = new java.util.ArrayList<>();

        AffectedTestTask.appendSpringEscalationBlock(lines, fallback);

        assertEquals(3, lines.size(), lines.toString());
        assertEquals("  No test matched integrationTestPatterns, so the full suite runs.", lines.get(2));
    }

    @Test
    void textBlockIsSilentWhenNothingFired() {
        List<String> lines = new java.util.ArrayList<>();

        AffectedTestTask.appendSpringEscalationBlock(lines, resultWith(Outcome.NONE));

        assertTrue(lines.isEmpty());
    }

    @Test
    void jsonCarriesEffectAndTriggers() {
        String json = AffectedTestTask.renderExplainJson(CONFIG, resultWith(FIRED), Map.of());

        assertTrue(json.contains("\"springEscalation\":{\"effect\":\"INTEGRATION_TESTS\",\"triggers\":["
                + "{\"file\":\"src/main/java/com/example/SecurityConfig.java\","
                + "\"annotation\":\"Configuration\","
                + "\"setting\":\"onConfigurationClassChanged\","
                + "\"effect\":\"INTEGRATION_TESTS\"}]}"), json);
    }

    @Test
    void jsonShowsAnEmptyBlockWhenNothingFired() {
        String json = AffectedTestTask.renderExplainJson(CONFIG, resultWith(Outcome.NONE), Map.of());

        assertTrue(json.contains("\"springEscalation\":{\"effect\":\"OFF\",\"triggers\":[]}"), json);
    }

    @Test
    void invalidEffectFailsTheBuildWithTheSettingName() {
        GradleException e = assertThrows(GradleException.class,
                () -> AffectedTestTask.parseSpringEscalationEffect("everything", "onConfigurationClassChanged"));

        assertEquals("Unknown onConfigurationClassChanged value 'everything'. "
                + "Expected one of: full_suite, integration_tests, off.", e.getMessage());
    }

    @Test
    void springConfigChangedRowAppearsInTheActionMatrix() {
        AffectedTestsResult result = new AffectedTestsResult(
                Set.of(), Map.of(), Set.of(), Set.of(), Set.of(), Buckets.empty(),
                true, false, Situation.SPRING_CONFIG_CHANGED, Action.FULL_SUITE,
                EscalationReason.RUN_ALL_ON_SPRING_CONFIG_CHANGE);

        String json = AffectedTestTask.renderExplainJson(CONFIG, result, Map.of());

        assertTrue(json.contains("\"SPRING_CONFIG_CHANGED\":{\"action\":\"FULL_SUITE\""), json);
    }
}

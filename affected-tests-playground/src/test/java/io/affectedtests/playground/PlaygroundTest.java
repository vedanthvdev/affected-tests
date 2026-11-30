package io.affectedtests.playground;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PlaygroundTest {

    @TempDir
    Path root;

    private static String blob(String... pathAndContent) {
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < pathAndContent.length; i += 2) {
            out.append(pathAndContent[i]).append('\u0002').append(pathAndContent[i + 1]).append('\u0001');
        }
        return out.toString();
    }

    private String project() {
        return blob(
                "core/src/main/java/space/Rocket.java", "package space;\npublic class Rocket {}\n",
                "core/src/main/java/space/Engine.java", "package space;\npublic class Engine {}\n",
                "core/src/main/java/space/FlightConfig.java",
                "package space;\n@Configuration\npublic class FlightConfig {}\n",
                "core/src/test/java/space/RocketTest.java",
                "package space;\npublic class RocketTest { Rocket rocket; }\n",
                "core/src/test/java/space/EngineTest.java", "package space;\npublic class EngineTest {}\n",
                "e2e/src/test/java/space/LaunchIT.java", "package space;\npublic class LaunchIT { Engine engine; }\n",
                "e2e/src/test/java/space/OrbitIntegrationTest.java",
                "package space;\npublic class OrbitIntegrationTest {}\n");
    }

    private String analyse(String settings, String... changed) {
        Playground.init(root.toString(), project());
        String pinned = settings.contains("mode=") ? settings : "mode=local\n" + settings;
        return Playground.analyse(root.toString(), pinned, String.join(",", changed));
    }

    @Test
    void initWritesEveryFileAndReportsTheCount() {
        assertEquals("7", Playground.init(root.toString(), project()));
        assertTrue(root.resolve("core/src/main/java/space/Rocket.java").toFile().isFile());
    }

    @Test
    void selectsTheTestNamedAfterTheChangedClass() {
        String json = analyse("", "core/src/main/java/space/Rocket.java");

        assertTrue(json.contains("\"ok\":true"), json);
        assertTrue(json.contains("\"action\":\"SELECTED\""), json);
        assertTrue(json.contains("\"tests\":[\"space.RocketTest\"]"), json);
        assertTrue(json.contains("\"runAll\":false"), json);
    }

    @Test
    void usageStrategyPullsInTheIntegrationTestThatImportsTheClass() {
        String json = analyse("", "core/src/main/java/space/Engine.java");

        assertTrue(json.contains("space.EngineTest"), json);
        assertTrue(json.contains("space.LaunchIT"), json);
    }

    @Test
    void configurationClassRunsTheFullSuiteByDefault() {
        String json = analyse("", "core/src/main/java/space/FlightConfig.java");

        assertTrue(json.contains("\"situation\":\"SPRING_CONFIG_CHANGED\""), json);
        assertTrue(json.contains("\"action\":\"FULL_SUITE\""), json);
        assertTrue(json.contains("\"runAll\":true"), json);
        assertTrue(json.contains("\"springEffect\":\"FULL_SUITE\""), json);
        assertTrue(json.contains("\"annotation\":\"Configuration\""), json);
    }

    @Test
    void integrationTestsSettingSelectsOnlyTheIntegrationTests() {
        String json = analyse("onConfigurationClassChanged=integration_tests",
                "core/src/main/java/space/FlightConfig.java");

        assertTrue(json.contains("\"runAll\":false"), json);
        assertTrue(json.contains("space.LaunchIT"), json);
        assertTrue(json.contains("space.OrbitIntegrationTest"), json);
        assertFalse(json.contains("space.RocketTest"), json);
        assertTrue(json.contains("\"springEffect\":\"INTEGRATION_TESTS\""), json);
    }

    @Test
    void listSettingsUseTheUnitSeparator() {
        String json = analyse("onConfigurationClassChanged=integration_tests\n"
                        + "integrationTestPatterns=**/*IT\u001f**/*Nothing",
                "core/src/main/java/space/FlightConfig.java");

        assertTrue(json.contains("space.LaunchIT"), json);
        assertFalse(json.contains("space.OrbitIntegrationTest"), json);
    }

    @Test
    void modeIsCaseInsensitiveAndDrivesTheDecision() {
        String json = analyse("mode=STRICT", "core/src/main/java/space/Rocket.java");

        assertTrue(json.contains("\"ok\":true"), json);
        assertTrue(json.contains("(effective: STRICT)"), json);
    }

    @Test
    void explainTextIsTheRealRendererOutputWithModuleTaskPaths() {
        String json = analyse("", "core/src/main/java/space/Rocket.java");

        assertTrue(json.contains("=== Affected Tests"), json);
        assertTrue(json.contains(":core:test (1 test class)"), json);
    }

    @Test
    void explainJsonIsEmbeddedAsAString() {
        String json = analyse("", "core/src/main/java/space/Rocket.java");

        assertTrue(json.contains("\"explainJson\":\"{\\\"version\\\":4"), json);
    }

    @Test
    void noChangedFilesIsAnEmptyDiff() {
        String json = analyse("mode=local");

        assertTrue(json.contains("\"situation\":\"EMPTY_DIFF\""), json);
        assertTrue(json.contains("\"action\":\"SKIPPED\""), json);
    }

    @Test
    void malformedGlobIsReportedAsAnError() {
        String json = analyse("integrationTestPatterns=**/broken[", "core/src/main/java/space/FlightConfig.java");

        assertTrue(json.contains("\"ok\":false"), json);
        assertTrue(json.contains("invalid glob at integrationTestPatterns[0]"), json);
    }

    @Test
    void unknownSettingIsReportedAsAnError() {
        String json = analyse("nonsense=1", "core/src/main/java/space/Rocket.java");

        assertTrue(json.contains("\"ok\":false"), json);
        assertTrue(json.contains("Unknown setting 'nonsense'"), json);
    }

    @Test
    void invalidEnumValueIsReportedAsAnError() {
        String json = analyse("onConfigurationClassChanged=everything", "core/src/main/java/space/Rocket.java");

        assertTrue(json.contains("\"ok\":false"), json);
        assertTrue(json.contains("Expected one of: full_suite, integration_tests, off"), json);
    }

    @Test
    void kotlinIsNotASetting() {
        String json = analyse("kotlinEnabled=true", "core/src/main/java/space/Rocket.java");

        assertTrue(json.contains("Unknown setting 'kotlinEnabled'"), json);
    }

    @Test
    void defaultsReportTheEngineDefaults() {
        String json = Playground.defaults();

        assertTrue(json.contains("\"onConfigurationClassChanged\":\"full_suite\""), json);
        assertTrue(json.contains("\"configurationAnnotations\":[\"Configuration\",\"SpringBootConfiguration\",\"ConfigurationProperties\"]"), json);
        assertTrue(json.contains("\"transitiveDepth\":4"), json);
        assertTrue(json.contains("\"parallelDiscovery\":true"), json);
        assertTrue(json.contains("\"strategies\":[\"naming\",\"usage\",\"impl\",\"transitive\",\"headerEdges\"]"), json);
    }
}

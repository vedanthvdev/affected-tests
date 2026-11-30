package io.affectedtests.core.discovery;

import io.affectedtests.core.config.AffectedTestsConfig;
import io.affectedtests.core.config.SpringEscalationEffect;
import io.affectedtests.core.discovery.SpringEscalation.Kind;
import io.affectedtests.core.discovery.SpringEscalation.Outcome;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class SpringEscalationTest {

    private static final String CONFIG_FILE = "src/main/java/com/example/SecurityConfig.java";
    private static final String APP_FILE = "src/main/java/com/example/App.java";
    private static final String PLAIN_FILE = "src/main/java/com/example/Plain.java";

    private static FileMetadata fileWithAnnotations(String... annotations) {
        return new FileMetadata(
                "com.example", "Subject", List.of(), Set.of(), Set.of(),
                List.of(new FileMetadata.TypeDecl("Subject", "Subject", List.of(),
                        new FileMetadata.HeaderEdges(List.of(), List.of(), List.of(),
                                List.of(), List.of(), List.of(annotations)))));
    }

    private static Outcome evaluate(Map<String, FileMetadata> files, AffectedTestsConfig config) {
        return SpringEscalation.evaluate(files.keySet(), files::get, config);
    }

    private static AffectedTestsConfig defaults() {
        return AffectedTestsConfig.builder().build();
    }

    @Test
    void defaultsRunTheMost() {
        AffectedTestsConfig config = defaults();
        assertEquals(SpringEscalationEffect.FULL_SUITE, config.onConfigurationClassChanged());
        assertEquals(SpringEscalationEffect.FULL_SUITE, config.onApplicationClassChanged());
        assertEquals(List.of("Configuration", "SpringBootConfiguration", "ConfigurationProperties"),
                config.configurationAnnotations());
        assertEquals(List.of("SpringBootApplication"), config.applicationAnnotations());
        assertEquals(List.of("**/*IT", "**/*ITTest", "**/*IntegrationTest"), config.integrationTestPatterns());
    }

    @Test
    void configurationClassTriggersFullSuiteByDefault() {
        Outcome outcome = evaluate(Map.of(CONFIG_FILE, fileWithAnnotations("Configuration")), defaults());

        assertEquals(SpringEscalationEffect.FULL_SUITE, outcome.effect());
        assertEquals(1, outcome.triggers().size());
        assertEquals(CONFIG_FILE, outcome.triggers().get(0).file());
        assertEquals("Configuration", outcome.triggers().get(0).annotation());
        assertEquals(Kind.CONFIGURATION, outcome.triggers().get(0).kind());
    }

    @Test
    void configurationPropertiesClassTriggersByDefault() {
        Outcome outcome = evaluate(Map.of(CONFIG_FILE, fileWithAnnotations("ConfigurationProperties")), defaults());

        assertEquals(SpringEscalationEffect.FULL_SUITE, outcome.effect());
        assertEquals("ConfigurationProperties", outcome.triggers().get(0).annotation());
    }

    @Test
    void applicationClassTriggersFullSuiteByDefault() {
        Outcome outcome = evaluate(Map.of(APP_FILE, fileWithAnnotations("SpringBootApplication")), defaults());

        assertEquals(SpringEscalationEffect.FULL_SUITE, outcome.effect());
        assertEquals(Kind.APPLICATION, outcome.triggers().get(0).kind());
    }

    @Test
    void unannotatedClassDoesNotTrigger() {
        Outcome outcome = evaluate(Map.of(PLAIN_FILE, fileWithAnnotations("Service", "Deprecated")), defaults());

        assertEquals(SpringEscalationEffect.OFF, outcome.effect());
        assertTrue(outcome.triggers().isEmpty());
    }

    @Test
    void missingMetadataIsSkipped() {
        Outcome outcome = SpringEscalation.evaluate(Set.of(CONFIG_FILE), file -> null, defaults());

        assertEquals(SpringEscalationEffect.OFF, outcome.effect());
    }

    @Test
    void fullyQualifiedAnnotationMatchesBySimpleName() {
        Outcome outcome = evaluate(Map.of(CONFIG_FILE, fileWithAnnotations(
                "org.springframework.context.annotation.Configuration")), defaults());

        assertEquals(SpringEscalationEffect.FULL_SUITE, outcome.effect());
    }

    @Test
    void configuredFullyQualifiedNamesMatchBySimpleName() {
        AffectedTestsConfig config = AffectedTestsConfig.builder()
                .configurationAnnotations(List.of("com.acme.PlatformConfig")).build();

        Outcome outcome = evaluate(Map.of(CONFIG_FILE, fileWithAnnotations("PlatformConfig")), config);

        assertEquals(SpringEscalationEffect.FULL_SUITE, outcome.effect());
    }

    @Test
    void strongestEffectWinsAcrossFiles() {
        Outcome outcome = evaluate(Map.of(
                CONFIG_FILE, fileWithAnnotations("Configuration"),
                APP_FILE, fileWithAnnotations("SpringBootApplication")), defaults());

        assertEquals(SpringEscalationEffect.FULL_SUITE, outcome.effect());
        assertEquals(2, outcome.triggers().size());
    }

    @Test
    void applicationAnnotationWinsWhenClassCarriesBoth() {
        Outcome outcome = evaluate(Map.of(APP_FILE,
                fileWithAnnotations("Configuration", "SpringBootApplication")), defaults());

        assertEquals(1, outcome.triggers().size());
        assertEquals(Kind.APPLICATION, outcome.triggers().get(0).kind());
    }

    @Test
    void offSuppressesTheTriggerEntirely() {
        AffectedTestsConfig config = AffectedTestsConfig.builder()
                .onConfigurationClassChanged(SpringEscalationEffect.OFF).build();

        Outcome outcome = evaluate(Map.of(CONFIG_FILE, fileWithAnnotations("Configuration")), config);

        assertEquals(SpringEscalationEffect.OFF, outcome.effect());
        assertTrue(outcome.triggers().isEmpty());
    }

    @Test
    void settingsAreIndependentPerKind() {
        AffectedTestsConfig config = AffectedTestsConfig.builder()
                .onApplicationClassChanged(SpringEscalationEffect.INTEGRATION_TESTS)
                .onConfigurationClassChanged(SpringEscalationEffect.FULL_SUITE).build();

        assertEquals(SpringEscalationEffect.INTEGRATION_TESTS,
                evaluate(Map.of(APP_FILE, fileWithAnnotations("SpringBootApplication")), config).effect());
        assertEquals(SpringEscalationEffect.FULL_SUITE,
                evaluate(Map.of(CONFIG_FILE, fileWithAnnotations("Configuration")), config).effect());
    }

    @Test
    void nestedTypeDeclarationsAreInspectedToo() {
        FileMetadata metadata = new FileMetadata(
                "com.example", "Outer", List.of(), Set.of(), Set.of(),
                List.of(new FileMetadata.TypeDecl("Outer", List.of()),
                        new FileMetadata.TypeDecl("Inner", "Outer.Inner", List.of(),
                                new FileMetadata.HeaderEdges(List.of(), List.of(), List.of(),
                                        List.of(), List.of(), List.of("Configuration")))));

        Outcome outcome = evaluate(Map.of(CONFIG_FILE, metadata), defaults());

        assertEquals(SpringEscalationEffect.FULL_SUITE, outcome.effect());
    }

    @Test
    void integrationTestsMatchDefaultPatterns() {
        Set<String> matched = SpringEscalation.integrationTests(
                List.of("com.example.CheckoutIT", "com.example.PayITTest",
                        "com.example.OrderIntegrationTest", "com.example.PlainTest", "TopLevelIT"),
                defaults().integrationTestPatterns());

        assertEquals(Set.of("com.example.CheckoutIT", "com.example.PayITTest",
                "com.example.OrderIntegrationTest", "TopLevelIT"), matched);
    }

    @Test
    void integrationTestsMatchCustomPatterns() {
        Set<String> matched = SpringEscalation.integrationTests(
                List.of("com.example.web.CheckoutSpringTest", "com.example.web.CheckoutIT"),
                List.of("com/example/web/*SpringTest"));

        assertEquals(Set.of("com.example.web.CheckoutSpringTest"), matched);
    }

    @Test
    void malformedIntegrationTestPatternNamesTheSettingAndIndex() {
        IllegalStateException e = assertThrows(IllegalStateException.class,
                () -> SpringEscalation.integrationTests(
                        List.of("com.example.CheckoutIT"), List.of("**/*IT", "**/broken[")));

        assertTrue(e.getMessage().contains("integrationTestPatterns[1]"), e.getMessage());
        assertTrue(e.getMessage().contains("**/broken["), e.getMessage());
    }

    @Test
    void malformedIntegrationTestPatternFailsEvenWhenNoTriggerFires() {
        AffectedTestsConfig config = AffectedTestsConfig.builder()
                .integrationTestPatterns(List.of("**/broken[")).build();

        IllegalStateException e = assertThrows(IllegalStateException.class,
                () -> evaluate(Map.of(PLAIN_FILE, fileWithAnnotations("Service")), config));

        assertTrue(e.getMessage().contains("integrationTestPatterns[0]"), e.getMessage());
    }

    @Test
    void bothSettingsOffNeverReadsAnyFile() {
        AffectedTestsConfig config = AffectedTestsConfig.builder()
                .onApplicationClassChanged(SpringEscalationEffect.OFF)
                .onConfigurationClassChanged(SpringEscalationEffect.OFF).build();

        Outcome outcome = SpringEscalation.evaluate(List.of(CONFIG_FILE),
                file -> {
                    throw new AssertionError("metadata must not be read when both settings are off");
                }, config);

        assertSame(Outcome.NONE, outcome);
    }

    @Test
    void effectParsingIsCaseInsensitiveAndRejectsUnknownValues() {
        assertEquals(SpringEscalationEffect.FULL_SUITE, SpringEscalationEffect.parse(" Full_Suite ", "x"));
        assertEquals(SpringEscalationEffect.INTEGRATION_TESTS,
                SpringEscalationEffect.parse("integration_tests", "x"));
        assertEquals(SpringEscalationEffect.OFF, SpringEscalationEffect.parse("OFF", "x"));

        IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                () -> SpringEscalationEffect.parse("everything", "onConfigurationClassChanged"));
        assertTrue(e.getMessage().contains("onConfigurationClassChanged"), e.getMessage());
        assertTrue(e.getMessage().contains("everything"), e.getMessage());
    }
}

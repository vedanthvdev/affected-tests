package io.affectedtests.gradle;

import org.gradle.api.GradleException;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class AffectedTestTaskSpringEscalationEffectTest {

    @Test
    void invalidEffectFailsTheBuildWithTheSettingName() {
        GradleException e = assertThrows(GradleException.class,
                () -> AffectedTestTask.parseSpringEscalationEffect("everything", "onConfigurationClassChanged"));

        assertEquals("Unknown onConfigurationClassChanged value 'everything'. "
                + "Expected one of: full_suite, integration_tests, off.", e.getMessage());
    }
}

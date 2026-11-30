package io.affectedtests.gradle;

import org.gradle.api.GradleException;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AffectedTestTaskExplainFormatOptionTest {

    @Test
    void resolveExplainFormatDefaultsToTextWhenUnset() {
        assertEquals("text", AffectedTestTask.resolveExplainFormat(null));
        assertEquals("text", AffectedTestTask.resolveExplainFormat(""));
        assertEquals("text", AffectedTestTask.resolveExplainFormat("  "));
    }

    @Test
    void resolveExplainFormatNormalisesCaseAndAccepts() {
        assertEquals("text", AffectedTestTask.resolveExplainFormat("TEXT"));
        assertEquals("json", AffectedTestTask.resolveExplainFormat("Json"));
        assertEquals("json", AffectedTestTask.resolveExplainFormat("  json  "));
    }

    @Test
    void resolveExplainFormatRejectsUnknownValuesLoudly() {
        // Silently falling back to text would let a typo's
        // dashboard pipeline silently never receive JSON. Surface
        // the typo as a build failure so the operator sees it
        // immediately.
        GradleException ex = assertThrows(GradleException.class,
                () -> AffectedTestTask.resolveExplainFormat("yaml"));
        assertTrue(ex.getMessage().contains("Unsupported --explain-format"),
                "Error must name the offending option. Got: " + ex.getMessage());
        assertTrue(ex.getMessage().contains("'text'") && ex.getMessage().contains("'json'"),
                "Error must list the supported values so the operator "
                        + "doesn't have to read the source. Got: " + ex.getMessage());
    }
}

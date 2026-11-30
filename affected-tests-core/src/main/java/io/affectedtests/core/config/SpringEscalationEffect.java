package io.affectedtests.core.config;

import java.util.Locale;

/**
 * What the plugin adds to the selection when a Spring configuration or
 * application class changes (issue #133).
 *
 * <p>Declared weakest to strongest; when several triggers fire the
 * strongest effect wins.
 */
public enum SpringEscalationEffect {
    /** No escalation: selection is whatever discovery found. */
    OFF,

    /** Add every integration test to the discovered selection. */
    INTEGRATION_TESTS,

    /** Run the full test suite. */
    FULL_SUITE;

    /**
     * Parses a DSL value case-insensitively.
     *
     * @param raw      the DSL value
     * @param property the DSL property name, echoed in the error message
     * @throws IllegalArgumentException if {@code raw} is not one of
     *         {@code off}, {@code integration_tests}, {@code full_suite}
     */
    public static SpringEscalationEffect parse(String raw, String property) {
        try {
            return valueOf(raw.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("Unknown " + property + " value '" + raw
                    + "'. Expected one of: full_suite, integration_tests, off.", e);
        }
    }
}

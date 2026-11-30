package io.affectedtests.core.discovery;

import io.affectedtests.core.config.AffectedTestsConfig;
import io.affectedtests.core.config.SpringEscalationEffect;

import java.nio.file.FileSystems;
import java.nio.file.Path;
import java.nio.file.PathMatcher;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Function;

/**
 * Issue&nbsp;#133 — decides whether a diff touches a Spring application or
 * configuration class and how far the selection should widen as a result.
 *
 * <p>Spring wires beans at runtime, so integration tests that load the
 * application context never reference the configuration class by name and
 * the source-level discovery strategies miss them. A trigger is any changed
 * production file that declares a type annotated with one of the configured
 * annotations; the adopter-controlled
 * {@link AffectedTestsConfig#onApplicationClassChanged()} and
 * {@link AffectedTestsConfig#onConfigurationClassChanged()} settings decide
 * the {@link SpringEscalationEffect}.
 */
public final class SpringEscalation {

    private SpringEscalation() {
    }

    /** Which family of annotations fired. */
    public enum Kind {
        APPLICATION("onApplicationClassChanged"),
        CONFIGURATION("onConfigurationClassChanged");

        private final String settingName;

        Kind(String settingName) {
            this.settingName = settingName;
        }

        /** The DSL setting that decided this trigger's effect. */
        public String settingName() {
            return settingName;
        }
    }

    /**
     * One changed file that fired an escalation.
     *
     * @param file       changed file path as reported by git
     * @param annotation the annotation as written in source
     * @param kind       the annotation family that matched
     * @param effect     the effect the matching setting resolved to
     */
    public record Trigger(String file, String annotation, Kind kind, SpringEscalationEffect effect) {
    }

    /**
     * The result of {@link #evaluate}.
     *
     * @param effect   the strongest effect among {@code triggers}
     *                 ({@link SpringEscalationEffect#OFF} when none fired)
     * @param triggers every file that fired a non-{@code OFF} escalation
     */
    public record Outcome(SpringEscalationEffect effect, List<Trigger> triggers) {

        public static final Outcome NONE = new Outcome(SpringEscalationEffect.OFF, List.of());

        public Outcome {
            triggers = List.copyOf(triggers);
        }
    }

    /**
     * Checks every changed production file for a trigger annotation.
     *
     * @param changedProductionFiles changed production file paths
     * @param metadataForFile        returns the file's metadata, or
     *                               {@code null} when it cannot be read
     *                               (deleted, unparseable)
     * @param config                 the active configuration
     */
    public static Outcome evaluate(Collection<String> changedProductionFiles,
                                   Function<String, FileMetadata> metadataForFile,
                                   AffectedTestsConfig config) {
        if (config.onApplicationClassChanged() == SpringEscalationEffect.OFF
                && config.onConfigurationClassChanged() == SpringEscalationEffect.OFF) {
            return Outcome.NONE;
        }
        // Compile the globs now so a malformed entry fails the build even when
        // no trigger fires; otherwise it would only surface after a switch to
        // integration_tests.
        matchers(config.integrationTestPatterns());
        Set<String> applicationNames = simpleNames(config.applicationAnnotations());
        Set<String> configurationNames = simpleNames(config.configurationAnnotations());

        List<Trigger> triggers = new ArrayList<>();
        SpringEscalationEffect strongest = SpringEscalationEffect.OFF;
        for (String file : changedProductionFiles) {
            FileMetadata metadata = metadataForFile.apply(file);
            if (metadata == null) {
                continue;
            }
            Trigger trigger = triggerFor(file, metadata, applicationNames, configurationNames, config);
            if (trigger == null || trigger.effect() == SpringEscalationEffect.OFF) {
                continue;
            }
            triggers.add(trigger);
            if (trigger.effect().compareTo(strongest) > 0) {
                strongest = trigger.effect();
            }
        }
        return triggers.isEmpty() ? Outcome.NONE : new Outcome(strongest, triggers);
    }

    private static Trigger triggerFor(String file, FileMetadata metadata,
                                      Set<String> applicationNames, Set<String> configurationNames,
                                      AffectedTestsConfig config) {
        String configurationAnnotation = null;
        for (FileMetadata.TypeDecl decl : metadata.typeDeclarations()) {
            for (String annotation : decl.headerEdges().annotationSimpleNames()) {
                String simple = simpleName(annotation);
                if (applicationNames.contains(simple)) {
                    return new Trigger(file, annotation, Kind.APPLICATION, config.onApplicationClassChanged());
                }
                if (configurationAnnotation == null && configurationNames.contains(simple)) {
                    configurationAnnotation = annotation;
                }
            }
        }
        return configurationAnnotation == null
                ? null
                : new Trigger(file, configurationAnnotation, Kind.CONFIGURATION,
                        config.onConfigurationClassChanged());
    }

    /**
     * Returns the test FQNs that match any of the integration-test globs.
     * An FQN is matched as a path (dots read as {@code /}); a glob that
     * starts with {@code **}{@code /} also matches a top-level class.
     */
    public static Set<String> integrationTests(Collection<String> testFqns, List<String> patterns) {
        List<PathMatcher> matchers = matchers(patterns);
        Set<String> matched = new LinkedHashSet<>();
        for (String fqn : testFqns) {
            Path asPath = Path.of(fqn.replace('.', '/'));
            for (PathMatcher matcher : matchers) {
                if (matcher.matches(asPath)) {
                    matched.add(fqn);
                    break;
                }
            }
        }
        return matched;
    }

    private static List<PathMatcher> matchers(List<String> patterns) {
        List<PathMatcher> matchers = new ArrayList<>();
        for (int i = 0; i < patterns.size(); i++) {
            String pattern = patterns.get(i);
            matchers.add(compile(pattern, i));
            if (pattern.startsWith("**/")) {
                matchers.add(compile(pattern.substring(3), i));
            }
        }
        return matchers;
    }

    private static PathMatcher compile(String pattern, int index) {
        try {
            return FileSystems.getDefault().getPathMatcher("glob:" + pattern);
        } catch (IllegalArgumentException e) {
            throw new IllegalStateException("Affected Tests: invalid glob at integrationTestPatterns["
                    + index + "]: '" + pattern + "' — " + e.getMessage(), e);
        }
    }

    private static Set<String> simpleNames(List<String> annotations) {
        Set<String> names = new LinkedHashSet<>();
        for (String annotation : annotations) {
            names.add(simpleName(annotation));
        }
        return names;
    }

    private static String simpleName(String annotation) {
        return annotation.substring(annotation.lastIndexOf('.') + 1);
    }
}

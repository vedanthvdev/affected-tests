package io.affectedtests.playground;

import io.affectedtests.core.config.Action;
import io.affectedtests.core.config.AffectedTestsConfig;
import io.affectedtests.core.config.Mode;
import io.affectedtests.core.config.SpringEscalationEffect;

import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;

final class Settings {

    private static final String LIST_SEPARATOR = "\u001f";

    private Settings() {
    }

    static AffectedTestsConfig.Builder apply(AffectedTestsConfig.Builder builder, String blob) {
        if (blob == null || blob.isBlank()) {
            return builder;
        }
        for (String line : blob.split("\n")) {
            if (line.isBlank()) {
                continue;
            }
            int eq = line.indexOf('=');
            if (eq < 0) {
                throw new IllegalArgumentException("Malformed setting line '" + line + "'");
            }
            set(builder, line.substring(0, eq).trim(), line.substring(eq + 1));
        }
        return builder;
    }

    private static void set(AffectedTestsConfig.Builder b, String key, String value) {
        switch (key) {
            case "mode" -> b.mode(mode(value));
            case "strategies" -> b.strategies(new LinkedHashSet<>(list(value)));
            case "transitiveDepth" -> b.transitiveDepth(integer(key, value));
            case "testSuffixes" -> b.testSuffixes(list(value));
            case "sourceDirs" -> b.sourceDirs(list(value));
            case "testDirs" -> b.testDirs(list(value));
            case "testTaskNames" -> b.testTaskNames(list(value));
            case "ignorePaths" -> nonEmpty(list(value), b::ignorePaths);
            case "outOfScopeTestDirs" -> nonEmpty(list(value), b::outOfScopeTestDirs);
            case "outOfScopeSourceDirs" -> nonEmpty(list(value), b::outOfScopeSourceDirs);
            case "includeImplementationTests" -> b.includeImplementationTests(bool(key, value));
            case "implementationNaming" -> b.implementationNaming(list(value));
            case "parallelDiscovery" -> b.parallelDiscovery(bool(key, value));
            case "headerEdgesEnabled" -> b.headerEdgesEnabled(bool(key, value));
            case "headerEdgesDepth" -> b.headerEdgesDepth(integer(key, value));
            case "headerEdgesMaxSiblings" -> b.headerEdgesMaxSiblings(integer(key, value));
            case "headerEdgesExclude" -> {
                List<String> items = list(value);
                if (!items.isEmpty()) {
                    b.headerEdgesExclude(new LinkedHashSet<>(items));
                }
            }
            case "headerEdgesIgnore" -> nonEmpty(list(value), b::headerEdgesIgnore);
            case "onApplicationClassChanged" ->
                    b.onApplicationClassChanged(SpringEscalationEffect.parse(value, key));
            case "onConfigurationClassChanged" ->
                    b.onConfigurationClassChanged(SpringEscalationEffect.parse(value, key));
            case "applicationAnnotations" -> nonEmpty(list(value), b::applicationAnnotations);
            case "configurationAnnotations" -> nonEmpty(list(value), b::configurationAnnotations);
            case "integrationTestPatterns" -> nonEmpty(list(value), b::integrationTestPatterns);
            case "onEmptyDiff" -> b.onEmptyDiff(action(key, value));
            case "onAllFilesIgnored" -> b.onAllFilesIgnored(action(key, value));
            case "onAllFilesOutOfScope" -> b.onAllFilesOutOfScope(action(key, value));
            case "onUnmappedFile" -> b.onUnmappedFile(action(key, value));
            case "onDiscoveryEmpty" -> b.onDiscoveryEmpty(action(key, value));
            case "onDiscoveryIncomplete" -> b.onDiscoveryIncomplete(action(key, value));
            default -> throw new IllegalArgumentException("Unknown setting '" + key + "'");
        }
    }

    private static void nonEmpty(List<String> items, java.util.function.Consumer<List<String>> sink) {
        if (!items.isEmpty()) {
            sink.accept(items);
        }
    }

    private static List<String> list(String value) {
        if (value.isEmpty()) {
            return List.of();
        }
        return Arrays.asList(value.split(LIST_SEPARATOR, -1));
    }

    private static int integer(String key, String value) {
        try {
            return Integer.parseInt(value.trim());
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("Setting " + key + " expects a whole number, got '" + value + "'");
        }
    }

    private static boolean bool(String key, String value) {
        String v = value.trim().toLowerCase(Locale.ROOT);
        if (v.equals("true") || v.equals("false")) {
            return Boolean.parseBoolean(v);
        }
        throw new IllegalArgumentException("Setting " + key + " expects true or false, got '" + value + "'");
    }

    private static Mode mode(String value) {
        try {
            return Mode.valueOf(value.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("Unknown mode '" + value + "'. Expected one of: auto, local, ci, strict.");
        }
    }

    private static Action action(String key, String value) {
        try {
            return Action.valueOf(value.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("Unknown " + key + " value '" + value
                    + "'. Expected one of: selected, full_suite, skipped.");
        }
    }
}

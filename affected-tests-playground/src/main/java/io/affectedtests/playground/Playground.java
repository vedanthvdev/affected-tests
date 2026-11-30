package io.affectedtests.playground;

import io.affectedtests.core.AffectedTestsEngine;
import io.affectedtests.core.AffectedTestsEngine.AffectedTestsResult;
import io.affectedtests.core.config.Action;
import io.affectedtests.core.config.AffectedTestsConfig;
import io.affectedtests.core.discovery.SpringEscalation;
import io.affectedtests.core.explain.ExplainRenderer;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

public final class Playground {

    private static final String ENTRY = "\u0001";
    private static final char SPLIT = '\u0002';
    private static final List<String> STRATEGY_ORDER =
            List.of("naming", "usage", "impl", "transitive", "headerEdges");

    static {
        System.setProperty("affected-tests.indexCache.enabled", "false");
    }

    private Playground() {
    }

    public static String init(String root, String filesBlob) {
        Path dir = Path.of(root);
        int count = 0;
        try {
            for (String entry : filesBlob.split(ENTRY)) {
                int split = entry.indexOf(SPLIT);
                if (split < 0) {
                    continue;
                }
                Path file = dir.resolve(entry.substring(0, split));
                Files.createDirectories(file.getParent());
                Files.writeString(file, entry.substring(split + 1));
                count++;
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return Integer.toString(count);
    }

    public static String analyse(String root, String settings, String changedCsv) {
        long started = System.nanoTime();
        try {
            AffectedTestsConfig config = Settings.apply(AffectedTestsConfig.builder(), settings)
                    .kotlinEnabled(false)
                    .build();
            Set<String> changed = new LinkedHashSet<>();
            for (String file : changedCsv.split(",")) {
                if (!file.isBlank()) {
                    changed.add(file.trim());
                }
            }
            Path dir = Path.of(root);
            AffectedTestsResult result = new AffectedTestsEngine(config, dir).run(changed);
            Map<String, List<String>> groups = moduleGroups(dir, config, result);
            String text = String.join("\n", ExplainRenderer.renderExplainTrace(config, result, groups));
            String json = ExplainRenderer.renderExplainJson(config, result, groups);
            long elapsedMs = (System.nanoTime() - started) / 1_000_000;
            return success(result, text, json, elapsedMs);
        } catch (RuntimeException e) {
            return new Json().bool("ok", false).string("error", String.valueOf(e.getMessage())).build();
        }
    }

    public static String defaults() {
        AffectedTestsConfig c = AffectedTestsConfig.builder().build();
        List<String> strategies = new ArrayList<>(STRATEGY_ORDER);
        strategies.retainAll(c.strategies());
        return new Json()
                .string("mode", c.mode().name().toLowerCase(Locale.ROOT))
                .strings("strategies", strategies)
                .number("transitiveDepth", c.transitiveDepth())
                .string("onApplicationClassChanged", c.onApplicationClassChanged().name().toLowerCase(Locale.ROOT))
                .string("onConfigurationClassChanged", c.onConfigurationClassChanged().name().toLowerCase(Locale.ROOT))
                .strings("applicationAnnotations", c.applicationAnnotations())
                .strings("configurationAnnotations", c.configurationAnnotations())
                .strings("integrationTestPatterns", c.integrationTestPatterns())
                .strings("testSuffixes", c.testSuffixes())
                .strings("sourceDirs", c.sourceDirs())
                .strings("testDirs", c.testDirs())
                .strings("testTaskNames", c.testTaskNames())
                .strings("ignorePaths", c.ignorePaths())
                .strings("outOfScopeTestDirs", c.outOfScopeTestDirs())
                .strings("outOfScopeSourceDirs", c.outOfScopeSourceDirs())
                .bool("includeImplementationTests", c.includeImplementationTests())
                .strings("implementationNaming", c.implementationNaming())
                .bool("parallelDiscovery", c.parallelDiscovery())
                .bool("headerEdgesEnabled", c.headerEdgesEnabled())
                .number("headerEdgesDepth", c.headerEdgesDepth())
                .number("headerEdgesMaxSiblings", c.headerEdgesMaxSiblings())
                .strings("headerEdgesExclude", new TreeSet<>(c.headerEdgesExclude()))
                .strings("headerEdgesIgnore", c.headerEdgesIgnore())
                .build();
    }

    private static String success(AffectedTestsResult result, String text, String json, long elapsedMs) {
        List<String> tests = new ArrayList<>(new TreeSet<>(result.testClassFqns()));
        SpringEscalation.Outcome spring = result.springEscalation();
        List<String> triggers = new ArrayList<>();
        for (SpringEscalation.Trigger t : spring.triggers()) {
            triggers.add(new Json()
                    .string("file", t.file())
                    .string("annotation", t.annotation())
                    .string("kind", t.kind().name())
                    .string("effect", t.effect().name())
                    .build());
        }
        return new Json()
                .bool("ok", true)
                .string("situation", result.situation().name())
                .string("action", result.action().name())
                .bool("runAll", result.runAll())
                .strings("tests", tests)
                .string("springEffect", spring.effect().name())
                .raw("springTriggers", "[" + String.join(",", triggers) + "]")
                .string("explainText", text)
                .string("explainJson", json)
                .number("elapsedMs", elapsedMs)
                .build();
    }

    private static Map<String, List<String>> moduleGroups(Path dir, AffectedTestsConfig config,
                                                          AffectedTestsResult result) {
        if (result.action() != Action.SELECTED || result.testClassFqns().isEmpty()) {
            return Map.of();
        }
        String base = dir.toAbsolutePath().toString().replace('\\', '/');
        String taskName = config.testTaskNames().get(0);
        Map<String, List<String>> sorted = new TreeMap<>();
        for (String fqn : new TreeSet<>(result.testClassFqns())) {
            Path path = result.testFqnToPath().get(fqn);
            String key = ExplainRenderer.testTaskPath(modulePath(base, path), taskName);
            sorted.computeIfAbsent(key, k -> new ArrayList<>()).add(fqn);
        }
        return new LinkedHashMap<>(sorted);
    }

    private static String modulePath(String base, Path file) {
        String norm = file.toAbsolutePath().toString().replace('\\', '/');
        if (norm.startsWith(base + "/")) {
            norm = norm.substring(base.length() + 1);
        }
        int src = norm.indexOf("/src/");
        if (src <= 0) {
            return "";
        }
        return ":" + norm.substring(0, src).replace('/', ':');
    }
}

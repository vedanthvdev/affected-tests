package io.affectedtests.core.explain;

import io.affectedtests.core.AffectedTestsEngine.AffectedTestsResult;
import io.affectedtests.core.AffectedTestsEngine.Buckets;
import io.affectedtests.core.AffectedTestsEngine.EscalationReason;
import io.affectedtests.core.config.Action;
import io.affectedtests.core.config.ActionSource;
import io.affectedtests.core.config.AffectedTestsConfig;
import io.affectedtests.core.config.Mode;
import io.affectedtests.core.config.Situation;
import io.affectedtests.core.config.SpringEscalationEffect;
import io.affectedtests.core.discovery.DiscoveryProfile;
import io.affectedtests.core.util.LogSanitizer;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Renders the {@code --explain} decision trace as text or JSON. Lives in core
 * so that the Gradle task and any other embedder, such as an in-browser
 * playground, print byte-identical output for the same result.
 */
public final class ExplainRenderer {

    private ExplainRenderer() {
    }

    /** Cap on files listed per bucket in the {@code --explain} trace. */
    static final int EXPLAIN_SAMPLE_LIMIT = 10;

    /**
     * Cap on FQNs listed at lifecycle level per module in the
     * "Running N affected test classes" dispatch output. Chosen at 5
     * to keep the preview tight enough that a reviewer can read it
     * without scrolling yet large enough to sanity-check selection on
     * most MRs, which dispatch single digits of classes per module.
     * Larger dispatches still log every FQN at info level — this cap
     * exists only to keep the default lifecycle log bounded and well
     * under the 4 MiB GitHub Actions step cap that forced the
     * per-FQN demotion in pre-v1.9.18 versions.
     */
    public static final int LIFECYCLE_FQN_PREVIEW_LIMIT = 5;

    /**
     * Schema version for {@link #renderExplainJson}. Bumped to 2 in
     * issue #42 to add the additive {@code discovery} block (parallel
     * flag, concurrency level, total wall time, per-strategy timings
     * and contribution counts). Bumped to 3 in issue #132 to add the
     * additive {@code headerEdges} block (augmented-set total,
     * suppressed-list, and per-edge entries with source / target /
     * category / status). Bumped to 4 in issue #133 to add the
     * additive {@code springEscalation} block (strongest effect and
     * per-trigger file / annotation / setting / effect). All v1 / v2 /
     * v3 fields remain present so existing consumers keep working
     * without changes.
     */
    static final int EXPLAIN_JSON_SCHEMA_VERSION = 4;

    /**
     * Converts a Gradle project path (as returned by
     * {@link #groupFqnsByModule}) into the test task path used for
     * both dispatch argv and the {@code --explain} Modules-block
     * preview. Package-private so the unit tests can pin the root /
     * subproject shapes directly, and shared between the two sites
     * so the two lines of output an operator diffs
     * (explain preview vs dispatch log) cannot drift out of sync.
     *
     * <p>Empty key (= root project) resolves to {@code :test} with a
     * leading colon. The nested Gradle invocation accepts both
     * {@code test} and {@code :test} for the root case, so this
     * normalisation is cosmetic on the dispatch side but keeps the
     * preview unambiguous.
     */
    public static String testTaskPath(String modulePath) {
        return testTaskPath(modulePath, "test");
    }

    /**
     * Per-task variant introduced in #48 so adopters with extra
     * source sets ({@code integrationTest}, {@code e2eTest}, etc.)
     * can route discovered FQNs to the right Gradle task. Same
     * leading-colon contract as the 1-arg form: the result always
     * starts with {@code ':'} so {@code appendModulesBlock}'s
     * canonical-key assertion stays valid.
     *
     * @param modulePath {@code ""} for the root project, otherwise a
     *                   {@code :sub:project} path
     * @param taskName   the Gradle test task name (e.g. {@code "test"},
     *                   {@code "integrationTest"})
     */
    public static String testTaskPath(String modulePath, String taskName) {
        return modulePath.isEmpty() ? ":" + taskName : modulePath + ":" + taskName;
    }

    /**
     * Renders an {@link EscalationReason} as a short human-readable phrase
     * suitable for a lifecycle log line. Package-private so the log-shape
     * test can pin the exact wording; kept in one place so the summary and
     * any downstream "Running ALL tests" lines cannot drift into
     * contradictory phrasing.
     *
     * <p>{@link EscalationReason#NONE} is rejected: this helper is called
     * only on {@code runAll} results, and a {@code runAll=true + NONE}
     * combination is an engine bug rather than a log-formatting concern.
     * Throwing here ensures such a drift is loud (build fails) instead of
     * silently surfacing a placeholder phrase to CI.
     */
    public static String describeEscalation(EscalationReason reason) {
        Objects.requireNonNull(reason, "reason");
        return switch (reason) {
            case RUN_ALL_ON_NON_JAVA_CHANGE ->
                    "onUnmappedFile=FULL_SUITE — non-Java or unmapped file in diff";
            case RUN_ALL_ON_EMPTY_CHANGESET ->
                    "onEmptyDiff=FULL_SUITE — no changed files detected";
            case RUN_ALL_IF_NO_MATCHES ->
                    "onDiscoveryEmpty=FULL_SUITE — no affected tests discovered";
            case RUN_ALL_ON_ALL_FILES_IGNORED ->
                    "onAllFilesIgnored=FULL_SUITE — every changed file matched ignorePaths";
            case RUN_ALL_ON_ALL_FILES_OUT_OF_SCOPE ->
                    "onAllFilesOutOfScope=FULL_SUITE — every changed file sat under out-of-scope dirs";
            case RUN_ALL_ON_DISCOVERY_INCOMPLETE ->
                    "onDiscoveryIncomplete=FULL_SUITE — discovery observed unparseable Java files, selection may be incomplete";
            case RUN_ALL_ON_SPRING_CONFIG_CHANGE ->
                    "Spring application / configuration class changed — see the Spring escalation block";
            case NONE -> throw new IllegalStateException(
                    "describeEscalation must not be called for EscalationReason.NONE; "
                            + "the engine should only produce NONE on non-runAll results");
        };
    }

    /**
     * Renders the human-readable decision trace produced by
     * {@code affectedTest --explain}. Returned as a list of lines so the
     * caller can hand each line to {@link org.gradle.api.logging.Logger#lifecycle(String)}
     * (no format placeholders — the content is pre-rendered) and so tests
     * can pin the exact shape without the live logger.
     *
     * <p>Every section names the source of the decision so an operator
     * can see at a glance whether the action came from an explicit
     * {@code onXxx} setting or the mode default table (the v2 two-tier
     * resolver has no other sources).
     *
     * <p>Public so the Gradle task, {@code ExplainRendererTest}
     * and other embedders render the same trace without spinning up Gradle.
     *
     * @param moduleGroups ordered map of {@code :module:test} task
     *                     path → list of FQNs dispatched to that
     *                     module. Pass {@link Map#of()} when no
     *                     per-module breakdown applies (every
     *                     situation other than
     *                     {@link Situation#DISCOVERY_SUCCESS +
     *                     SELECTED}). The renderer skips the
     *                     "Modules:" block when the map is empty, so
     *                     the trace stays compact on non-selective
     *                     runs.
     */
    public static List<String> renderExplainTrace(AffectedTestsConfig config, AffectedTestsResult result) {
        // 2-arg overload: preserves the signature every unit test
        // was written against before v2.2 added the per-module
        // breakdown. The module block is a DISCOVERY_SUCCESS-only
        // diagnostic that every non-dispatch unit test can safely
        // skip by threading an empty map through to the 3-arg
        // renderer.
        return renderExplainTrace(config, result, Map.of());
    }

    public static List<String> renderExplainTrace(AffectedTestsConfig config,
                                           AffectedTestsResult result,
                                           Map<String, List<String>> moduleGroups) {
        List<String> lines = new ArrayList<>();
        lines.add("=== Affected Tests — decision trace (--explain) ===");
        lines.add("Base ref:        " + config.baseRef());
        // config.mode() is guaranteed non-null in v2 (defaults to AUTO when
        // the user doesn't set it), so we don't branch on null here — doing
        // so would only re-introduce the pre-v2 "unset" rendering we
        // deliberately dropped. effectiveMode() is also always non-null
        // (zero-config callers get the AUTO-detected value, identical to
        // what an explicit `mode = "auto"` would have resolved to).
        lines.add("Mode:            " + config.mode().name()
                + " (effective: " + config.effectiveMode().name() + ")");
        lines.add("Changed files:   " + result.changedFiles().size());

        Buckets buckets = result.buckets();
        lines.add("Buckets:");
        lines.add("  ignored         " + buckets.ignoredFiles().size());
        lines.add("  out-of-scope    " + buckets.outOfScopeFiles().size());
        // Pre-PR-1 of issue #76 these read "production .java" /
        // "test .java" because only Java was mapped. PR #1 widens
        // the scope to .java + .kt; the labels drop the extension
        // qualifier rather than enumerate both, so PR #3 (full
        // Kotlin AST) and any future Groovy / Scala extension
        // doesn't have to re-touch this format.
        lines.add("  production      " + buckets.productionFiles().size());
        lines.add("  test            " + buckets.testFiles().size());
        lines.add("  unmapped        " + buckets.unmappedFiles().size());

        appendSample(lines, "ignored",      buckets.ignoredFiles());
        appendSample(lines, "out-of-scope", buckets.outOfScopeFiles());
        appendSample(lines, "production",   buckets.productionFiles());
        appendSample(lines, "test",         buckets.testFiles());
        appendSample(lines, "unmapped",     buckets.unmappedFiles());

        ActionSource source = config.actionSourceFor(result.situation());
        lines.add("Situation:       " + result.situation().name());
        lines.add("Action:          " + result.action().name()
                + " (source: " + describeSource(source) + ")");

        String outcome;
        if (result.runAll()) {
            outcome = "FULL_SUITE — " + describeEscalation(result.escalationReason());
        } else if (result.skipped()) {
            outcome = "SKIPPED — no tests will run";
        } else if (result.action() == Action.SELECTED) {
            outcome = "SELECTED — " + result.testClassFqns().size()
                    + " test class(es) will run";
        } else {
            outcome = result.action().name();
        }
        lines.add("Outcome:         " + outcome);

        // Issue #42: the discovery profile is the data adopters need
        // to answer "did parallel actually help on my workload?" and
        // "which strategy is the wall-time hog?". We render a
        // breakdown only when discovery actually ran (test-only fast
        // paths, EMPTY_DIFF, etc., produce DiscoveryProfile.empty()
        // which we deliberately skip — no point printing "0ms total"
        // for a situation that didn't dispatch any work).
        appendDiscoveryProfile(lines, result);

        // Diagnostic hint: pick the hint that actually matches the
        // situation the operator is staring at. Earlier versions
        // unconditionally printed the out-of-scope hint on every
        // mapper-touching situation, which meant a DISCOVERY_EMPTY run
        // (no test mapped to the changed prod class) or
        // DISCOVERY_INCOMPLETE run (parse failure dropped a file from
        // the mapper) would show OOS advice that had nothing to do
        // with the actual problem. v2.2 splits the hint into three
        // targeted branches — see {@link #appendSituationHint} for the
        // full routing.
        appendSituationHint(lines, config, result);

        // Phase 2 PR #1 of issue #76 introduced the path-derived
        // Kotlin mapping hint; PR #4 extends it to the four pinned
        // AST-driven --explain strings (AST-mapped FQN, parse
        // failure with embeddable version, path-vs-package mismatch,
        // embeddable load failure). The dispatcher routes between
        // them based on the per-engine {@link KotlinDiagnostics}
        // and the buckets — see method Javadoc for the full table.
        appendKotlinMappingHints(lines, config, result);

        // Issue #132 — headerEdges augmentation block. Skipped
        // entirely when augmentation didn't fire (e.g. the strategy
        // was disabled, EMPTY_DIFF, or no header-edge target was
        // resolvable). The renderer relies on the engine threading
        // a populated {@link HeaderEdgesStrategy.AugmentationResult}
        // even on no-op paths, so the conditional here is the only
        // "should we print this block?" gate the renderer needs.
        appendHeaderEdgesBlock(lines, result);

        appendSpringEscalationBlock(lines, result);

        // Per-module dispatch preview — populated only for
        // SELECTED runs so the "what tasks will Gradle actually
        // kick off?" question can be answered directly from the
        // explain trace instead of a dry-run dispatch. On every
        // other outcome the map is empty and we skip the block
        // entirely to keep the trace compact. Shares the same
        // {@link #groupFqnsByModule} as the real dispatch path so a
        // SELECTED --explain line can never contradict what the
        // next non-explain run will actually execute.
        appendModulesBlock(lines, moduleGroups);

        // The full action matrix is cheap to print (five rows) and
        // invaluable for debugging "why did my explicit setting not
        // win?" — so we always include it, not only on ambiguous
        // branches. Rows are rendered in a stable order matching the
        // Situation javadoc's evaluation order so greps/diffs stay
        // stable across runs.
        lines.add("Action matrix (situation → action [source]):");
        for (Situation s : situationOrder()) {
            ActionSource rowSource = config.actionSourceFor(s);
            lines.add(String.format(Locale.ROOT, "  %-24s %s [%s]",
                    s.name(), config.actionFor(s).name(), describeSource(rowSource)));
        }
        lines.add("=== end --explain ===");
        return lines;
    }

    /**
     * Routes to the situation-specific hint block for the
     * {@code --explain} trace. Kept package-private so
     * {@code ExplainRendererTest} can pin the exact
     * conditions without spinning up Gradle.
     *
     * <p>Only the three mapper-touching situations produce hints in
     * the v2.2+ trace: {@link Situation#DISCOVERY_SUCCESS} carries the
     * original "out-of-scope configured but nothing matched"
     * misconfiguration tell; {@link Situation#DISCOVERY_EMPTY} calls
     * out the "mapped 0 tests" case with naming-suffix advice; and
     * {@link Situation#DISCOVERY_INCOMPLETE} flags the parse-failure
     * path so an operator doesn't silently accept a partial selection.
     * The other four situations ({@link Situation#EMPTY_DIFF},
     * {@link Situation#ALL_FILES_IGNORED},
     * {@link Situation#ALL_FILES_OUT_OF_SCOPE}) reach their outcome
     * for reasons none of these hints can usefully add to — so we
     * stay silent and let the {@code Outcome:} line speak for itself.
     *
     * <p>{@link Situation#UNMAPPED_FILE} <em>does</em> get a hint as
     * of #47: we recognise common polyglot extensions (Kotlin, Groovy,
     * Scala) in the unmapped bucket and surface the Java-only mapping
     * limitation explicitly, so adopters who land their first Kotlin
     * file don't have to read the source to find out why every MR is
     * suddenly running the full suite.
     */
    static void appendSituationHint(List<String> lines,
                                    AffectedTestsConfig config,
                                    AffectedTestsResult result) {
        // Note on the removed `changedFiles().isEmpty()` guard that
        // lived here pre-v2.2.1: the three situations the switch routes
        // (DISCOVERY_SUCCESS / DISCOVERY_EMPTY / DISCOVERY_INCOMPLETE)
        // all definitionally require at least one changed file to
        // reach them — EMPTY_DIFF is the "no files" situation and it
        // falls through the default branch. The guard was unreachable
        // in production and gave a misleading impression that
        // changed-file-count was part of the hint gate, so deleting
        // it keeps the dispatch contract legible.
        switch (result.situation()) {
            case DISCOVERY_SUCCESS -> {
                appendOutOfScopeMisconfigHint(lines, config, result);
                // Independent diagnostic from the OOS-misconfig hint —
                // both can fire on the same DISCOVERY_SUCCESS run when
                // naming over-selects across packages and the
                // out-of-scope dirs are silently misconfigured. They
                // describe orthogonal misconfigurations, so the
                // operator gets both signals; the renderer ordering
                // (OOS first, naming second) follows decreasing
                // signal-to-noise — OOS misconfig is more likely to
                // explain "why is the suite running at all" while the
                // naming hint refines "which tests in particular look
                // questionable".
                appendNamingCrossPackageHint(lines, result);
            }
            case DISCOVERY_EMPTY       -> appendDiscoveryEmptyHint(lines, config, result);
            case DISCOVERY_INCOMPLETE  -> appendDiscoveryIncompleteHint(lines, result);
            case UNMAPPED_FILE         -> appendUnmappedFileHint(lines, result);
            default                    -> {
                // No hint for EMPTY_DIFF / ALL_FILES_IGNORED /
                // ALL_FILES_OUT_OF_SCOPE — see method-level javadoc
                // for the per-situation rationale.
            }
        }
    }

    /**
     * Fires on {@link Situation#DISCOVERY_SUCCESS} when
     * {@code outOfScopeTestDirs} / {@code outOfScopeSourceDirs} were
     * configured but no file in the diff matched any of them. The
     * heuristic catches the silent-misconfig case that lands
     * OOS-shaped MRs (docs-only, tooling-only) into
     * DISCOVERY_SUCCESS-instead-of-SKIPPED: wrong path, wrong glob
     * shape, trailing-slash typo. Suppressed on runs where the OOS
     * bucket actually non-empty — the configuration clearly works on
     * this diff, so firing would only train reviewers to ignore the
     * hint.
     */
    private static void appendOutOfScopeMisconfigHint(List<String> lines,
                                                      AffectedTestsConfig config,
                                                      AffectedTestsResult result) {
        if (!result.buckets().outOfScopeFiles().isEmpty()) {
            return;
        }
        int testEntries = config.outOfScopeTestDirs().size();
        int sourceEntries = config.outOfScopeSourceDirs().size();
        int totalEntries = testEntries + sourceEntries;
        if (totalEntries == 0) {
            return;
        }

        List<String> configuredKnobs = new ArrayList<>(2);
        if (testEntries > 0) {
            configuredKnobs.add("outOfScopeTestDirs");
        }
        if (sourceEntries > 0) {
            configuredKnobs.add("outOfScopeSourceDirs");
        }
        String knobs = String.join(" / ", configuredKnobs);
        String verb = configuredKnobs.size() == 1 ? "is" : "are";
        String entryWord = totalEntries == 1 ? "entry" : "entries";

        lines.add("Hint:            " + knobs + " " + verb + " configured ("
                + totalEntries + " " + entryWord + ") but no file in the diff matched.");
        lines.add("                 Values are directory prefixes "
                + "(e.g. 'api-test/src/test/java') or globs (e.g. 'api-test/**').");
    }

    /**
     * Fires on {@link Situation#DISCOVERY_SUCCESS} when
     * {@link NamingConventionStrategy} added at least one test whose
     * package differs from the changed production class's package. The
     * naming strategy is intentionally package-agnostic (issue #40
     * rationale: parallel test trees and Cucumber-shape harnesses
     * legitimately keep tests outside the SUT's package, so flipping
     * to a strict same-package match would silently under-select), so
     * over-selection is the policy's known failure mode; this hint
     * surfaces it without flipping the policy. Quiet when there are
     * no cross-package matches — the silent-success path stays silent.
     *
     * <p>Caps the listed pairs at {@link #EXPLAIN_SAMPLE_LIMIT} to
     * keep the trace readable on monorepos where dozens of FQNs may
     * over-select; an "(+N more)" suffix preserves the total so an
     * operator can decide whether to dig deeper.
     */
    private static void appendNamingCrossPackageHint(List<String> lines, AffectedTestsResult result) {
        Map<String, Set<String>> matches = result.namingCrossPackageMatches();
        if (matches.isEmpty()) {
            return;
        }
        int total = matches.values().stream().mapToInt(Set::size).sum();
        String pairWord = total == 1 ? "test" : "tests";
        lines.add("Hint:            naming strategy selected " + total
                + " " + pairWord + " whose package differs from the "
                + "changed production class's package — possible "
                + "cross-package simple-name collision.");
        int rendered = 0;
        for (var entry : matches.entrySet()) {
            for (String testFqn : entry.getValue()) {
                if (rendered >= EXPLAIN_SAMPLE_LIMIT) {
                    break;
                }
                lines.add("                  * " + entry.getKey() + " → " + testFqn);
                rendered++;
            }
            if (rendered >= EXPLAIN_SAMPLE_LIMIT) {
                break;
            }
        }
        if (total > rendered) {
            lines.add("                  … (+" + (total - rendered)
                    + " more — set --info to log every naming match)");
        }
        lines.add("                 If this is a false positive (different "
                + "production class, same simple name), the test is still "
                + "selected — over-select is the documented trade-off for "
                + "naming. Move the test into the same package as the SUT, "
                + "or rename one of the colliding production classes, to "
                + "make the match precise.");
    }

    /**
     * Fires on {@link Situation#DISCOVERY_EMPTY} — the engine mapped
     * production .java changes but no test class matched any strategy.
     * v2.1 printed the OOS hint here which was actively misleading
     * because the OOS bucket by definition never influenced the
     * outcome; v2.2 swaps in the three things that actually produce
     * an empty discovery set: test-file naming mismatches the
     * configured suffix list, the test lives outside the configured
     * {@code testDirs}, or the prod class genuinely has no test
     * coverage yet. We enumerate the first two with the operator's
     * actual config values so the hint is self-checking.
     */
    private static void appendDiscoveryEmptyHint(List<String> lines,
                                                 AffectedTestsConfig config,
                                                 AffectedTestsResult result) {
        int prodFileCount = result.buckets().productionFiles().size();
        String fileWord = prodFileCount == 1 ? "file" : "files";
        lines.add("Hint:            discovery mapped 0 test classes to the "
                + prodFileCount + " changed production " + fileWord + ".");
        lines.add("                 Common causes:");
        lines.add("                  * test name does not match testSuffixes "
                + formatInlineList(config.testSuffixes())
                + " (e.g. Foo.java → FooTest.java / FooIT.java)");
        lines.add("                  * test lives outside testDirs "
                + formatInlineList(config.testDirs()));
        lines.add("                  * the production class has no test coverage yet");
    }

    /**
     * Fires on {@link Situation#DISCOVERY_INCOMPLETE} — one or more
     * Java files in the diff failed to parse, so the mapper ran with
     * missing inputs. Two shapes reach this hint:
     *
     * <ul>
     *   <li>{@link Action#SELECTED} — LOCAL-mode default. The discovered
     *       selection is definitionally partial, and the hint names
     *       that risk explicitly plus the escalation knob an operator
     *       can flip to move off the partial-selection default. Pairs
     *       with the lifecycle WARN in
     *       {@link #warnIfLocalDiscoveryIncompleteSelected}.</li>
     *   <li>{@link Action#FULL_SUITE} — CI/STRICT default, or an
     *       explicit {@code onDiscoveryIncomplete='full_suite'}
     *       override. The whole suite runs, so "partial selection"
     *       wording is actively wrong and "let onDiscoveryIncomplete
     *       escalate" is circular — escalation already happened. We
     *       render a trimmed hint that just names the parse failure
     *       and the precise-selection follow-up.</li>
     * </ul>
     *
     * <p>We don't count "parse failures" directly because the engine
     * doesn't surface that number today; an operator who wants the
     * exact file list reads the INFO-level engine log. The hint stays
     * action-shape-agnostic on the file count so it can't drift into
     * "0 files failed to parse" wording on edge cases.
     */
    private static void appendDiscoveryIncompleteHint(List<String> lines,
                                                      AffectedTestsResult result) {
        // Every branch opens with the same root-cause line — the parse
        // failure is the operator-actionable fact regardless of what
        // the mode chose to do about it. Only the follow-on guidance
        // differs per resolved Action.
        lines.add("Hint:            one or more Java files in the diff failed to parse, "
                + "so discovery ran with missing inputs.");
        switch (result.action()) {
            case SELECTED -> lines.add("                 The resolved selection is "
                    + "necessarily partial — fix the parse error to recover a precise "
                    + "selection, or set onDiscoveryIncomplete = 'full_suite' to "
                    + "escalate (CI and STRICT modes already do).");
            case FULL_SUITE -> lines.add("                 Fix the parse error to "
                    + "recover a precise selection on future runs (until then the "
                    + "resolved action above is the safe fallback).");
            // Reachable only via an explicit `onDiscoveryIncomplete =
            // 'skipped'` DSL override — unusual but legal. SKIPPED is
            // the OPPOSITE of safe here (we neither narrowed nor
            // escalated; we just didn't run tests), so the hint must
            // not call it "the safe fallback" the way FULL_SUITE does.
            // We name the opt-in knob and offer the two sane exits
            // (fix the parse error, or flip the knob to 'full_suite')
            // without implying the current state is acceptable.
            case SKIPPED -> lines.add("                 onDiscoveryIncomplete = "
                    + "'skipped' meant no tests ran for this diff — fix the parse "
                    + "error to restore coverage, or set onDiscoveryIncomplete = "
                    + "'full_suite' if silently skipping a partial-parse diff is "
                    + "not the intended policy.");
        }
    }

    /**
     * Fires on {@link Situation#UNMAPPED_FILE} runs whose unmapped
     * bucket contains files in well-known polyglot JVM extensions
     * the plugin still cannot map ({@code .kts}, {@code .groovy},
     * {@code .scala}). Phase 2 PR #4 of issue #76 demotes the
     * pre-PR-4 framing — which read like an "AST-driven strategies
     * skipped" rollout signal pointing at the Java-only-mapping
     * limitation — to a single non-class-bearing-change line per
     * extension, matching the new reality after Kotlin AST
     * participation became default-on:
     *
     * <pre>{@code
     * Hint:            Non-Java/Kotlin source (.scala) mapped via filename only; AST-driven strategies skipped (separate issue).
     * }</pre>
     *
     * <p>Stable in its full literal form across PR #4+ — adopters
     * grepping for the older "the plugin currently maps only .java"
     * wording will hit nothing and need to migrate, which is
     * exactly the rollout signal we want at version-bump time.
     *
     * <p>Silent on UNMAPPED_FILE runs whose unmapped bucket is
     * purely config / asset / yaml — those are the "expected"
     * UNMAPPED_FILE shape and the {@code Outcome:} line already
     * explains them.
     */
    private static void appendUnmappedFileHint(List<String> lines,
                                               AffectedTestsResult result) {
        java.util.Set<String> polyglotExts = new java.util.LinkedHashSet<>();
        for (String path : result.buckets().unmappedFiles()) {
            String ext = polyglotExtensionOf(path);
            if (ext != null) {
                polyglotExts.add(ext);
            }
        }
        if (polyglotExts.isEmpty()) {
            return;
        }
        // Emit one demoted line per distinct extension so adopters
        // hitting more than one polyglot family in a single MR see
        // each one named explicitly. Insertion order is preserved
        // (LinkedHashSet) so the hint output is byte-stable for any
        // given diff shape.
        for (String ext : polyglotExts) {
            lines.add("Hint:            Non-Java/Kotlin source ("
                    + ext + ") mapped via filename only; "
                    + "AST-driven strategies skipped (separate issue).");
        }
    }

    /**
     * Renders the Kotlin-specific {@code --explain} hint block.
     * Routes between the three rollout-era strings based on
     * {@link AffectedTestsConfig#kotlinEnabled()} and the per-engine
     * {@link io.affectedtests.core.discovery.KotlinDiagnostics}.
     *
     * <h4>Phase 2 PR #4 (default-on) — four pinned AST-driven strings</h4>
     *
     * <p>When {@code config.kotlinEnabled()} is true and the parser
     * actually ran on at least one {@code .kt} file in the run, one
     * or more of these fire (from {@link io.affectedtests.core.discovery.KotlinDiagnostics}):
     *
     * <ul>
     *   <li>{@code Kotlin embeddable failed to load: {cause}. Treating
     *       .kt files as unparseable for this run.} — fires once when
     *       the {@code KotlinCoreEnvironment} bootstrap threw. The
     *       cause is the underlying exception's message, sanitised
     *       for log forgery.</li>
     *   <li>{@code Kotlin file failed to parse with embeddable
     *       {version}; counted into DISCOVERY_INCOMPLETE.} — fires
     *       once when at least one {@code .kt} file returned
     *       {@code null} from the parser. The WARN line at the
     *       failure site has already named the specific file; this
     *       hint is the per-run summary.</li>
     *   <li>{@code Kotlin file {path} declares package {parsed} but
     *       path-derives to {path-derived}; AST-driven strategies use
     *       the declared package, naming strategy uses the path-
     *       derived FQN.} — fires once per distinct mismatched file
     *       (capped at {@link
     *       io.affectedtests.core.discovery.KotlinDiagnostics#SAMPLE_LIMIT}).
     *       Surfaces the under-selection risk: the AST and the
     *       diff-side mapper disagree on the FQN.</li>
     *   <li>{@code Kotlin source AST-mapped to FQN {fqn}.} — fires
     *       once per distinct AST-mapped FQN (same cap), oldest-first
     *       insertion order. A "+N more" tail when truncated. The
     *       absence of every other Kotlin hint while this fires is
     *       the "happy path" rollout signal an adopter looks for.</li>
     * </ul>
     *
     * <h4>Phase 2 PR #1 — path-derived fallback strings</h4>
     *
     * <p>When {@code config.kotlinEnabled()} is false (adopter
     * explicitly disabled in DSL, or the engine hit a Kotlin-free
     * fast path), the original PR #1 hints route the explanation:
     *
     * <ul>
     *   <li>{@code Kotlin source mapped via filename only;
     *       AST-driven strategies skipped (issue #76).} — fires when
     *       any {@code .kt} file landed in
     *       {@link io.affectedtests.core.AffectedTestsResult.Buckets#productionFiles()}
     *       or
     *       {@link io.affectedtests.core.AffectedTestsResult.Buckets#testFiles()}.
     *       Tells adopters that the file was selected via path-derived
     *       FQN (NamingConventionStrategy + UsageStrategy tier 1
     *       import lookup against the synthetic {@code <basename>Kt}
     *       class), not via AST.</li>
     * </ul>
     *
     * <h4>Path-routing string — fires on either rollout phase</h4>
     *
     * <ul>
     *   <li>{@code Kotlin source unmapped (no matching source/test
     *       root); routed to unmapped bucket.} — fires when any
     *       {@code .kt} file landed in
     *       {@link io.affectedtests.core.AffectedTestsResult.Buckets#unmappedFiles()}.
     *       Distinct from the older polyglot hint
     *       ({@link #appendUnmappedFileHint}) which still fires for
     *       Groovy / Scala / {@code .kts} — those remain Java-only
     *       mapped pending separate follow-ups. The string narrows
     *       the diagnosis: a {@code .kt} in unmapped means the file
     *       path didn't match any configured source / test root, not
     *       that the plugin can't map Kotlin extensions.</li>
     * </ul>
     */
    static void appendKotlinMappingHints(List<String> lines,
                                         AffectedTestsConfig config,
                                         AffectedTestsResult result) {
        Buckets buckets = result.buckets();
        boolean kotlinMapped = anyKotlin(buckets.productionFiles())
                || anyKotlin(buckets.testFiles());
        boolean kotlinUnmapped = anyKotlin(buckets.unmappedFiles());

        // Path-routing hint fires in either rollout phase: it tells
        // adopters their .kt sits outside any configured source / test
        // root, which is independent of whether the AST parser is
        // engaged.
        if (kotlinUnmapped) {
            lines.add("Hint:            Kotlin source unmapped"
                    + " (no matching source/test root); routed to unmapped bucket.");
        }

        io.affectedtests.core.discovery.KotlinDiagnostics diag = result.kotlinDiagnostics();
        if (config.kotlinEnabled() && diag != null && !diag.isEmpty()) {
            appendKotlinAstHints(lines, diag);
            return;
        }

        // Fallback path: PR #1 hint preserved verbatim for adopters
        // who flipped {@code kotlinEnabled = false} in the DSL after
        // PR #4 (the documented escape hatch — see README known
        // limitations section).
        if (kotlinMapped) {
            lines.add("Hint:            Kotlin source mapped via filename only;"
                    + " AST-driven strategies skipped (issue #76).");
        }
    }

    /**
     * Emits the four pinned AST-driven Kotlin --explain strings
     * (issue #76 PR #4) in the order operators read them most
     * naturally: the load-failure case first (because it dominates
     * every subsequent line if it fires), then per-run summaries
     * (parse failures, mismatches), then the per-FQN AST-mapped
     * sample. Each line is rendered verbatim against the pinned
     * template — the substitution slots are sanitised at the
     * boundary so an attacker-committable filename or package name
     * cannot forge a fake plugin-status log line.
     */
    private static void appendKotlinAstHints(
            List<String> lines,
            io.affectedtests.core.discovery.KotlinDiagnostics diag) {
        String loadFailure = diag.embeddableLoadFailureCause();
        if (loadFailure != null && !loadFailure.isEmpty()) {
            lines.add("Hint:            Kotlin embeddable failed to load: "
                    + LogSanitizer.sanitize(loadFailure)
                    + ". Treating .kt files as unparseable for this run.");
        }
        if (diag.parseFailureCount() > 0) {
            lines.add("Hint:            Kotlin file failed to parse with embeddable "
                    + io.affectedtests.core.discovery.KotlinDiagnostics.EMBEDDABLE_VERSION
                    + "; counted into DISCOVERY_INCOMPLETE.");
        }
        if (diag.pathPackageMismatchCount() > 0) {
            int rendered = 0;
            for (var sample : diag.mismatchSamples()) {
                if (rendered >= EXPLAIN_SAMPLE_LIMIT) break;
                lines.add("Hint:            Kotlin file "
                        + LogSanitizer.sanitize(String.valueOf(sample.file()))
                        + " declares package "
                        + LogSanitizer.sanitize(sample.parsedPackage())
                        + " but path-derives to "
                        + LogSanitizer.sanitize(sample.pathDerivedPackage())
                        + "; AST-driven strategies use the declared package, "
                        + "naming strategy uses the path-derived FQN.");
                rendered++;
            }
            // Only emit the "… and N more" tail when at least one
            // sample line preceded it. With the post-review null-input
            // guards in {@link KotlinDiagnostics#recordPathPackageMismatch}
            // counter and sample size stay in lockstep, but the guard
            // protects against a future refactor that loosens that
            // invariant: a bare "… and 1 more" with no sample line
            // above it is an unhelpful trace that suggests the
            // renderer is broken rather than that the data was
            // malformed.
            if (rendered > 0 && diag.pathPackageMismatchCount() > rendered) {
                lines.add("Hint:            … and "
                        + (diag.pathPackageMismatchCount() - rendered)
                        + " more Kotlin file(s) with path/package mismatch.");
            }
        }
        if (diag.astMappedCount() > 0) {
            int rendered = 0;
            for (String fqn : diag.astMappedFqnSamples()) {
                if (rendered >= EXPLAIN_SAMPLE_LIMIT) break;
                lines.add("Hint:            Kotlin source AST-mapped to FQN "
                        + LogSanitizer.sanitize(fqn) + ".");
                rendered++;
            }
            if (rendered > 0 && diag.astMappedCount() > rendered) {
                lines.add("Hint:            … and "
                        + (diag.astMappedCount() - rendered)
                        + " more Kotlin source(s) AST-mapped this run.");
            }
        }
    }

    private static boolean anyKotlin(java.util.Collection<String> paths) {
        if (paths == null || paths.isEmpty()) return false;
        for (String path : paths) {
            // No `!endsWith(".gradle.kts")` carve-out needed here:
            // `.gradle.kts` ends in `.kts` (not `.kt`), so it can
            // never reach this branch. The `.kts` carve-out lives
            // in {@link #polyglotExtensionOf} where it is actually
            // load-bearing.
            if (path.toLowerCase(Locale.ROOT).endsWith(".kt")) {
                return true;
            }
        }
        return false;
    }

    /**
     * Returns the lowercased polyglot extension (e.g. {@code .kt})
     * for paths whose extension matches a known JVM-language file
     * shape, or {@code null} for everything else (including
     * {@code .java}, {@code .yml}, {@code .properties}, etc.).
     * Centralised here so the JSON renderer and tests share the
     * same classifier without copy-pasting the suffix list.
     *
     * <p>Gradle Kotlin DSL build scripts ({@code build.gradle.kts},
     * {@code settings.gradle.kts}) are deliberately excluded: they
     * are Kotlin syntactically but configuration files semantically,
     * and firing the "your Kotlin sources are unmapped" hint when
     * the only Kotlin file in the diff is {@code build.gradle.kts}
     * would be misleading (it is unmapped because no strategy maps
     * build scripts, not because of the .kt-file gap issue #47
     * tracks).
     */
    private static String polyglotExtensionOf(String path) {
        String lower = path.toLowerCase(Locale.ROOT);
        if (lower.endsWith(".gradle.kts")) return null;
        // `.kt` was deliberately dropped in PR #1 of issue #76:
        // post-PR-1 the plugin maps Kotlin sources via
        // path-derived FQN (PathToClassMapper), so a `.kt` in the
        // unmapped bucket means the file sits outside any
        // configured source / test root — not that the plugin
        // can't see Kotlin extensions. The phase 1 hint's text
        // ("the plugin currently maps only .java") would be
        // factually wrong for `.kt`, and would contradict the new
        // `Kotlin source unmapped (no matching source/test root)`
        // hint emitted by {@link #appendKotlinMappingHints}.
        // `.kts`, `.groovy`, `.gvy`, `.scala`, `.sc` remain
        // Java-only mapped; they keep the original phase-1 hint
        // text and the link to issue #47.
        if (lower.endsWith(".kts"))    return ".kts";
        if (lower.endsWith(".groovy")) return ".groovy";
        if (lower.endsWith(".gvy"))    return ".gvy";
        if (lower.endsWith(".scala"))  return ".scala";
        if (lower.endsWith(".sc"))     return ".sc";
        return null;
    }

    private static String formatInlineList(List<String> items) {
        if (items.isEmpty()) {
            return "[]";
        }
        return items.stream().collect(Collectors.joining(", ", "[", "]"));
    }

    /**
     * Renders the discovery profile (issue #42) so adopters can see
     * directly from {@code --explain} how dispatch executed and which
     * strategy is the dominant wall-time consumer. Format:
     * <pre>
     * Discovery:       parallel (4 threads, 12.3ms total)
     *   naming     :   0.8ms (2 tests)
     *   usage      :   4.5ms (5 tests)
     *   impl       :   2.1ms (1 test)
     *   transitive :  11.9ms (3 tests, dominant)
     * </pre>
     *
     * <p>Empty profiles (test-only fast path, EMPTY_DIFF, etc.) are
     * skipped on purpose — printing "0ms total" would just add a
     * meaningless line for situations that didn't run discovery.
     *
     * <p>Sub-millisecond timings round to {@code 0ms} in the output;
     * we intentionally don't print microseconds because a) the
     * dominant signal at that scale is JVM warm-up, not strategy
     * cost, and b) test snapshots that pin millisecond-rounded
     * output won't churn on every run. The dominant-strategy hint
     * is delegated to
     * {@link DiscoveryProfile#dominantStrategy()} so the record and
     * the renderer agree on what "dominant" means; the renderer
     * adds the trace-only floor (multi-strategy + ≥1ms total) on
     * top of that single source of truth.
     *
     * <p>Package-private so {@code ExplainRendererTest}
     * can pin both the empty-profile fast path and the rendered
     * shape without spinning up Gradle.
     */
    static void appendDiscoveryProfile(List<String> lines, AffectedTestsResult result) {
        DiscoveryProfile profile = result.discoveryProfile();
        if (profile == null
                || profile.perStrategyWallTime().isEmpty()
                || profile.totalDiscoveryWallTime().isZero()) {
            return;
        }
        String header = profile.parallelEnabled()
                ? "parallel (" + profile.concurrencyLevel() + " threads, "
                        + profile.totalDiscoveryWallTime().toMillis() + "ms total)"
                : "serial (" + profile.totalDiscoveryWallTime().toMillis() + "ms total)";
        lines.add("Discovery:       " + header);

        // Trace-only floor: only flag a dominant strategy when the
        // total wall time is at least 1ms. Anything finer is JVM-
        // warmup noise that shouldn't drive the operator's attention.
        // {@link DiscoveryProfile#dominantStrategy()} already
        // enforces "more than one strategy ran" and "strictly greater
        // than runner-up" — we just gate on the floor here.
        String dominant = null;
        if (profile.totalDiscoveryWallTime().toMillis() >= 1) {
            dominant = profile.dominantStrategy();
        }

        for (Map.Entry<String, java.time.Duration> e : profile.perStrategyWallTime().entrySet()) {
            String strategyName = e.getKey();
            long ms = e.getValue().toMillis();
            int testCount = profile.perStrategyTestCount().getOrDefault(strategyName, 0);
            String testWord = testCount == 1 ? "test" : "tests";
            String marker = strategyName.equals(dominant) ? ", dominant" : "";
            lines.add(String.format(Locale.ROOT, "  %-11s: %4dms (%d %s%s)",
                    strategyName, ms, testCount, testWord, marker));
        }
    }

    /**
     * Renders the "Modules:" section of the {@code --explain} trace.
     * No-op when the map is empty — every non-SELECTED run threads an
     * empty map through so those traces stay compact. On SELECTED
     * runs we list each {@code :module:test} target with its class
     * count, then up to
     * {@link #LIFECYCLE_FQN_PREVIEW_LIMIT} FQNs per module, matching
     * the same preview cap the actual dispatch path uses — so an
     * operator comparing an {@code --explain} trace against a
     * subsequent non-explain run sees the same preview shape.
     *
     * <p>Package-private so
     * {@code ExplainRendererTest} can pin both the
     * empty-map fast path and the preview shape without spinning up
     * Gradle.
     */
    static void appendModulesBlock(List<String> lines, Map<String, List<String>> moduleGroups) {
        if (moduleGroups == null || moduleGroups.isEmpty()) {
            return;
        }
        int totalFqns = moduleGroups.values().stream().mapToInt(List::size).sum();
        String moduleWord = moduleGroups.size() == 1 ? "module" : "modules";
        String classWord = totalFqns == 1 ? "class" : "classes";
        lines.add("Modules:         " + moduleGroups.size() + " " + moduleWord + ", "
                + totalFqns + " test " + classWord + " to dispatch");
        for (Map.Entry<String, List<String>> entry : moduleGroups.entrySet()) {
            // Contract: callers pass the key through
            // {@link #testTaskPath(String)}, which guarantees a
            // canonical ":module:test" / ":test" shape with a leading
            // colon. We assert rather than silently re-normalise so
            // any future caller that forgets the helper breaks loudly
            // in tests instead of producing a ":x" / "x" mixed trace.
            String taskPath = entry.getKey();
            List<String> fqns = entry.getValue();
            assert taskPath.startsWith(":") : "appendModulesBlock expects testTaskPath-shaped "
                    + "keys (leading ':'); got '" + taskPath + "' — route through "
                    + "ExplainRenderer#testTaskPath before inserting into the map";
            int size = fqns.size();
            String rowClassWord = size == 1 ? "class" : "classes";
            lines.add("  " + taskPath + " (" + size + " test " + rowClassWord + ")");
            int preview = Math.min(size, LIFECYCLE_FQN_PREVIEW_LIMIT);
            for (int i = 0; i < preview; i++) {
                lines.add("    " + fqns.get(i));
            }
            if (size > preview) {
                lines.add("    … and " + (size - preview) + " more (use --info for full list)");
            }
        }
    }

    /**
     * Issue&nbsp;#132 — renders the headerEdges augmentation block
     * of the {@code --explain} trace. The block reports four things
     * the operator needs to answer "why did this MR's class set
     * grow?":
     *
     * <ul>
     *   <li>The augmented-set total ({@code +N classes from header
     *       edges}) — the headline number that tells the operator
     *       whether the strategy contributed at all.</li>
     *   <li>A per-category preview of every {@link
     *       io.affectedtests.core.discovery.HeaderEdgesStrategy.EdgeStatus#ADDED}
     *       edge, capped by {@link #EXPLAIN_SAMPLE_LIMIT} so a
     *       framework-y diff can't spam the trace.</li>
     *   <li>The list of types whose downward impl-walk was
     *       suppressed by the sibling cap, with the cap value
     *       inline so the operator doesn't have to cross-reference
     *       the config knob.</li>
     *   <li>A summary count of {@code IGNORED_BY_GLOB} /
     *       {@code IGNORED_BY_CATEGORY} / {@code UNRESOLVED} edges,
     *       so an unexpectedly small augmentation can be traced back
     *       to a too-aggressive ignore-glob list or a missing
     *       category opt-in.</li>
     * </ul>
     *
     * <p>The whole block is skipped when augmentation didn't fire
     * (no augmented types, no suppressed types, and no edges at
     * all) — keeps the trace compact on the common case where the
     * strategy adds nothing new.
     */
    /**
     * Issue&nbsp;#133 — renders the Spring application / configuration
     * triggers found in the diff and the setting that decided each one.
     * Silent when nothing fired.
     */
    static void appendSpringEscalationBlock(List<String> lines, AffectedTestsResult result) {
        var escalation = result.springEscalation();
        if (escalation.triggers().isEmpty()) {
            return;
        }
        lines.add("Spring escalation:");
        for (var trigger : escalation.triggers()) {
            lines.add("  " + LogSanitizer.sanitize(trigger.file()) + " — @"
                    + LogSanitizer.sanitize(trigger.annotation())
                    + " → " + trigger.kind().settingName() + " = "
                    + trigger.effect().name().toLowerCase(Locale.ROOT));
        }
        if (escalation.effect() == SpringEscalationEffect.INTEGRATION_TESTS && result.runAll()) {
            lines.add(result.situation() == Situation.SPRING_CONFIG_CHANGED
                    ? "  No test matched integrationTestPatterns, so the full suite runs."
                    : "  The full suite already includes the integration tests.");
        }
    }

    static void appendHeaderEdgesBlock(List<String> lines, AffectedTestsResult result) {
        io.affectedtests.core.discovery.HeaderEdgesStrategy.AugmentationResult he =
                result.headerEdgesAugmentation();
        if (he == null) return;
        int added = he.augmentedTypes().size();
        int suppressed = he.suppressedFromImplWalk().size();
        List<io.affectedtests.core.discovery.HeaderEdgesStrategy.HeaderEdge> edges = he.edges();
        if (edges.isEmpty() && suppressed == 0) {
            return;
        }
        long addedEdges = edges.stream()
                .filter(e -> e.status() == io.affectedtests.core.discovery.HeaderEdgesStrategy.EdgeStatus.ADDED)
                .count();
        long byGlob = edges.stream()
                .filter(e -> e.status() == io.affectedtests.core.discovery.HeaderEdgesStrategy.EdgeStatus.IGNORED_BY_GLOB)
                .count();
        long byCategory = edges.stream()
                .filter(e -> e.status() == io.affectedtests.core.discovery.HeaderEdgesStrategy.EdgeStatus.IGNORED_BY_CATEGORY)
                .count();
        long unresolved = edges.stream()
                .filter(e -> e.status() == io.affectedtests.core.discovery.HeaderEdgesStrategy.EdgeStatus.UNRESOLVED)
                .count();
        long siblingCap = edges.stream()
                .filter(e -> e.status() == io.affectedtests.core.discovery.HeaderEdgesStrategy.EdgeStatus.SKIPPED_SIBLING_CAP)
                .count();

        lines.add("Header edges (issue #132):");
        lines.add("  augmented:      " + added + " class(es) total, "
                + addedEdges + " edge(s) added");
        lines.add("  filtered:       "
                + byGlob + " by ignore-glob, "
                + byCategory + " by category opt-out, "
                + unresolved + " unresolved, "
                + siblingCap + " skipped by sibling-cap");

        if (addedEdges > 0) {
            lines.add("  added edges (sample):");
            int shown = 0;
            for (var edge : edges) {
                if (edge.status() != io.affectedtests.core.discovery.HeaderEdgesStrategy.EdgeStatus.ADDED) continue;
                if (shown >= EXPLAIN_SAMPLE_LIMIT) {
                    lines.add("    … and " + (addedEdges - shown) + " more");
                    break;
                }
                shown++;
                String target = edge.targetFqn() != null ? edge.targetFqn() : edge.targetName();
                lines.add("    " + LogSanitizer.sanitize(edge.sourceFqn())
                        + " --[" + edge.category() + "]--> "
                        + LogSanitizer.sanitize(target));
            }
        }

        if (suppressed > 0) {
            lines.add("  suppressed impl-walk (sibling cap):");
            int shown = 0;
            for (String fqn : he.suppressedFromImplWalk()) {
                if (shown >= EXPLAIN_SAMPLE_LIMIT) {
                    lines.add("    … and " + (suppressed - shown) + " more");
                    break;
                }
                shown++;
                lines.add("    " + LogSanitizer.sanitize(fqn));
            }
        }
    }

    /**
     * Issue&nbsp;#132 — JSON counterpart to
     * {@link #appendHeaderEdgesBlock}. Always emits the field
     * ({@code "headerEdges": {...}}) so consumers can iterate
     * without null-checking; the no-op case is the {@code added:0,
     * suppressed:0, edges:[]} shape. Per-edge entries carry the
     * resolved FQN when one is known and {@code null} for
     * {@code UNRESOLVED} edges so dashboards can distinguish "we
     * resolved it but suppressed it" from "we couldn't resolve it
     * at all".
     */
    private static void appendSpringEscalationJson(StringBuilder json, AffectedTestsResult result) {
        var escalation = result.springEscalation();
        json.append("\"springEscalation\":{");
        appendJsonField(json, "effect", escalation.effect().name()); json.append(',');
        json.append("\"triggers\":[");
        boolean first = true;
        for (var trigger : escalation.triggers()) {
            if (!first) json.append(',');
            first = false;
            json.append('{');
            appendJsonField(json, "file", LogSanitizer.sanitize(trigger.file())); json.append(',');
            appendJsonField(json, "annotation", LogSanitizer.sanitize(trigger.annotation())); json.append(',');
            appendJsonField(json, "setting", trigger.kind().settingName()); json.append(',');
            appendJsonField(json, "effect", trigger.effect().name());
            json.append('}');
        }
        json.append("]},");
    }

    private static void appendHeaderEdgesJson(StringBuilder json, AffectedTestsResult result) {
        io.affectedtests.core.discovery.HeaderEdgesStrategy.AugmentationResult he =
                result.headerEdgesAugmentation();
        json.append("\"headerEdges\":{");
        if (he == null) {
            appendJsonField(json, "added", 0); json.append(',');
            appendJsonField(json, "suppressed", 0); json.append(',');
            json.append("\"edges\":[]");
            json.append("},");
            return;
        }
        appendJsonField(json, "added", he.augmentedTypes().size()); json.append(',');
        appendJsonField(json, "suppressed", he.suppressedFromImplWalk().size()); json.append(',');
        json.append("\"suppressedFqns\":[");
        boolean firstSup = true;
        int supShown = 0;
        for (String fqn : he.suppressedFromImplWalk()) {
            if (supShown >= EXPLAIN_SAMPLE_LIMIT) break;
            if (!firstSup) json.append(',');
            firstSup = false;
            supShown++;
            json.append('"').append(jsonEscape(LogSanitizer.sanitize(fqn))).append('"');
        }
        json.append("],");

        json.append("\"edges\":[");
        boolean firstEdge = true;
        int edgeShown = 0;
        for (var edge : he.edges()) {
            if (edgeShown >= EXPLAIN_SAMPLE_LIMIT) break;
            if (!firstEdge) json.append(',');
            firstEdge = false;
            edgeShown++;
            json.append('{');
            appendJsonField(json, "source", LogSanitizer.sanitize(edge.sourceFqn())); json.append(',');
            appendJsonField(json, "target",
                    edge.targetFqn() == null ? null : LogSanitizer.sanitize(edge.targetFqn()));
            json.append(',');
            appendJsonField(json, "targetName", LogSanitizer.sanitize(edge.targetName())); json.append(',');
            appendJsonField(json, "category", edge.category()); json.append(',');
            appendJsonField(json, "status", edge.status().name());
            if (edge.ignoreGlob() != null) {
                json.append(',');
                appendJsonField(json, "ignoreGlob", edge.ignoreGlob());
            }
            json.append('}');
        }
        json.append("]");
        json.append("},");
    }

    private static void appendSample(List<String> lines, String label, Set<String> files) {
        if (files.isEmpty()) {
            return;
        }
        // Filenames originate from the git diff of an (on the merge-gate,
        // attacker-controllable) MR tree. Sanitise before they reach the
        // logger — see LogSanitizer for the full log-forgery rationale.
        String preview = files.stream()
                .sorted()
                .limit(EXPLAIN_SAMPLE_LIMIT)
                .map(LogSanitizer::sanitize)
                .collect(Collectors.joining(", "));
        if (files.size() > EXPLAIN_SAMPLE_LIMIT) {
            preview = preview + ", … (+" + (files.size() - EXPLAIN_SAMPLE_LIMIT) + " more)";
        }
        lines.add("  " + label + " sample: " + preview);
    }

    /**
     * Situation order used by the explain trace and anywhere else we
     * render a full per-situation matrix. Matches the evaluation order
     * documented on {@link Situation} so operators can read the trace
     * top-to-bottom and mentally simulate the engine without cross-
     * referencing another doc.
     */
    private static List<Situation> situationOrder() {
        // Mirrors the engine's evaluation order in
        // {@link io.affectedtests.core.AffectedTestsEngine#run()}:
        // DISCOVERY_INCOMPLETE short-circuits before DISCOVERY_EMPTY /
        // DISCOVERY_SUCCESS whenever parseFailureCount > 0. The
        // --explain trace has to list the situations in the same
        // order an operator reads the engine logs, otherwise the
        // matrix reads as a lie when a parse-failure run elides
        // DISCOVERY_EMPTY.
        return List.of(
                Situation.EMPTY_DIFF,
                Situation.ALL_FILES_IGNORED,
                Situation.ALL_FILES_OUT_OF_SCOPE,
                Situation.UNMAPPED_FILE,
                Situation.SPRING_CONFIG_CHANGED,
                Situation.DISCOVERY_INCOMPLETE,
                Situation.DISCOVERY_EMPTY,
                Situation.DISCOVERY_SUCCESS
        );
    }

    private static String describeSource(ActionSource source) {
        return switch (source) {
            case EXPLICIT     -> "explicit onXxx setting";
            case MODE_DEFAULT -> "mode default";
        };
    }

    /**
     * Renders the same decision trace as {@link #renderExplainTrace} but
     * as a single-line, compact JSON object suitable for direct
     * consumption by dashboards / telemetry pipelines. Schema version
     * is carried in the {@code "version"} field so consumers can
     * detect future additions; new fields will be added additively
     * within {@link #EXPLAIN_JSON_SCHEMA_VERSION} as long as no
     * existing field's name or type changes.
     *
     * <p>The renderer is a pure function of {@link AffectedTestsConfig},
     * {@link AffectedTestsResult}, and the per-module breakdown — no
     * Gradle services, no I/O — so the unit tests exercise it directly
     * without spinning up a build runtime, mirroring the text-trace
     * unit-test ergonomics. Bucket samples are capped at
     * {@link #EXPLAIN_SAMPLE_LIMIT} (matching the text trace) so the
     * payload size stays bounded for very large diffs; consumers
     * that need full bucket contents can compare the per-bucket count
     * field against the per-bucket sample array length to detect
     * truncation.
     *
     * <p><b>Why a hand-rolled serialiser:</b> the plugin deliberately
     * has no Jackson / Gson dependency (keeps the published artifact
     * small and avoids version conflicts with adopter projects). The
     * schema is small, fixed, and string-keyed so a focussed escaper
     * + concatenation is enough; adding a JSON library for one
     * 50-line method would be a poor trade.
     */
    public static String renderExplainJson(AffectedTestsConfig config,
                                    AffectedTestsResult result,
                                    Map<String, List<String>> moduleGroups) {
        StringBuilder json = new StringBuilder(512);
        json.append('{');
        appendJsonField(json, "version", EXPLAIN_JSON_SCHEMA_VERSION); json.append(',');
        appendJsonField(json, "baseRef", config.baseRef()); json.append(',');

        json.append("\"mode\":{");
        appendJsonField(json, "configured", config.mode().name()); json.append(',');
        appendJsonField(json, "effective", config.effectiveMode().name());
        json.append("},");

        appendJsonField(json, "changedFiles", result.changedFiles().size()); json.append(',');

        Buckets buckets = result.buckets();
        json.append("\"buckets\":{");
        appendJsonField(json, "ignored", buckets.ignoredFiles().size()); json.append(',');
        appendJsonField(json, "outOfScope", buckets.outOfScopeFiles().size()); json.append(',');
        appendJsonField(json, "production", buckets.productionFiles().size()); json.append(',');
        appendJsonField(json, "test", buckets.testFiles().size()); json.append(',');
        appendJsonField(json, "unmapped", buckets.unmappedFiles().size());
        json.append("},");

        // Bucket samples mirror the text-trace cap — same truncation
        // posture, same EXPLAIN_SAMPLE_LIMIT applied. Skip empty
        // buckets entirely so the payload doesn't bloat with five
        // empty arrays on a typical clean diff.
        json.append("\"samples\":{");
        boolean firstSample = true;
        firstSample = appendBucketSampleField(json, firstSample, "ignored", buckets.ignoredFiles());
        firstSample = appendBucketSampleField(json, firstSample, "outOfScope", buckets.outOfScopeFiles());
        firstSample = appendBucketSampleField(json, firstSample, "production", buckets.productionFiles());
        firstSample = appendBucketSampleField(json, firstSample, "test", buckets.testFiles());
        appendBucketSampleField(json, firstSample, "unmapped", buckets.unmappedFiles());
        json.append("},");

        appendJsonField(json, "situation", result.situation().name()); json.append(',');

        json.append("\"action\":{");
        appendJsonField(json, "name", result.action().name()); json.append(',');
        appendJsonField(json, "source", config.actionSourceFor(result.situation()).name());
        json.append("},");

        // Outcome shape mirrors the text trace's "Outcome:" line but
        // exposes the components separately so consumers don't have
        // to string-parse "FULL_SUITE — non-Java change in diff" back
        // into kind + reason. The kind is one of FULL_SUITE / SKIPPED
        // / SELECTED; selectedClassCount is only meaningful on
        // SELECTED but is always present (0 elsewhere) so the schema
        // is total — consumers don't need to branch on optional
        // fields.
        json.append("\"outcome\":{");
        String outcomeKind;
        if (result.runAll()) {
            outcomeKind = "FULL_SUITE";
        } else if (result.skipped()) {
            outcomeKind = "SKIPPED";
        } else if (result.action() == Action.SELECTED) {
            outcomeKind = "SELECTED";
        } else {
            outcomeKind = result.action().name();
        }
        appendJsonField(json, "kind", outcomeKind); json.append(',');
        appendJsonField(json, "selectedClassCount", result.testClassFqns().size()); json.append(',');
        appendJsonField(json, "escalationReason", result.escalationReason().name());
        json.append("},");

        // Modules block: only populated on SELECTED runs (the text
        // renderer has the same conditional). Keep the array always
        // present (empty when there's no selection) so consumers can
        // iterate without null-checking.
        json.append("\"modules\":[");
        boolean firstModule = true;
        if (moduleGroups != null) {
            for (Map.Entry<String, List<String>> entry : moduleGroups.entrySet()) {
                if (!firstModule) json.append(',');
                firstModule = false;
                json.append('{');
                appendJsonField(json, "task", entry.getKey()); json.append(',');
                appendJsonField(json, "fqns", entry.getValue());
                json.append('}');
            }
        }
        json.append("],");

        // Discovery profile (issue #42, schema v2). Always present so
        // consumers can iterate without null-checking; an
        // empty-strategy case (test-only fast path, EMPTY_DIFF) shows
        // up as `parallelEnabled: false`, `concurrencyLevel: 0`,
        // `totalMillis: 0`, and an empty `perStrategy` array.
        DiscoveryProfile profile = result.discoveryProfile();
        json.append("\"discovery\":{");
        appendJsonField(json, "parallelEnabled", profile.parallelEnabled());
        json.append(',');
        appendJsonField(json, "concurrencyLevel", profile.concurrencyLevel()); json.append(',');
        appendJsonField(json, "totalMillis", (int) profile.totalDiscoveryWallTime().toMillis());
        json.append(',');
        json.append("\"perStrategy\":[");
        boolean firstStrategy = true;
        for (Map.Entry<String, java.time.Duration> e : profile.perStrategyWallTime().entrySet()) {
            if (!firstStrategy) json.append(',');
            firstStrategy = false;
            json.append('{');
            appendJsonField(json, "name", e.getKey()); json.append(',');
            appendJsonField(json, "millis", (int) e.getValue().toMillis()); json.append(',');
            appendJsonField(json, "tests",
                    profile.perStrategyTestCount().getOrDefault(e.getKey(), 0));
            json.append('}');
        }
        json.append("]},");

        // Issue #132 — headerEdges augmentation. Always present so
        // consumers can iterate without null-checking; the empty-no-op
        // case shows up as zero counts and an empty edges array.
        // {@link #appendHeaderEdgesJson} owns the encoding so the
        // text and JSON renderers can't drift apart on the field
        // names.
        appendHeaderEdgesJson(json, result);

        appendSpringEscalationJson(json, result);

        // The action matrix is cheap to serialise (5 entries) and
        // invaluable for "why did my explicit setting not win"
        // dashboards. Same shape as the text trace's "Action matrix"
        // block: situation -> {action, source}.
        json.append("\"actionMatrix\":{");
        boolean firstMatrix = true;
        for (Situation s : situationOrder()) {
            if (!firstMatrix) json.append(',');
            firstMatrix = false;
            json.append('"').append(jsonEscape(s.name())).append("\":{");
            appendJsonField(json, "action", config.actionFor(s).name()); json.append(',');
            appendJsonField(json, "source", config.actionSourceFor(s).name());
            json.append('}');
        }
        json.append('}');

        json.append('}');
        return json.toString();
    }

    /**
     * Renders one entry of the bucket-samples block. Empty buckets
     * are skipped entirely so the payload stays compact on the
     * common clean-diff case where most buckets are empty. Returns
     * the updated {@code first} flag so the caller knows whether to
     * emit a leading comma on the next field.
     */
    private static boolean appendBucketSampleField(StringBuilder json, boolean first,
                                                   String key, Set<String> files) {
        if (files.isEmpty()) {
            return first;
        }
        if (!first) json.append(',');
        List<String> capped = files.stream()
                .sorted()
                .limit(EXPLAIN_SAMPLE_LIMIT)
                .map(LogSanitizer::sanitize)
                .toList();
        appendJsonField(json, key, capped);
        return false;
    }

    private static void appendJsonField(StringBuilder json, String key, String value) {
        json.append('"').append(jsonEscape(key)).append("\":");
        if (value == null) {
            json.append("null");
        } else {
            json.append('"').append(jsonEscape(value)).append('"');
        }
    }

    private static void appendJsonField(StringBuilder json, String key, int value) {
        json.append('"').append(jsonEscape(key)).append("\":").append(value);
    }

    private static void appendJsonField(StringBuilder json, String key, boolean value) {
        json.append('"').append(jsonEscape(key)).append("\":").append(value);
    }

    private static void appendJsonField(StringBuilder json, String key, List<String> values) {
        json.append('"').append(jsonEscape(key)).append("\":[");
        boolean first = true;
        for (String v : values) {
            if (!first) json.append(',');
            first = false;
            json.append('"').append(jsonEscape(v == null ? "" : v)).append('"');
        }
        json.append(']');
    }

    /**
     * RFC 8259 string escaper. Escapes the six required control
     * characters ({@code \b \f \n \r \t \"} / {@code \\}) and emits
     * any other character below 0x20 as a {@code \\u}NNNN sequence.
     * Forward slash and the non-mandatory unicode separators are
     * passed through — RFC 8259 only requires escaping where the
     * unescaped form would terminate the string or break the JSON
     * grammar.
     *
     * <p>The input strings on the merge gate are attacker-influenced
     * (filenames from the diff, FQNs derived from those filenames),
     * so this method must be defensively comprehensive. A bare
     * unsanitised newline in a sample path would terminate the JSON
     * line and let an attacker inject a forged trace into a
     * dashboard pipeline.
     */
    static String jsonEscape(String s) {
        StringBuilder out = new StringBuilder(s.length() + 8);
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '\"' -> out.append("\\\"");
                case '\\' -> out.append("\\\\");
                case '\b' -> out.append("\\b");
                case '\f' -> out.append("\\f");
                case '\n' -> out.append("\\n");
                case '\r' -> out.append("\\r");
                case '\t' -> out.append("\\t");
                default -> {
                    if (c < 0x20) {
                        // Split the "\\u" prefix from the format
                        // specifier so javac does not read the
                        // following four characters as a unicode
                        // escape sequence (Java unicode escapes
                        // are processed in the source-text phase
                        // before lexing, even inside comments).
                        out.append("\\u")
                                .append(String.format(Locale.ROOT, "%04x", (int) c));
                    } else {
                        out.append(c);
                    }
                }
            }
        }
        return out.toString();
    }
}

package io.affectedtests.gradle;

import io.affectedtests.core.AffectedTestsEngine;
import io.affectedtests.core.AffectedTestsEngine.AffectedTestsResult;
import io.affectedtests.core.config.Action;
import io.affectedtests.core.config.AffectedTestsConfig;
import io.affectedtests.core.config.Mode;
import io.affectedtests.core.config.Situation;
import io.affectedtests.core.config.SpringEscalationEffect;
import io.affectedtests.core.explain.ExplainRenderer;
import io.affectedtests.core.util.LogSanitizer;
import org.gradle.api.DefaultTask;
import org.gradle.api.GradleException;
import org.gradle.api.file.DirectoryProperty;
import org.gradle.api.provider.ListProperty;
import org.gradle.api.provider.MapProperty;
import org.gradle.api.provider.Property;
import org.gradle.api.tasks.Input;
import org.gradle.api.tasks.Internal;
import org.gradle.api.tasks.TaskAction;
import org.gradle.api.tasks.options.Option;
import org.gradle.process.ExecOperations;
import org.gradle.process.ExecResult;
import org.gradle.work.DisableCachingByDefault;

import javax.inject.Inject;
import java.io.File;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * Gradle task that detects affected tests and executes them.
 *
 * <p>Execution flow:
 * <ol>
 *   <li>Detects git changes against the configured base ref</li>
 *   <li>Maps changed files to production/test classes</li>
 *   <li>Discovers which test classes are affected</li>
 *   <li>Groups FQNs by owning subproject and runs {@code :<module>:test --tests <fqn>}
 *       once per module so that {@code --tests} filters don't cross module boundaries</li>
 * </ol>
 *
 * <p>Configuration-cache safe: every input is a Gradle {@code Property} /
 * {@code ListProperty} / {@code MapProperty} / {@code DirectoryProperty},
 * the dispatch path runs through an injected {@link ExecOperations}
 * service, and no {@code Project} or live build-time object is captured
 * by the task action. Reading the live git state and walking the source
 * tree happen entirely inside {@link #runAffectedTests()} — that's
 * task-action work, which CC stores once and replays on subsequent
 * runs without re-resolving the task graph.
 *
 * <p>The task is deliberately marked as never up-to-date
 * ({@code outputs.upToDateWhen(t -> false)}) so a real git change always
 * triggers a re-run; that's an up-to-date concern, independent of CC.
 *
 * <p>The build cache is disabled for the same reason the up-to-date
 * check is: the task has no cacheable outputs (it dispatches {@code
 * :test} runs and writes nothing of its own), and its work depends on
 * live git state which the build cache cannot key on. Gradle 9.5+'s
 * {@code validatePlugins} requires this be declared explicitly.
 */
@DisableCachingByDefault(because =
        "AffectedTestTask is a dispatcher: it reads live git state, "
                + "selects affected tests, and forwards to :test. It produces "
                + "no cacheable outputs and is forced never-up-to-date so a "
                + "real git change always triggers a re-run.")
public abstract class AffectedTestTask extends DefaultTask {

    public AffectedTestTask() {
        // No declared outputs and the result depends on live git state,
        // so up-to-date checks must always miss. CC compatibility is a
        // separate concern (the task IS CC-safe — see the class Javadoc)
        // so we no longer self-mark with notCompatibleWithConfigurationCache.
        getOutputs().upToDateWhen(t -> false);
    }

    /**
     * Git base ref to diff against.
     * Default: {@code "origin/master"}. Override via {@code -PaffectedTestsBaseRef=...}.
     *
     * @return the base ref property
     */
    @Input
    public abstract Property<String> getBaseRef();

    /**
     * Whether to include uncommitted (unstaged) changes in the diff.
     * Default: {@code false} — committed-only, so a local run picks
     * the same tests CI would pick on the same HEAD, and two runs on
     * the same commit are deterministic. Flip to {@code true} in
     * {@code build.gradle} if you iterate on tests locally and want
     * WIP to seed the diff.
     *
     * @return the include uncommitted property
     */
    @Input
    public abstract Property<Boolean> getIncludeUncommitted();

    /**
     * Whether to include staged (added to index) changes in the diff.
     * Default: {@code false} — see {@link #getIncludeUncommitted()} for
     * the rationale; both knobs move together on the CI-first defaults.
     *
     * @return the include staged property
     */
    @Input
    public abstract Property<Boolean> getIncludeStaged();

    /**
     * Discovery strategies to use for finding affected tests.
     * Valid values: {@code "naming"}, {@code "usage"}, {@code "impl"}, {@code "transitive"}.
     * Default: all four.
     *
     * @return the strategies list property
     */
    @Input
    public abstract ListProperty<String> getStrategies();

    /**
     * How many levels of transitive dependencies to follow when the
     * {@code transitive} strategy is enabled.
     * Range: 0 (disabled) to 5. Default: {@code 4} — matches the depth
     * most Java controller &rarr; service &rarr; repository chains
     * actually reach in Modulr-shaped codebases while leaving one level
     * of margin. The pre-v2 default was {@code 2}, which under-reached
     * on any MR that crossed more than one seam; consumers reading this
     * Javadoc were being told they still needed to set {@code 4}
     * explicitly — they do not.
     *
     * @return the transitive depth property
     */
    @Input
    public abstract Property<Integer> getTransitiveDepth();

    /**
     * Whether to fan the four discovery strategies out across a small
     * thread pool (default {@code true}, issue #42). Wired from the
     * {@code parallelDiscovery} extension property; can also be
     * overridden per-invocation via the Gradle property
     * {@code -PaffectedTestsParallelDiscovery=false}.
     *
     * @return the parallel-discovery property
     */
    @Input
    public abstract Property<Boolean> getParallelDiscovery();

    /**
     * Whether to register the Kotlin AST parser for {@code .kt} files
     * (issue #76 Phase 2, PR #4). Default {@code true} — Kotlin
     * sources participate in AST-driven discovery (Usage / Impl /
     * Transitive) on every run. The {@code -Daffected-tests.kotlin.enabled}
     * system property has been removed; adopters who hit a regression
     * flip the DSL property to {@code false} or route the affected
     * sources via {@code outOfScopeSourceDirs} / {@code outOfScopeTestDirs}.
     *
     * <p>The flag value participates in the project-index cache hash
     * so a flip across consecutive runs forces a clean rescan rather
     * than reusing rows the new flag value would not produce.
     *
     * @return the Kotlin-enabled property
     */
    @Input
    public abstract Property<Boolean> getKotlinEnabled();

    /**
     * Issue&nbsp;#132 — kill switch for the {@code headerEdges}
     * discovery strategy. See
     * {@link AffectedTestsExtension#getHeaderEdgesEnabled()} for
     * the full rationale. {@code @Input} so a flip across runs
     * forces fresh discovery — the strategy's contribution can
     * widen the selected set materially.
     *
     * @return the headerEdges-enabled property
     */
    @Input
    public abstract Property<Boolean> getHeaderEdgesEnabled();

    /**
     * Issue&nbsp;#132 — header-edge categories the adopter has
     * opted OUT of. See
     * {@link AffectedTestsExtension#getHeaderEdgesExclude()} for
     * the valid category names and rationale. Unset (or empty)
     * means "all categories on".
     *
     * @return the headerEdgesExclude list property
     */
    @Input
    @org.gradle.api.tasks.Optional
    public abstract ListProperty<String> getHeaderEdgesExclude();

    /**
     * Issue&nbsp;#132 — header-edge walk depth ({@code 1}, the
     * default, walks immediate header targets only). See
     * {@link AffectedTestsExtension#getHeaderEdgesDepth()} for the
     * clamping and "explosion at depth>2" rationale.
     *
     * @return the headerEdges depth property
     */
    @Input
    public abstract Property<Integer> getHeaderEdgesDepth();

    /**
     * Issue&nbsp;#132 — sibling cap on the downward impl-walk
     * triggered by a header-edge-added type. See
     * {@link AffectedTestsExtension#getHeaderEdgesMaxSiblings()}
     * for the {@code BaseController} explosion case the cap
     * exists to neutralise. {@code 5} by default.
     *
     * @return the headerEdgesMaxSiblings property
     */
    @Input
    public abstract Property<Integer> getHeaderEdgesMaxSiblings();

    /**
     * Issue&nbsp;#132 — globs (FQN patterns) for types whose
     * header-edge contributions are ignored. Optional — when
     * unset the core config builder's default list applies, which
     * mutes JDK / Spring / JUnit / Mockito / Kotlin / Lombok
     * stdlib noise. See
     * {@link AffectedTestsExtension#getHeaderEdgesIgnore()} for
     * extension vs replace semantics.
     *
     * @return the headerEdgesIgnore list property
     */
    @Input
    @org.gradle.api.tasks.Optional
    public abstract ListProperty<String> getHeaderEdgesIgnore();

    /**
     * Issue&nbsp;#133 — effect of a Spring application class change.
     * Optional; the core default ({@code full_suite}) applies when unset.
     *
     * @return the onApplicationClassChanged property
     */
    @Input
    @org.gradle.api.tasks.Optional
    public abstract Property<String> getOnApplicationClassChanged();

    /**
     * Issue&nbsp;#133 — effect of a Spring configuration class change.
     * Optional; the core default ({@code full_suite}) applies
     * when unset.
     *
     * @return the onConfigurationClassChanged property
     */
    @Input
    @org.gradle.api.tasks.Optional
    public abstract Property<String> getOnConfigurationClassChanged();

    /**
     * Issue&nbsp;#133 — annotations marking a Spring application class.
     * Optional; an empty list keeps the core default.
     *
     * @return the applicationAnnotations list property
     */
    @Input
    @org.gradle.api.tasks.Optional
    public abstract ListProperty<String> getApplicationAnnotations();

    /**
     * Issue&nbsp;#133 — annotations marking a Spring configuration class.
     * Optional; an empty list keeps the core default.
     *
     * @return the configurationAnnotations list property
     */
    @Input
    @org.gradle.api.tasks.Optional
    public abstract ListProperty<String> getConfigurationAnnotations();

    /**
     * Issue&nbsp;#133 — globs over test FQNs that identify integration
     * tests. Optional; an empty list keeps the core default.
     *
     * @return the integrationTestPatterns list property
     */
    @Input
    @org.gradle.api.tasks.Optional
    public abstract ListProperty<String> getIntegrationTestPatterns();

    /**
     * Suffixes used by the naming strategy to find test classes.
     * Default: {@code ["Test", "IT", "ITTest", "IntegrationTest"]}.
     *
     * @return the test suffixes list property
     */
    @Input
    public abstract ListProperty<String> getTestSuffixes();

    /**
     * Production source directories relative to each module root.
     * Default: {@code ["src/main/java"]}.
     *
     * @return the source dirs list property
     */
    @Input
    public abstract ListProperty<String> getSourceDirs();

    /**
     * Test source directories relative to each module root.
     * Default: {@code ["src/test/java"]}.
     *
     * @return the test dirs list property
     */
    @Input
    public abstract ListProperty<String> getTestDirs();

    /**
     * Names of the Gradle test tasks the dispatch path may invoke.
     * Default: {@code ["test"]}. See
     * {@link AffectedTestsExtension#getTestTaskNames} for the
     * routing semantics.
     *
     * @return the test task names list property
     */
    @Input
    public abstract ListProperty<String> getTestTaskNames();

    /**
     * Glob patterns for files that must never influence test selection.
     * Optional — when unset, the core config's default list applies.
     *
     * @return the ignore paths list property
     */
    @Input
    @org.gradle.api.tasks.Optional
    public abstract ListProperty<String> getIgnorePaths();

    /**
     * Test source directories (e.g. {@code "api-test/src/test/java"})
     * whose contents the plugin must not dispatch via the
     * {@code affectedTest} task.
     *
     * @return the out-of-scope test dirs list property
     */
    @Input
    @org.gradle.api.tasks.Optional
    public abstract ListProperty<String> getOutOfScopeTestDirs();

    /**
     * Production source directories the plugin must treat as
     * out-of-scope.
     *
     * @return the out-of-scope source dirs list property
     */
    @Input
    @org.gradle.api.tasks.Optional
    public abstract ListProperty<String> getOutOfScopeSourceDirs();

    /**
     * Whether to include tests for implementations of changed interfaces/base classes.
     * Default: {@code true}.
     *
     * @return the include implementation tests property
     */
    @Input
    public abstract Property<Boolean> getIncludeImplementationTests();

    /**
     * Suffixes/prefixes for finding implementation classes.
     * Default: {@code ["Impl", "Default"]}.
     *
     * @return the implementation naming list property
     */
    @Input
    public abstract ListProperty<String> getImplementationNaming();

    /**
     * Execution profile name — one of {@code "auto"}, {@code "local"},
     * {@code "ci"}, {@code "strict"}. Unset resolves to {@code "auto"}
     * in the core config, which detects CI from common env vars.
     *
     * @return the mode property
     */
    @Input
    @org.gradle.api.tasks.Optional
    public abstract Property<String> getMode();

    /** @return the on-empty-diff situation action property */
    @Input
    @org.gradle.api.tasks.Optional
    public abstract Property<String> getOnEmptyDiff();

    /** @return the on-all-files-ignored situation action property */
    @Input
    @org.gradle.api.tasks.Optional
    public abstract Property<String> getOnAllFilesIgnored();

    /** @return the on-all-files-out-of-scope situation action property */
    @Input
    @org.gradle.api.tasks.Optional
    public abstract Property<String> getOnAllFilesOutOfScope();

    /** @return the on-unmapped-file situation action property */
    @Input
    @org.gradle.api.tasks.Optional
    public abstract Property<String> getOnUnmappedFile();

    /** @return the on-discovery-empty situation action property */
    @Input
    @org.gradle.api.tasks.Optional
    public abstract Property<String> getOnDiscoveryEmpty();

    /**
     * Action to take when discovery ran but one or more scanned Java files
     * failed to parse (see {@link Situation#DISCOVERY_INCOMPLETE}). One of
     * {@code "selected"}, {@code "full_suite"}, {@code "skipped"}. Unset
     * falls through to the {@link Mode} default (CI and STRICT escalate
     * to {@code full_suite}; LOCAL keeps the partial selection).
     *
     * @return the on-discovery-incomplete property
     */
    @Input
    @org.gradle.api.tasks.Optional
    public abstract Property<String> getOnDiscoveryIncomplete();

    /**
     * Wall-clock timeout (in seconds) for the nested {@code ./gradlew}
     * invocation that runs the affected / full test suite. {@code 0}
     * disables the timeout (pre-v1.9.22 default: wait indefinitely).
     * Positive values deadline the child: the task destroys the
     * process tree after the interval and fails the build.
     *
     * <p>Kept {@link org.gradle.api.tasks.Optional @Optional} so that
     * zero-config callers skip the timeout entirely — opting in is
     * explicit. Must be {@code >= 0}; the core config builder rejects
     * negative values at build-config time.
     *
     * @return the gradlew timeout property in seconds
     */
    @Input
    @org.gradle.api.tasks.Optional
    public abstract Property<Long> getGradlewTimeoutSeconds();

    /**
     * When {@code true}, the task prints the full decision trace
     * (buckets, situation, action, action source) and exits without
     * running any tests. Used by operators to answer "why did this MR
     * land on that outcome?" without having to enable debug logs.
     *
     * <p>Marked {@link Internal @Internal} rather than {@link Input @Input}
     * because flipping the explain flag must not invalidate a cached
     * execution — it changes only the lifecycle logging, never the set
     * of tests Gradle would actually run.
     *
     * @return the explain flag property
     */
    @Internal
    @Option(option = "explain",
            description = "Print the decision trace (buckets, situation, action, source) "
                    + "and exit without running tests.")
    public abstract Property<Boolean> getExplain();

    /**
     * Format for the {@code --explain} trace. {@code "text"} (the
     * default) produces the human-readable line-oriented trace every
     * adopter has been consuming since v2; {@code "json"} produces
     * a compact single-line JSON object with the same fields, suitable
     * for dashboard / telemetry pipelines that previously had to
     * regex-parse the text trace and broke every time the trace
     * shape evolved (issue #53).
     *
     * <p>{@link Internal @Internal} for the same reason as
     * {@link #getExplain}: format selection only changes lifecycle
     * logging, never the set of tests Gradle would run.
     *
     * @return the explain format property
     */
    @Internal
    @Option(option = "explain-format",
            description = "Output format for --explain. One of: 'text' (default, "
                    + "human-readable) or 'json' (compact JSON object for dashboards "
                    + "and telemetry).")
    public abstract Property<String> getExplainFormat();

    /**
     * Map of subproject directory (relative to the root project, empty string
     * for the root project itself) to the Gradle path of that subproject
     * (e.g. {@code ":services:payment"}). Populated automatically by the plugin
     * and used to group affected test FQNs by their owning module.
     *
     * @return the subproject dirs map property
     */
    @Internal
    public abstract MapProperty<String, String> getSubprojectPaths();

    /**
     * The root project directory (resolved at configuration time).
     *
     * @return the root dir property
     */
    @Internal
    public abstract DirectoryProperty getRootDir();

    /**
     * Injected by Gradle for executing the test subprocess.
     *
     * @return the exec operations service
     */
    @Inject
    protected abstract ExecOperations getExecOperations();

    /**
     * Detects affected tests and executes them via a Gradle subprocess.
     */
    @TaskAction
    public void runAffectedTests() {
        Path projectDir = getRootDir().get().getAsFile().toPath();

        AffectedTestsConfig config = buildConfig();

        AffectedTestsEngine engine = new AffectedTestsEngine(config, projectDir);
        AffectedTestsResult result = engine.run();

        // Loud warning before the explain/dispatch fork: LOCAL-mode's
        // default on DISCOVERY_INCOMPLETE is SELECTED, which silently
        // accepts a partial selection when the discovery parser hit an
        // unparseable Java file. On a workstation that's a conscious
        // trade-off (dev iterates on WIP tests, wants fast feedback),
        // but unless the operator knows about it, a green "SELECTED N
        // tests" summary reads as "we ran the affected tests" — not
        // as "we ran what the parser could see, which may not be all
        // of them". We emit WARN so it's visible in both the IDE and
        // CI logs without extra flags, and we do it on the --explain
        // path too so the diagnostic mode surfaces the same risk the
        // dispatch mode does.
        warnIfLocalDiscoveryIncompleteSelected(config, result);

        boolean explain = getExplain().getOrElse(false);
        if (explain) {
            // {@code --explain} is a diagnostic mode: we print the trace and
            // return without touching the executor so operators can re-run
            // as many times as they need without waiting for the suite.
            // Every line goes through {@code lifecycle()} so the trace is
            // visible by default (no {@code --info} gymnastics).
            //
            // Compute the module grouping here (not inside
            // renderExplainTrace) because the grouping needs
            // instance-level state — {@link #getSubprojectPaths()} and
            // the {@code projectDir} Path — which the pure-function
            // renderer deliberately doesn't see. Empty map when
            // there's no selection to split by module, so the renderer
            // can simply skip the "Modules:" block rather than print
            // an empty one.
            Map<String, List<String>> moduleGroupsForExplain = Map.of();
            if (result.action() == Action.SELECTED && !result.testClassFqns().isEmpty()) {
                // groupFqnsByModule returns keys shaped like the
                // owning project path (``, `:api`, `:application`).
                // The dispatch path then appends `:test` to produce
                // the real `:module:test` task path before invoking
                // the nested gradle. Mirror that transformation here
                // so the --explain preview names the EXACT tasks
                // that would run in a non-explain dispatch — anything
                // less defeats the point of the diagnostic.
                moduleGroupsForExplain = groupFqnsByTaskKey(
                        projectDir, result.testClassFqns(), result.testFqnToPath(),
                        config.testTaskNames());
            }
            String format = resolveExplainFormat(getExplainFormat().getOrNull());
            if ("json".equals(format)) {
                // Single line so dashboards / telemetry pipelines can
                // tail-grep the lifecycle stream and feed each line
                // directly to a JSON parser without multi-line
                // assembly. Routed through lifecycle() so it shows up
                // in the same default-visible stream the text trace
                // uses — operators don't have to flip --info to see
                // it.
                getLogger().lifecycle(
                        ExplainRenderer.renderExplainJson(config, result, moduleGroupsForExplain));
            } else {
                for (String line : ExplainRenderer.renderExplainTrace(config, result, moduleGroupsForExplain)) {
                    getLogger().lifecycle(line);
                }
            }
            return;
        }

        // The summary line is the single place the task names the
        // outcome (SELECTED / FULL_SUITE / SKIPPED), the situation that
        // produced it, and the reason phrase. Downstream lines must not
        // repeat any of those fields or CI logs drift into contradictory
        // duplicate phrasing. We hand the logger a format string + args
        // pair instead of a pre-formatted string so any future phrase
        // containing `{` or `}` characters (Liquibase file names,
        // JSONpath expressions) renders literally rather than silently
        // disappearing into the placeholder parser.
        LogLine summary = renderSummary(result);
        getLogger().lifecycle(summary.format(), summary.args());

        // Skipped results return here without touching the executor.
        // Intentionally no follow-up line — the summary already carried
        // the {@code SKIPPED (SITUATION)} prefix and the reason phrase,
        // so a separate "Skipping test execution (…)" log would only
        // duplicate what the operator already read.
        if (result.skipped()) {
            return;
        }

        if (result.testClassFqns().isEmpty() && !result.runAll()) {
            // Defensive fallthrough: the engine should have already
            // routed this into {@code SKIPPED} via
            // {@link AffectedTestsEngine.Situation#DISCOVERY_EMPTY},
            // but we keep the guard so a future regression surfaces as
            // a log line instead of a silent no-op.
            return;
        }

        executeTests(projectDir,
                result.testClassFqns(),
                result.testFqnToPath(),
                result.runAll(),
                config.gradlewTimeoutSeconds(),
                config.testTaskNames());
    }

    /**
     * Assembles the immutable core config from the task's Gradle
     * properties. All situation/mode knobs are optional at this layer;
     * the core builder handles precedence via the v2 two-tier ladder
     * (explicit {@code onXxx} > mode default).
     */
    private AffectedTestsConfig buildConfig() {
        AffectedTestsConfig.Builder builder = AffectedTestsConfig.builder()
                .baseRef(getBaseRef().get())
                .includeUncommitted(getIncludeUncommitted().get())
                .includeStaged(getIncludeStaged().get())
                .strategies(new LinkedHashSet<>(getStrategies().get()))
                .transitiveDepth(getTransitiveDepth().get())
                .testSuffixes(getTestSuffixes().get())
                .sourceDirs(getSourceDirs().get())
                .testDirs(getTestDirs().get())
                .testTaskNames(getTestTaskNames().get())
                .includeImplementationTests(getIncludeImplementationTests().get())
                .implementationNaming(getImplementationNaming().get())
                .parallelDiscovery(getParallelDiscovery().getOrElse(true))
                .kotlinEnabled(getKotlinEnabled().getOrElse(true))
                .headerEdgesEnabled(getHeaderEdgesEnabled().getOrElse(true))
                .headerEdgesDepth(getHeaderEdgesDepth().getOrElse(1))
                .headerEdgesMaxSiblings(getHeaderEdgesMaxSiblings().getOrElse(5));

        // Issue #132 — pass the per-category opt-out and ignore-glob
        // list through ONLY when the adopter set them. An unset
        // property must NOT replace the builder's default list with
        // an empty one, matching the existing {@code ignorePaths}
        // pattern below: explicit empty list means "wipe defaults",
        // unset means "keep defaults".
        // Issue #132 — treat `[]` consistently across both knobs: an
        // empty list means "no override, use defaults". headerEdgesIgnore
        // ships with 16 framework-noise globs we don't want a stray
        // `headerEdgesIgnore = []` in build.gradle to silently wipe; the
        // documented contract is "extend not replace", so an empty list
        // here matches the headerEdgesExclude semantics directly above.
        if (getHeaderEdgesExclude().isPresent()
                && !getHeaderEdgesExclude().get().isEmpty()) {
            builder.headerEdgesExclude(new java.util.LinkedHashSet<>(getHeaderEdgesExclude().get()));
        }
        if (getHeaderEdgesIgnore().isPresent()
                && !getHeaderEdgesIgnore().get().isEmpty()) {
            builder.headerEdgesIgnore(getHeaderEdgesIgnore().get());
        }

        if (getOnApplicationClassChanged().isPresent()) {
            builder.onApplicationClassChanged(parseSpringEscalationEffect(
                    getOnApplicationClassChanged().get(), "onApplicationClassChanged"));
        }
        if (getOnConfigurationClassChanged().isPresent()) {
            builder.onConfigurationClassChanged(parseSpringEscalationEffect(
                    getOnConfigurationClassChanged().get(), "onConfigurationClassChanged"));
        }
        if (getApplicationAnnotations().isPresent() && !getApplicationAnnotations().get().isEmpty()) {
            builder.applicationAnnotations(getApplicationAnnotations().get());
        }
        if (getConfigurationAnnotations().isPresent() && !getConfigurationAnnotations().get().isEmpty()) {
            builder.configurationAnnotations(getConfigurationAnnotations().get());
        }
        if (getIntegrationTestPatterns().isPresent() && !getIntegrationTestPatterns().get().isEmpty()) {
            builder.integrationTestPatterns(getIntegrationTestPatterns().get());
        }

        if (getIgnorePaths().isPresent() && !getIgnorePaths().get().isEmpty()) {
            builder.ignorePaths(getIgnorePaths().get());
        }
        if (getOutOfScopeTestDirs().isPresent() && !getOutOfScopeTestDirs().get().isEmpty()) {
            builder.outOfScopeTestDirs(getOutOfScopeTestDirs().get());
        }
        if (getOutOfScopeSourceDirs().isPresent() && !getOutOfScopeSourceDirs().get().isEmpty()) {
            builder.outOfScopeSourceDirs(getOutOfScopeSourceDirs().get());
        }
        if (getMode().isPresent()) {
            builder.mode(parseMode(getMode().get()));
        }
        if (getOnEmptyDiff().isPresent()) {
            builder.onEmptyDiff(parseAction(getOnEmptyDiff().get(), "onEmptyDiff"));
        }
        if (getOnAllFilesIgnored().isPresent()) {
            builder.onAllFilesIgnored(parseAction(getOnAllFilesIgnored().get(), "onAllFilesIgnored"));
        }
        if (getOnAllFilesOutOfScope().isPresent()) {
            builder.onAllFilesOutOfScope(parseAction(getOnAllFilesOutOfScope().get(), "onAllFilesOutOfScope"));
        }
        if (getOnUnmappedFile().isPresent()) {
            builder.onUnmappedFile(parseAction(getOnUnmappedFile().get(), "onUnmappedFile"));
        }
        if (getOnDiscoveryEmpty().isPresent()) {
            builder.onDiscoveryEmpty(parseAction(getOnDiscoveryEmpty().get(), "onDiscoveryEmpty"));
        }
        if (getOnDiscoveryIncomplete().isPresent()) {
            builder.onDiscoveryIncomplete(parseAction(getOnDiscoveryIncomplete().get(), "onDiscoveryIncomplete"));
        }
        if (getGradlewTimeoutSeconds().isPresent()) {
            builder.gradlewTimeoutSeconds(getGradlewTimeoutSeconds().get());
        }
        return builder.build();
    }

    // Package-private so AffectedTestTaskLocaleTest can lock in the
    // Locale.ROOT contract — the Turkish-locale failure this guards
    // against is not reachable from any Gradle-level test shape, so
    // direct unit coverage is the only line of defence.
    static Mode parseMode(String raw) {
        try {
            // Locale.ROOT is mandatory here: Turkish-locale JVMs turn
            // "ci".toUpperCase() into "Cİ" (U+0130) and the enum lookup
            // then fails with a misleading "Unknown mode 'ci'" error
            // even though the spelling is literally in the valid list.
            return Mode.valueOf(raw.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            // Mention the AUTO fallback explicitly: the most common
            // cause of a bad value here is a CI template that forgot
            // to scrub an unset variable, and the operator needs to
            // know they can just leave the -P off (or pass an empty
            // value — see the plugin's convention wiring) to get the
            // environment-aware default.
            //
            // We list the actual trigger set (mirror
            // AffectedTestsConfig.Builder.detectMode) rather than
            // just "CI=true" because a Jenkins or Azure Pipelines
            // operator reading a "CI=true is exported" hint on
            // their own runner would wrongly conclude AUTO falls
            // back to LOCAL — JENKINS_HOME / TF_BUILD flip it to CI
            // without CI=true ever being set.
            throw new GradleException("Unknown affectedTests.mode '" + raw
                    + "'. Expected one of: auto, local, ci, strict "
                    + "(omit the value or leave -PaffectedTestsMode unset to keep "
                    + "the AUTO default, which picks CI on recognised runners — "
                    + "CI=true, GITHUB_ACTIONS, GITLAB_CI, JENKINS_HOME, CIRCLECI, "
                    + "TRAVIS, BUILDKITE, TF_BUILD).", e);
        }
    }

    static SpringEscalationEffect parseSpringEscalationEffect(String raw, String property) {
        try {
            return SpringEscalationEffect.parse(raw, property);
        } catch (IllegalArgumentException e) {
            throw new GradleException(e.getMessage(), e);
        }
    }

    static Action parseAction(String raw, String property) {
        try {
            return Action.valueOf(raw.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            throw new GradleException("Unknown " + property + " action '" + raw
                    + "'. Expected one of: selected, full_suite, skipped.", e);
        }
    }

    private void executeTests(Path projectDir,
                              Set<String> testFqns,
                              Map<String, Path> fqnToPath,
                              boolean runAll,
                              long gradlewTimeoutSeconds,
                              List<String> testTaskNames) {
        String gradleCommand = resolveGradleCommand(projectDir);

        List<String> args = new ArrayList<>();
        args.add(gradleCommand);

        // The previous `runAll || testFqns.isEmpty()` disjunct was stale:
        // the guard in runAffectedTests above already returned when the set
        // was empty and runAll was false, so by the time we reach this branch
        // testFqns.isEmpty() can only be true under runAll.
        if (runAll) {
            // Reason already printed by renderSummary in the caller; keeping
            // it out of this line prevents the "log prints the same phrase
            // twice" grep collision on the "Running ALL tests" marker.
            getLogger().lifecycle("Running ALL tests.");
            args.add("test");
        } else {
            // Group FQNs by owning subproject AND owning test task
            // (issue #48), then emit one nested ":moduleA:test --tests x
            // :moduleA:integrationTest --tests y" invocation per
            // (module × task) pair so Gradle's --tests filters don't
            // spill across modules or across source sets (where they'd
            // fail any task that doesn't happen to contain the FQN).
            Map<String, List<String>> grouped = groupFqnsByTaskKey(
                    projectDir, testFqns, fqnToPath, testTaskNames);

            // Validate every discovered FQN up front so the header,
            // per-module preview, and argv-append stay arithmetically
            // consistent. Splitting validation from dispatch also
            // means a module whose entire discovered set is malformed
            // (vanishingly unlikely in practice, but possible from a
            // buggy custom strategy) is dropped cleanly instead of
            // silently falling through to "run the whole module's
            // test suite" once the bare `taskPath` is appended to the
            // argv with no `--tests` filter.
            Map<String, List<String>> validatedGroups = new LinkedHashMap<>(grouped.size());
            int totalValid = 0;
            for (Map.Entry<String, List<String>> entry : grouped.entrySet()) {
                String taskPath = entry.getKey();
                List<String> valid = new ArrayList<>(entry.getValue().size());
                for (String fqn : entry.getValue()) {
                    if (!isValidFqn(fqn)) {
                        // Defence in depth against a compromised source
                        // tree sneaking shell-like tokens into a --tests
                        // argument. The FQN cannot correspond to a real
                        // JVM test class, so dropping it is lossless.
                        // Sanitise before logging — this is the exact
                        // input shape an attacker-planted filename
                        // containing a newline or ANSI escape would land
                        // in, and WARN is rendered in CI by default.
                        getLogger().warn(
                                "Affected Tests: skipping malformed test FQN '{}' for task {} — "
                                        + "not a Java-shaped identifier, cannot correspond to a "
                                        + "real test class.",
                                LogSanitizer.sanitize(fqn), taskPath);
                        continue;
                    }
                    valid.add(fqn);
                }
                if (!valid.isEmpty()) {
                    validatedGroups.put(taskPath, valid);
                    totalValid += valid.size();
                }
            }

            int skipped = testFqns.size() - totalValid;

            // Belt-and-braces: a dispatch with zero surviving FQNs
            // across ALL modules would otherwise produce an argv of
            // `[gradlew, -x, compileJava]` with no task specified —
            // Gradle's behavior there (fail vs. default-task) is
            // environment-dependent and definitely not the safety
            // posture `runAll` promises. If we get here the WARN logs
            // above already explain which FQNs were dropped; a hard
            // fail surfaces the mis-discovery instead of silently
            // running nothing.
            if (validatedGroups.isEmpty()) {
                throw new GradleException(
                        "Affected Tests: every discovered FQN (" + testFqns.size()
                                + ") was malformed and skipped — refusing to dispatch a taskless "
                                + "Gradle invocation. See WARN logs above for the rejected FQNs.");
            }

            String skippedSuffix = skipped == 0
                    ? ""
                    : " (" + skipped + (skipped == 1 ? " malformed FQN skipped" : " malformed FQNs skipped")
                            + " — see WARN above)";
            getLogger().lifecycle("Running {} affected test classes across {} module(s):{}",
                    totalValid, validatedGroups.size(), skippedSuffix);

            // Dispatch-side emission. Lifecycle per module is bounded
            // by ExplainRenderer.LIFECYCLE_FQN_PREVIEW_LIMIT; the full list stays at
            // info level (see that constant's Javadoc for why).
            for (Map.Entry<String, List<String>> entry : validatedGroups.entrySet()) {
                String taskPath = entry.getKey();
                List<String> validFqns = entry.getValue();

                args.add(taskPath);
                for (String fqn : validFqns) {
                    args.add("--tests");
                    args.add(fqn);
                }

                renderLifecycleDispatchPreview(taskPath, validFqns)
                        .forEach(getLogger()::lifecycle);
                for (String fqn : validFqns) {
                    getLogger().info("  {} -> {}", taskPath, fqn);
                }
            }
        }

        // Skip recompiling production code — testClasses (declared as a task
        // dependency by the plugin) has already been built as part of this
        // outer Gradle invocation, so the class files the nested process needs
        // are on disk. We deliberately do NOT pass -x compileTestJava: on a
        // clean checkout the test classes wouldn't exist yet, and Gradle would
        // fail with "No tests found". Letting compileTestJava run is cheap and
        // correct on all checkouts.
        args.add("-x");
        args.add("compileJava");

        int exitCode = (gradlewTimeoutSeconds > 0)
                ? runWithTimeout(args, projectDir, gradlewTimeoutSeconds)
                : runWithoutTimeout(args, projectDir);

        if (exitCode != 0) {
            throw new GradleException("Test execution failed with exit code " + exitCode);
        }
    }

    /**
     * Pre-v1.9.22 dispatch path: hand the argv to Gradle's
     * {@link ExecOperations} and wait for the child to finish with no
     * deadline. Kept as the default because {@link ExecOperations}
     * integrates with the outer Gradle build's log capture and build-
     * scan infrastructure in ways {@link ProcessBuilder} cannot match
     * from a plugin.
     */
    private int runWithoutTimeout(List<String> args, Path projectDir) {
        ExecResult execResult = getExecOperations().exec(spec -> {
            spec.commandLine(args);
            spec.workingDir(projectDir.toFile());
            spec.setIgnoreExitValue(true);
        });
        return execResult.getExitValue();
    }

    /**
     * Watchdog dispatch path used when
     * {@code affectedTests.gradlewTimeoutSeconds} is set to a positive
     * value. Spawns the child via {@link ProcessBuilder} (so we can
     * hold a {@link Process} handle and call {@link Process#destroyForcibly()}),
     * {@code inheritIO()}'s stdin/stdout/stderr so the user still sees
     * the nested Gradle output in real time, and enforces a wall-clock
     * deadline.
     *
     * <p>Termination ladder on timeout:
     * <ol>
     *   <li>{@link Process#destroy()} — polite SIGTERM; most JVMs react
     *       to this within a second or two, which gives the test
     *       runner a chance to flush coverage reports / screenshots
     *       instead of leaving them half-written.</li>
     *   <li>Wait {@value #TIMEOUT_GRACEFUL_SHUTDOWN_SECONDS}s for the
     *       polite stop to land.</li>
     *   <li>Fall back to {@link Process#destroyForcibly()} — SIGKILL —
     *       so a child that swallowed the SIGTERM cannot keep holding
     *       the CI worker hostage.</li>
     *   <li>Give the kernel another
     *       {@value #TIMEOUT_FORCIBLE_SHUTDOWN_SECONDS}s to reap the
     *       process and fail the build either way.</li>
     * </ol>
     *
     * <p>Process-tree semantics: {@code ./gradlew} almost always
     * connects to a shared Gradle daemon JVM, so the wrapper process
     * is the parent of the daemon only transiently; the test JVM
     * that's actually hung lives as a grandchild (shared daemon) or
     * a sibling (daemon reused across invocations). Killing only the
     * wrapper would therefore leave the hung workload running and
     * defeat the whole point of this knob. {@link #shutdownChild}
     * snapshots {@link ProcessHandle#descendants()} before the first
     * signal and {@code destroyForcibly}-es every still-live
     * descendant on the forcible leg. Operators who want a true
     * "no grace period, no daemon reuse" deadline can pass
     * {@code --no-daemon} at the outer build level.
     *
     * <p>Interrupt handling: if the outer Gradle build is cancelled
     * (Ctrl-C, Gradle daemon shutdown), the watchdog propagates the
     * cancellation by {@code destroyForcibly}-ing the wrapper and
     * every snapshotted descendant, then re-asserts the interrupt
     * on the caller thread.
     */
    // Package-private so AffectedTestTaskTimeoutTest can drive the
    // watchdog directly against a controllable child process. The
    // outer `executeTests` caller is still the only production call
    // site; exposing at package level is the smallest surface that
    // lets the regression test pin the kill-ladder behaviour without
    // rebuilding a DefaultTask harness.
    int runWithTimeout(List<String> args, Path projectDir, long timeoutSeconds) {
        ProcessBuilder pb = new ProcessBuilder(args);
        pb.directory(projectDir.toFile());
        // Inherit stdin/stdout/stderr so the child's output (Gradle's
        // test task output, test report progress, etc.) streams to
        // the operator's terminal exactly as it did on the
        // ExecOperations path. We trade build-scan stream capture
        // for the ability to kill the child on timeout; opting in to
        // the timeout is opting in to that trade.
        pb.inheritIO();
        Process process;
        try {
            process = pb.start();
        } catch (java.io.IOException e) {
            throw new GradleException(
                    "Affected Tests: failed to spawn nested Gradle invocation for timeout dispatch: "
                            + LogSanitizer.sanitize(e.getMessage()),
                    e);
        }
        try {
            boolean finished = process.waitFor(timeoutSeconds, java.util.concurrent.TimeUnit.SECONDS);
            if (finished) {
                return process.exitValue();
            }
            getLogger().error(
                    "Affected Tests: nested Gradle invocation exceeded configured timeout of {}s; "
                            + "terminating the child process tree.",
                    timeoutSeconds);
            shutdownChild(process);
            throw new GradleException(
                    "Affected Tests: nested Gradle invocation exceeded the configured timeout of "
                            + timeoutSeconds + "s (affectedTests.gradlewTimeoutSeconds). "
                            + "The child process has been terminated. Raise the timeout or "
                            + "investigate a hung test — see the output above for progress.");
        } catch (InterruptedException e) {
            // Outer build was cancelled or the daemon is shutting down.
            // Kill the whole tree immediately so we do not leave
            // orphaned Gradle daemons / test JVMs on the runner, then
            // re-assert the interrupt so Gradle's own shutdown path
            // can continue. Snapshotting descendants before
            // destroyForcibly on the wrapper mirrors shutdownChild —
            // once the wrapper exits, re-parented daemons become
            // unreachable from process.descendants().
            List<ProcessHandle> descendants = process.descendants()
                    .collect(Collectors.toList());
            process.destroyForcibly();
            for (ProcessHandle child : descendants) {
                if (child.isAlive()) {
                    child.destroyForcibly();
                }
            }
            Thread.currentThread().interrupt();
            throw new GradleException(
                    "Affected Tests: nested Gradle invocation interrupted before completion.", e);
        }
    }

    private static final int TIMEOUT_GRACEFUL_SHUTDOWN_SECONDS = 10;
    private static final int TIMEOUT_FORCIBLE_SHUTDOWN_SECONDS = 5;

    /**
     * Shuts down the child process tree: sends {@link Process#destroy()}
     * to the wrapper first, waits for a grace period, then escalates
     * to {@link Process#destroyForcibly()} on the wrapper and every
     * still-live descendant.
     *
     * <p>Killing only the wrapper is not enough because
     * {@code ./gradlew} connects to a shared Gradle daemon JVM that
     * outlives the wrapper. On the timeout path the daemon is running
     * a test JVM — that's the actually-hung process that kept the
     * runner busy — and if we only reap the wrapper the daemon / test
     * JVM keep holding the runner hostage, which defeats the entire
     * point of the watchdog. We therefore snapshot
     * {@link ProcessHandle#descendants()} before the first signal
     * (so any daemon / test-JVM grandchildren are captured while
     * still reachable via the wrapper's process tree) and
     * {@code destroyForcibly} each descendant on the forcible leg.
     *
     * <p>The graceful leg still targets only the wrapper so SIGTERM-
     * aware test runners get their normal shutdown hook window to
     * flush coverage reports. Descendants are then reaped
     * {@code destroyForcibly} regardless of whether the wrapper
     * exited gracefully or had to be SIGKILLed, because a SIGTERM-
     * responsive wrapper (plain {@code sh}, most test runners)
     * exits on its own but leaves its children re-parented to
     * pid 1 — those grandchildren are the real hung workload and
     * would keep holding the CI worker hostage otherwise. Operators
     * who need "hard cutoff, no grace" semantics can still run the
     * outer build with {@code --no-daemon}, which re-parents the
     * test JVM as a direct child of the wrapper and makes the polite
     * leg already effective against the daemon too.
     */
    private void shutdownChild(Process process) {
        // Snapshot the descendant tree before we signal — once the
        // wrapper exits the grandchildren may re-parent to pid 1 and
        // {@link ProcessHandle#descendants()} on the wrapper will
        // return empty, leaving orphaned Gradle daemons alive.
        List<ProcessHandle> descendants = process.descendants()
                .collect(Collectors.toList());
        process.destroy();
        try {
            if (!process.waitFor(TIMEOUT_GRACEFUL_SHUTDOWN_SECONDS,
                    java.util.concurrent.TimeUnit.SECONDS)) {
                process.destroyForcibly();
                // Best-effort wait — if SIGKILL itself does not reap
                // the child within this window something is deeply
                // wrong with the host, but we still want to return
                // to the caller so the build can fail cleanly rather
                // than hang here forever.
                process.waitFor(TIMEOUT_FORCIBLE_SHUTDOWN_SECONDS,
                        java.util.concurrent.TimeUnit.SECONDS);
            }
            // Reap any still-live descendants regardless of whether
            // the wrapper exited gracefully or had to be SIGKILLed.
            // A SIGTERM-responsive wrapper (plain `sh`, most test
            // runners) exits on destroy() but leaves its children
            // (daemon / test JVM) re-parented to pid 1 — those
            // grandchildren are the real hung workload and would
            // keep holding the CI worker hostage if we returned
            // here without reaping them.
            for (ProcessHandle child : descendants) {
                if (child.isAlive()) {
                    child.destroyForcibly();
                }
            }
        } catch (InterruptedException e) {
            process.destroyForcibly();
            for (ProcessHandle child : descendants) {
                if (child.isAlive()) {
                    child.destroyForcibly();
                }
            }
            Thread.currentThread().interrupt();
        }
    }

    /**
     * Picks the Gradle test task name that owns the given test file,
     * by Gradle's source-set convention {@code src/<taskName>/java}
     * (or {@code src/<taskName>/kotlin} / {@code src/<taskName>/groovy}
     * — same name segment, different language root). Walks the
     * configured task-name list in order so adopters can express a
     * priority for ambiguous shapes (an integration test under
     * {@code src/integrationTest/java} that also matches a
     * less-specific generic task name resolves to the more specific
     * entry as long as it's listed first).
     *
     * <p>Falls back to the first entry in {@code testTaskNames}
     * (which defaults to {@code "test"}) when no source-set segment
     * matches — same conservative posture {@link #resolveOwningModule}
     * takes when subproject resolution fails. Never returns
     * {@code null}; the caller's contract is "this FQN goes to
     * <em>some</em> task" so a quiet routing failure would be a
     * regression of the kind v2.2.1 was raised to surface.
     *
     * <p>Package-private so {@code AffectedTestTaskTaskRoutingTest}
     * can pin both the segment-matching path and the fallback path
     * without spinning up a Gradle test runtime.
     */
    static String resolveTaskNameForFile(Path file, List<String> testTaskNames) {
        // Defensive: builder validation rejects empty / null lists,
        // but unit tests drive the helper directly with arbitrary
        // arguments. Returning "test" matches the documented default
        // and keeps the helper safe to call in any test fixture.
        if (testTaskNames == null || testTaskNames.isEmpty()) {
            return "test";
        }
        if (file == null) {
            return testTaskNames.get(0);
        }
        String normalized = file.toString().replace(File.separatorChar, '/');
        for (String taskName : testTaskNames) {
            // The segment we're looking for is `/src/<taskName>/`
            // — strict on both delimiters so a longer name like
            // `integrationTestPart` doesn't false-match a shorter
            // configured `integrationTest` (or vice versa). The
            // alternative — a substring search — would silently
            // route an `integrationTestPart` test to the
            // `integrationTest` task on some adopters' source-set
            // layouts, which is exactly the silent mis-route #48
            // is meant to prevent.
            String marker = "/src/" + taskName + "/";
            if (normalized.contains(marker)) {
                return taskName;
            }
        }
        return testTaskNames.get(0);
    }

    /**
     * Groups discovered test FQNs by the Gradle path of the subproject that
     * owns each test file. Tests under the root project fall under the
     * empty-string key and get dispatched to the root {@code test} task.
     *
     * <p>If no matching subproject is found for an FQN (e.g. the project
     * structure changed since configuration time), the FQN is routed to the
     * root project as a best-effort fallback.
     */
    private Map<String, List<String>> groupFqnsByModule(Path projectDir,
                                                       Set<String> testFqns,
                                                       Map<String, Path> fqnToPath) {
        Map<String, String> subprojectPaths = getSubprojectPaths().getOrElse(Map.of());

        // Sort entries by descending dir-length so that deeper subprojects
        // (e.g. "services/payment") win over their parents ("services").
        List<Map.Entry<String, String>> orderedEntries = new ArrayList<>(subprojectPaths.entrySet());
        orderedEntries.sort((a, b) -> Integer.compare(b.getKey().length(), a.getKey().length()));

        Map<String, List<String>> grouped = new LinkedHashMap<>();
        for (String fqn : testFqns) {
            Path file = fqnToPath.get(fqn);
            String moduleGradlePath = resolveOwningModule(projectDir, file, orderedEntries);
            grouped.computeIfAbsent(moduleGradlePath, k -> new ArrayList<>()).add(fqn);
        }
        return grouped;
    }

    /**
     * Per-task-key grouping introduced by #48: runs
     * {@link #groupFqnsByModule} to find each FQN's owning module,
     * then post-processes the result by splitting each module bucket
     * into per-task buckets via {@link #resolveTaskNameForFile}.
     * Returns a map keyed by the canonical {@code :module:taskName}
     * Gradle path so dispatch and {@code --explain} can iterate
     * without re-running the helper.
     *
     * <p>Insertion order is module-first then task-first (within a
     * module) so a multi-source-set project's {@code --explain}
     * output groups by module — which is the shape adopters
     * naturally read.
     */
    private Map<String, List<String>> groupFqnsByTaskKey(Path projectDir,
                                                         Set<String> testFqns,
                                                         Map<String, Path> fqnToPath,
                                                         List<String> testTaskNames) {
        Map<String, List<String>> byModule = groupFqnsByModule(projectDir, testFqns, fqnToPath);
        Map<String, List<String>> byTaskKey = new LinkedHashMap<>(byModule.size());
        for (Map.Entry<String, List<String>> entry : byModule.entrySet()) {
            String modulePath = entry.getKey();
            for (String fqn : entry.getValue()) {
                Path file = fqnToPath.get(fqn);
                String taskName = resolveTaskNameForFile(file, testTaskNames);
                String taskKey = ExplainRenderer.testTaskPath(modulePath, taskName);
                byTaskKey.computeIfAbsent(taskKey, k -> new ArrayList<>()).add(fqn);
            }
        }
        return byTaskKey;
    }

    private String resolveOwningModule(Path projectDir, Path file,
                                       List<Map.Entry<String, String>> orderedEntries) {
        if (file == null) {
            return "";
        }
        Path relative;
        try {
            relative = projectDir.relativize(file.toAbsolutePath());
        } catch (IllegalArgumentException e) {
            return "";
        }
        String normalized = relative.toString().replace(File.separatorChar, '/');
        for (Map.Entry<String, String> entry : orderedEntries) {
            String dir = entry.getKey();
            if (dir.isEmpty()) continue;
            String prefix = dir.endsWith("/") ? dir : dir + "/";
            if (normalized.startsWith(prefix)) {
                return entry.getValue();
            }
        }
        return "";
    }

    /**
     * Resolves the Gradle command to use. Prefers the wrapper in the project directory;
     * falls back to the bare {@code "gradle"} command name so the OS PATH is used.
     */
    private String resolveGradleCommand(Path projectDir) {
        String wrapperName = isWindows() ? "gradlew.bat" : "gradlew";
        File gradlew = projectDir.resolve(wrapperName).toFile();
        if (gradlew.exists() && gradlew.canExecute()) {
            return gradlew.getAbsolutePath();
        }
        // The wrapper is the contract we expect; falling back to a system-wide
        // gradle is a last resort. Warn loudly so broken checkouts don't pass
        // silently in CI.
        getLogger().warn("Gradle wrapper not found at {}/{}; falling back to '{}' from PATH. "
                        + "This usually indicates a broken or incomplete checkout.",
                projectDir, wrapperName, isWindows() ? "gradle.bat" : "gradle");
        return isWindows() ? "gradle.bat" : "gradle";
    }

    /**
     * Matches a dotted sequence of Java identifier segments — the shape
     * Gradle's {@code --tests} accepts. Each segment starts with a
     * letter, {@code _}, or {@code $} and continues with letters,
     * digits, {@code _}, or {@code $}. The trailing segment doubles as
     * either an inner-class name (in the {@code Outer.Inner} form
     * JavaParser emits) or a method name (in the
     * {@code com.example.Foo.someMethod} form Gradle's
     * {@code --tests} matcher expects); the regex does not — and
     * intentionally cannot — distinguish between those two cases, since
     * both are legal argv for the nested Gradle invocation. The
     * bytecode-style {@code Outer$Inner} shape is also accepted because
     * {@code $} is a valid identifier character in Java; discovery does
     * not produce that shape today but users occasionally type it by
     * hand on the command line.
     *
     * <p>Deliberately does NOT reject Java reserved words
     * ({@code if}, {@code class}, {@code return}, ...). The contract
     * of this filter is "is this argv safe to hand to
     * {@code gradle --tests}" — a compromised source tree sneaking
     * shell-like tokens or argv-flag-shaped strings into the FQN list
     * is the threat model. An FQN that happens to look like a reserved
     * word could never be produced by the discovery strategies (which
     * derive names from real {@code .java} filenames), so the only way
     * one reaches this method is adversarially, and the downstream
     * Gradle {@code --tests} matcher will simply report
     * "no tests found" for it — never a compile failure or RCE.
     * Keeping the regex broad here means we don't have to ship a
     * stale list of keywords that drifts as the JLS grows.
     */
    private static final Pattern JAVA_FQN =
            Pattern.compile("[A-Za-z_$][A-Za-z0-9_$]*(\\.[A-Za-z_$][A-Za-z0-9_$]*)*");

    static boolean isValidFqn(String fqn) {
        return fqn != null && !fqn.isEmpty() && JAVA_FQN.matcher(fqn).matches();
    }

    private static boolean isWindows() {
        // Locale.ROOT keeps "Windows" → "windows" on Turkish-locale JVMs;
        // without it the dotted-i rules turn it into "wındows" and the
        // contains("win") check misses, routing Windows runners down the
        // non-Windows branch and picking 'gradlew' / 'gradle' where
        // 'gradlew.bat' / 'gradle.bat' is required.
        return System.getProperty("os.name", "").toLowerCase(Locale.ROOT).contains("win");
    }

    /**
     * A lifecycle log line expressed as an SLF4J-style format string plus
     * its positional arguments, so the caller can hand both to
     * {@link org.gradle.api.logging.Logger#lifecycle(String, Object...)}
     * and benefit from Gradle's placeholder parser — keeping this task
     * consistent with the other {@code lifecycle(...)} call-sites in the
     * file, and preventing any future phrase containing literal {@code {}}
     * from being swallowed by that parser.
     *
     * <p>Package-private so the log-shape test can assert on either the
     * format string or the rendered output without pulling in Gradle's
     * live logger.
     */
    record LogLine(String format, Object[] args) {
        LogLine {
            Objects.requireNonNull(format, "format");
            Objects.requireNonNull(args, "args");
            // Defensive copy — otherwise a caller that mutates the array
            // after construction would change the rendered log line.
            // Cheap (always small), and stops the "Object[] component in
            // a record is secretly shared state" class of bugs dead.
            args = args.clone();
        }

        @Override
        public Object[] args() {
            return args.clone();
        }
    }

    /** Marker substring used by both the emission and the tests to pin the WARN. */
    static final String LOCAL_DISCOVERY_INCOMPLETE_WARNING_MARKER =
            "affectedTest: LOCAL mode accepted a partial selection";

    /**
     * Emits a lifecycle-level WARN when the resolved run is a LOCAL-mode
     * {@link Situation#DISCOVERY_INCOMPLETE} + {@link Action#SELECTED}
     * combination — i.e. the workstation default that silently trusts
     * a partial discovery set after the Java parser dropped one or
     * more files. Deliberately WARN (not INFO): Gradle renders WARN in
     * the default log level, so operators don't need to opt in via
     * {@code --info} to see the risk.
     *
     * <p>Called before the {@code --explain} / dispatch fork so both
     * paths surface the same concern: a diagnostic run reading the
     * same partial selection that a non-diagnostic run would actually
     * dispatch must raise the same alarm. Fires at most once per
     * task execution — there is only one resolved situation per run.
     *
     * <p>The gate logic lives in the pure {@link #shouldWarnLocalDiscoveryIncomplete}
     * and message formatting in {@link #formatLocalDiscoveryIncompleteWarning};
     * this instance method only pipes the result through the task's
     * Gradle logger. Unit tests exercise the pure pair directly so
     * the four-way gate (mode, situation, action, skipped/empty) is
     * locked in without a log-capture fixture.
     */
    void warnIfLocalDiscoveryIncompleteSelected(AffectedTestsConfig config,
                                                AffectedTestsResult result) {
        if (!shouldWarnLocalDiscoveryIncomplete(config, result)) {
            return;
        }
        // Intentionally does NOT restate the parse-failure fact — the
        // engine's own WARN (rendered a few lines above, with file-level
        // detail) already did that. This line's job is the mode-specific
        // postscript the engine can't emit (it doesn't know the mode):
        // LOCAL chose to honour a partial selection, here's how to
        // escalate if you'd rather not.
        getLogger().warn(formatLocalDiscoveryIncompleteWarning(result.testClassFqns().size()));
    }

    /**
     * Pure gate for {@link #warnIfLocalDiscoveryIncompleteSelected}.
     * Returns {@code true} iff the WARN should fire. Package-private
     * for direct unit-test coverage of each guard:
     * <ul>
     *   <li>Non-LOCAL modes never warn (CI / STRICT escalate, no
     *       under-testing risk).</li>
     *   <li>Only DISCOVERY_INCOMPLETE ever warns (parse failure is
     *       the only "selection was quietly partial" shape).</li>
     *   <li>Only SELECTED ever warns (FULL_SUITE / SKIPPED either
     *       already escalated or already bailed, so there is no
     *       silent partial selection to surface).</li>
     *   <li>Skipped results or empty FQN lists short-circuit — the
     *       engine rewrites "SELECTED with nothing to select" into
     *       {@code skipped=true}, and a zero-count WARN immediately
     *       before the task bails would contradict itself.</li>
     * </ul>
     */
    static boolean shouldWarnLocalDiscoveryIncomplete(AffectedTestsConfig config,
                                                      AffectedTestsResult result) {
        if (config.effectiveMode() != Mode.LOCAL) {
            return false;
        }
        if (result.situation() != Situation.DISCOVERY_INCOMPLETE) {
            return false;
        }
        if (result.action() != Action.SELECTED) {
            return false;
        }
        if (result.skipped() || result.testClassFqns().isEmpty()) {
            return false;
        }
        return true;
    }

    /**
     * Formats the Risk C WARN line. Package-private so tests can pin
     * both the stable marker substring (for grep-based alerting
     * assertions) and the singular/plural "test class"/"test classes"
     * toggle on the FQN count without reaching into a log capture.
     */
    static String formatLocalDiscoveryIncompleteWarning(int selectedCount) {
        String classWord = selectedCount == 1 ? "test class" : "test classes";
        return LOCAL_DISCOVERY_INCOMPLETE_WARNING_MARKER + " of " + selectedCount
                + " " + classWord + " — see the discovery WARN above for the files "
                + "that failed to parse. Fix the parse error to recover a precise "
                + "selection, or set onDiscoveryIncomplete = 'full_suite' to escalate "
                + "(CI and STRICT already do).";
    }

    /**
     * Renders the lifecycle-level dispatch preview for a single
     * module: the summary line, then up to
     * {@link #LIFECYCLE_FQN_PREVIEW_LIMIT} FQNs indented underneath,
     * and — when the dispatch exceeds the preview limit — a single
     * "… and N more (use --info for full list)" tail.
     *
     * <p>Package-private so
     * {@code AffectedTestTaskDispatchPreviewTest} can pin the format
     * without spinning up the Gradle runtime. The helper is pure over
     * its inputs, so the test treats it as a pure function and the
     * caller in {@link #executeTests} just pipes each returned line
     * to {@link org.gradle.api.logging.Logger#lifecycle(String)}.
     *
     * @param taskPath the Gradle task path the dispatch targets (for
     *                 example {@code "application:test"})
     * @param fqns     the validated FQNs being dispatched, in the
     *                 order they will be passed to Gradle; preserving
     *                 this order in the preview keeps the mental map
     *                 from "what did I change" to "what is running"
     *                 intact for the operator
     */
    static List<String> renderLifecycleDispatchPreview(String taskPath, List<String> fqns) {
        List<String> lines = new ArrayList<>(Math.min(fqns.size(), ExplainRenderer.LIFECYCLE_FQN_PREVIEW_LIMIT) + 2);
        int size = fqns.size();
        String plural = size == 1 ? "" : "es";
        lines.add("  " + taskPath + " (" + size + " test class" + plural + ")");
        int preview = Math.min(size, ExplainRenderer.LIFECYCLE_FQN_PREVIEW_LIMIT);
        for (int i = 0; i < preview; i++) {
            lines.add("    " + fqns.get(i));
        }
        if (size > preview) {
            lines.add("    … and " + (size - preview) + " more (use --info for full list)");
        }
        return lines;
    }

    /**
     * Builds the single summary line printed to Gradle's lifecycle log
     * for every {@code affectedTest} run. Every branch names the
     * outcome ({@link Action#SELECTED}, {@link Action#FULL_SUITE},
     * {@link Action#SKIPPED}) and the {@link Situation} that produced
     * it, followed by the file count and branch-specific details.
     *
     * <p>Shape:
     * <pre>
     * Affected Tests: SELECTED (DISCOVERY_SUCCESS) — N changed file(s), P production class(es), T test class(es) affected
     * Affected Tests: FULL_SUITE (UNMAPPED_FILE) — N changed file(s); running full suite (reason)
     * Affected Tests: SKIPPED (ALL_FILES_IGNORED) — N changed file(s); every changed file matched ignorePaths
     * </pre>
     *
     * <p>Pluralisation is deliberately fixed to {@code file(s)} and
     * {@code class(es)} across every branch so CI greps stay stable
     * across runs with different selection sizes.
     */
    static LogLine renderSummary(AffectedTestsResult result) {
        String prefix = "Affected Tests: " + result.action().name()
                + " (" + result.situation().name() + ") — ";
        if (result.runAll()) {
            // The "running full suite (reason)" phrase is the single
            // place the reason string shows up in the summary line.
            // Reason phrase is sourced from describeEscalation to
            // avoid duplicating the vocabulary across two files.
            return new LogLine(
                    prefix + "{} changed file(s); running full suite ({}).",
                    new Object[] {
                            result.changedFiles().size(),
                            ExplainRenderer.describeEscalation(result.escalationReason())
                    });
        }
        if (result.skipped()) {
            return new LogLine(
                    prefix + "{} changed file(s); {}.",
                    new Object[] {
                            result.changedFiles().size(),
                            describeSkipReason(result.situation(), result.action())
                    });
        }
        return new LogLine(
                prefix + "{} changed file(s), {} production class(es), {} test class(es) affected",
                new Object[] {
                        result.changedFiles().size(),
                        result.changedProductionClasses().size(),
                        result.testClassFqns().size()
                });
    }

    /**
     * Renders a {@link Situation} as a short human-readable phrase
     * suitable for the summary line's {@code SKIPPED} branch. Only the
     * ambiguous situations can legitimately resolve to
     * {@link Action#SKIPPED}; {@link Situation#DISCOVERY_SUCCESS} is
     * rejected because the engine never skips when it found tests.
     *
     * <p>Takes the resolved {@link Action} because one situation
     * ({@link Situation#DISCOVERY_INCOMPLETE}) can legitimately reach
     * the "skipped" rendering path with {@code SELECTED} as well as
     * {@code SKIPPED}. The engine routes
     * {@code DISCOVERY_INCOMPLETE + SELECTED} with an empty selection
     * through the skipped-summary branch in the task summary (the
     * `skipped` flag is set by {@link io.affectedtests.core.AffectedTestsEngine#emptyResult}
     * whenever a non-SUCCESS situation winds up with zero tests),
     * so a situation-only rendering would print the {@code SKIPPED}
     * literal for a run the user actually configured as {@code SELECTED}.
     * Branching on the action keeps the phrase truthful without
     * requiring operators to reconcile two different action labels
     * in the same summary line.
     *
     * <p>Package-private so {@code AffectedTestTaskLogFormatTest} can
     * pin the exact wording — mirrors {@link ExplainRenderer#describeEscalation} so
     * the two halves of the summary log share one vocabulary.
     */
    static String describeSkipReason(Situation situation, Action action) {
        Objects.requireNonNull(situation, "situation");
        Objects.requireNonNull(action, "action");
        return switch (situation) {
            case EMPTY_DIFF ->
                    "no changed files detected";
            case ALL_FILES_IGNORED ->
                    "every changed file matched ignorePaths";
            case ALL_FILES_OUT_OF_SCOPE ->
                    "every changed file sat under out-of-scope dirs";
            case UNMAPPED_FILE ->
                    "onUnmappedFile=SKIPPED — non-Java or unmapped file in diff";
            case DISCOVERY_EMPTY ->
                    "no affected tests discovered";
            case DISCOVERY_INCOMPLETE -> action == Action.SELECTED
                    ? "onDiscoveryIncomplete=SELECTED — no affected tests matched the parsed files"
                    : "onDiscoveryIncomplete=SKIPPED — discovery observed unparseable files";
            case SPRING_CONFIG_CHANGED -> throw new IllegalStateException(
                    "describeSkipReason must not be called for SPRING_CONFIG_CHANGED; "
                            + "the engine only produces it with a FULL_SUITE action");
            case DISCOVERY_SUCCESS -> throw new IllegalStateException(
                    "describeSkipReason must not be called for DISCOVERY_SUCCESS; "
                            + "the engine only produces that situation on a non-empty "
                            + "selection, which is never skipped");
        };
    }

    // ─────────────────────────────────────────────────────────────────
    // --explain JSON output (issue #53)
    // ─────────────────────────────────────────────────────────────────

    /**
     * Resolves and validates the {@code --explain-format} argument.
     * Empty / null defaults to {@code "text"} for backwards
     * compatibility with every adopter who has been consuming the
     * line-oriented trace since v2. Anything other than
     * {@code "text"} or {@code "json"} fails the build at the
     * {@code @TaskAction} entry point — we want a typo to surface
     * the typo, not silently fall back to text and have the operator
     * wonder why their dashboard pipeline never receives JSON.
     *
     * <p>Package-private so {@code AffectedTestTaskExplainFormatOptionTest}
     * can pin both the default-resolution and the validation paths
     * without spinning up a Gradle test runtime.
     */
    static String resolveExplainFormat(String raw) {
        if (raw == null || raw.isBlank()) {
            return "text";
        }
        String normalised = raw.trim().toLowerCase(Locale.ROOT);
        if (!normalised.equals("text") && !normalised.equals("json")) {
            throw new GradleException(
                    "Unsupported --explain-format='" + raw + "'. "
                            + "Supported values: 'text' (default) or 'json'.");
        }
        return normalised;
    }

}

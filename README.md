# Affected Tests: run only the tests your change affects

[![CI](https://github.com/vedanthvdev/affected-tests/actions/workflows/ci.yml/badge.svg)](https://github.com/vedanthvdev/affected-tests/actions/workflows/ci.yml)
[![Maven Central](https://img.shields.io/maven-central/v/io.github.vedanthvdev/affected-tests-gradle?label=Maven%20Central)](https://central.sonatype.com/artifact/io.github.vedanthvdev/affected-tests-gradle)
[![Gradle Plugin Portal](https://img.shields.io/gradle-plugin-portal/v/io.github.vedanthvdev.affectedtests?label=Gradle%20Plugin%20Portal)](https://plugins.gradle.org/plugin/io.github.vedanthvdev.affectedtests)
[![License](https://img.shields.io/badge/license-Apache%202.0-blue)](LICENSE)

**A Gradle plugin for Java and Spring Boot that reads your git diff and runs only the unit and integration tests the change can affect.** No seed run, no test history and no instrumentation: it works on the first run, and it falls back to the full suite when it cannot be sure. Use it to cut CI time on large multi-module and monorepo builds without merging on a partial selection.

**[Try the playground](https://vedanthvdev.github.io/affected-tests/)** · [Documentation](https://vedanthvdev.github.io/affected-tests/docs/) · [Gradle Plugin Portal](https://plugins.gradle.org/plugin/io.github.vedanthvdev.affectedtests) · [Maven Central](https://central.sonatype.com/artifact/io.github.vedanthvdev/affected-tests-gradle)

The playground runs the plugin's real selection engine in your browser on a generated 11-module Spring project. Pick a changed file, change any setting, and see which tests it would run and why.

## Quick start

```groovy
// build.gradle
plugins {
    id 'io.github.vedanthvdev.affectedtests' version 'x.y.z'
}
```

Use the latest version from the [Gradle Plugin Portal](https://plugins.gradle.org/plugin/io.github.vedanthvdev.affectedtests) or [Maven Central](https://central.sonatype.com/artifact/io.github.vedanthvdev/affected-tests-gradle).

```bash
./gradlew affectedTest             # run only the affected tests
./gradlew affectedTest --explain   # show why, without running anything
```

With no configuration it diffs `HEAD` against `origin/master`. If your default branch is different, set `affectedTests { baseRef = "origin/main" }`.

```
Affected Tests: SELECTED (DISCOVERY_SUCCESS) — 3 changed file(s), 2 production class(es), 5 test class(es) affected
Running 5 affected test classes across 2 module(s):
  application:test (3 test classes)
  api:test (2 test classes)
```

## How it picks tests

Five strategies run on every changed class, and a test runs if any of them finds it.

| Strategy | Finds |
|---|---|
| `naming` | `FooTest`, `FooIT` and similar for a changed `Foo` |
| `usage` | Tests that import or reference a changed class (JavaParser) |
| `impl` | Tests of implementations of a changed interface or base class |
| `transitive` | Tests of classes that depend on the change, up to four levels deep |
| `headerEdges` | Contract tests of the types a changed class extends, implements or is annotated with |

Details are in [How it works](https://vedanthvdev.github.io/affected-tests/docs/how-it-works/).

## Safe by default

When the plugin cannot tell what a change affects, it runs more, not less.

| The diff contains | Default action |
|---|---|
| Only docs, images or generated files | Skip tests |
| A file that is not Java, such as `application.yml`, `build.gradle` or a Liquibase changelog | Full suite |
| A changed `@Configuration`, `@SpringBootApplication` or `@ConfigurationProperties` class | Full suite |
| A file that failed to parse, or no discoverable tests, in CI | Full suite |
| A base ref that cannot be resolved | The build fails |

The behaviour for every case is in the [decision model](https://vedanthvdev.github.io/affected-tests/docs/decision-model/).

## Spring and `@Bean` changes

Spring wires beans at runtime. A consumer asks for a `RateLimiter` in its constructor, and a `@Configuration` class decides how it is built. No source file connects the two, so a change to the `@Bean` method would select no tests by name or import. For that reason a changed `@Configuration` class runs the full suite by default. If you only want the integration tests, set:

```groovy
affectedTests {
    onConfigurationClassChanged = "integration_tests"
}
```

[Spring and @Bean changes](https://vedanthvdev.github.io/affected-tests/docs/spring/) explains this with a worked example you can try in the playground.

## CI

```yaml
- uses: actions/checkout@v4
  with:
    fetch-depth: 0
- run: ./gradlew affectedTest -PaffectedTestsBaseRef=${{ github.event.pull_request.base.sha }}
```

CI needs the full git history. The plugin switches to stricter defaults when it detects a CI environment. See [CI integration](https://vedanthvdev.github.io/affected-tests/docs/ci/) for GitLab, Jenkins and the mode defaults.

## Documentation

| Page | Covers |
|---|---|
| [Getting started](https://vedanthvdev.github.io/affected-tests/docs/getting-started/) | Install, first run, requirements |
| [CI integration](https://vedanthvdev.github.io/affected-tests/docs/ci/) | GitHub Actions, GitLab CI, Jenkins |
| [How it works](https://vedanthvdev.github.io/affected-tests/docs/how-it-works/) | Strategies, multi-module routing, cache, limitations |
| [Decision model](https://vedanthvdev.github.io/affected-tests/docs/decision-model/) | Situations, actions, `local` / `ci` / `strict` modes |
| [Configuration](https://vedanthvdev.github.io/affected-tests/docs/configuration/) | Every setting and its default |
| [Spring and @Bean changes](https://vedanthvdev.github.io/affected-tests/docs/spring/) | Configuration class escalation |
| [The --explain output](https://vedanthvdev.github.io/affected-tests/docs/explain/) | Text and JSON trace, schema version 4 |
| [Migrating from v1](https://vedanthvdev.github.io/affected-tests/docs/migrating-from-v1/) | Replacing removed settings |
| [Troubleshooting](docs/TROUBLESHOOTING.md) | Shallow clones, cache, performance tuning |

## Requirements

Java 21+, Gradle 9.x (built and tested on 9.9.3) and JUnit 5. Spring Boot is optional. Kotlin sources are parsed; `.groovy`, `.kts` and `.scala` files are not mapped to classes yet ([#47](https://github.com/vedanthvdev/affected-tests/issues/47)).

## Project layout

```
affected-tests-core/          change detection and test discovery, no Gradle dependency
affected-tests-gradle/        the Gradle plugin (io.github.vedanthvdev.affectedtests)
affected-tests-playground/    the Java entry point the website calls (not published)
website/                      the playground and the documentation site (Vite and React)
docs/                         design notes, troubleshooting and release guides
```

To run the website locally:

```bash
cd website
npm ci
npm run dev
```

`npm run dev` and `npm run build` first bundle the engine jars with `./gradlew :affected-tests-playground:playgroundBundle` and render the documentation pages from `website/content/*.md`. The `Playground` workflow tests, builds and smoke-tests the site on every change and deploys it to GitHub Pages from `master`.

## Contributing, releases and security

- [CONTRIBUTING.md](CONTRIBUTING.md) covers the build, the tests and the release paths.
- [docs/RELEASING.md](docs/RELEASING.md) covers versioning and the publishing setup.
- [CHANGELOG.md](CHANGELOG.md) is the release history, and the [Releases page](https://github.com/vedanthvdev/affected-tests/releases) has generated notes per tag.
- [SECURITY.md](SECURITY.md) explains how to report an issue and how to verify release artifacts.

## License

Apache 2.0

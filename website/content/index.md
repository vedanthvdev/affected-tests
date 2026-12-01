---
title: Documentation
description: Documentation for the Affected Tests Gradle plugin. It runs only the unit and integration tests a git change affects, with install steps, CI setup, configuration and Spring support.
order: 0
---

# Affected Tests documentation

Affected Tests is a Gradle plugin for Java and Spring Boot projects. It reads your git diff, works out which classes changed, and runs only the unit and integration tests that can be affected by them. When it cannot be sure, it runs the full suite instead of guessing.

The quickest way to see what it does is the [playground](../), which runs the real selection engine in your browser on a generated 11-module Spring project.

## The decision in one picture

<figure class="diagram dark">
<a href="decision-tree.svg"><img src="decision-tree.svg" alt="Decision tree. An empty diff, a docs-only change or a change in out-of-scope modules skips the tests. A file the plugin cannot map to a class, or a changed Spring configuration class, runs the whole suite. Otherwise the plugin finds the tests the change can affect and runs only those. If a file could not be read or no tests were found, local mode runs the tests found or skips, and CI mode runs everything."></a>
<figcaption>What the plugin does with your change, using the default settings</figcaption>
</figure>

The [decision model](decision-model.md) page explains each outcome and how to change it.

## Start here

| Page | What you get |
|---|---|
| [Getting started](getting-started.md) | Install the plugin, run it, and read the first `--explain` output. |
| [CI integration](ci.md) | GitHub Actions, GitLab CI and Jenkins setup, and what changes in CI mode. |
| [How it works](how-it-works.md) | The five discovery strategies, multi-module routing, the cache and known limitations. |
| [Decision model](decision-model.md) | Situations, actions and modes: why a run selected tests, ran everything or ran nothing. |
| [Configuration](configuration.md) | Every `affectedTests { }` setting with its default. |
| [Spring and `@Bean` changes](spring.md) | Why a changed `@Configuration` class widens the selection, and how to narrow it. |
| [The `--explain` output](explain.md) | The decision trace in text and JSON, with the schema. |
| [Migrating from v1](migrating-from-v1.md) | Replacing the removed `runAllIfNoMatches`, `runAllOnNonJavaChange` and `excludePaths` settings. |

## Install from

- [Gradle Plugin Portal](https://plugins.gradle.org/plugin/io.github.vedanthvdev.affectedtests): plugin id `io.github.vedanthvdev.affectedtests`
- [Maven Central](https://central.sonatype.com/artifact/io.github.vedanthvdev/affected-tests-gradle): `io.github.vedanthvdev:affected-tests-gradle`
- [Source on GitHub](https://github.com/vedanthvdev/affected-tests), including the [changelog](https://github.com/vedanthvdev/affected-tests/blob/master/CHANGELOG.md) and the [troubleshooting guide](https://github.com/vedanthvdev/affected-tests/blob/master/docs/TROUBLESHOOTING.md)

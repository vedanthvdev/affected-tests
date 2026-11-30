Feature: Issue #133 — Spring configuration changes escalate beyond source-level references
  Spring wires beans at runtime, so an integration test that loads the
  application context (`@SpringBootTest`) never imports the
  `@Configuration` class whose `@Bean` it consumes. The four discovery
  strategies and headerEdges all walk source-level references, so a
  change to a configuration class selects only the config class's own
  unit test and silently misses the integration tests that actually
  exercise it.

  Spring escalation closes the gap with two adopter-controlled
  settings. Both default to running the most and can be turned down
  per project:

    onConfigurationClassChanged   (default "full_suite")
    onApplicationClassChanged     (default "full_suite")

  Each accepts "full_suite", "integration_tests" or "off". The
  annotations that define a configuration / application class and the
  globs that define an integration test are also adopter-controlled
  (`configurationAnnotations`, `applicationAnnotations`,
  `integrationTestPatterns`).

  Every scenario runs with `--explain` for the same reason as
  feature 11: the decision trace names the selected tests without
  needing a complete Gradle wrapper in the TestKit project.

  Background:
    Given a freshly initialised project with a committed baseline

  Scenario: S133-1 — a @Configuration change runs the full suite by default
    Given a file at "src/main/java/com/example/config/SecurityConfig.java" with content:
      """
      package com.example.config;
      @Configuration
      public class SecurityConfig {}
      """
    And a file at "src/test/java/com/example/config/SecurityConfigTest.java" with content:
      """
      package com.example.config;
      public class SecurityConfigTest {}
      """
    And a file at "src/test/java/com/example/web/CheckoutIT.java" with content:
      """
      package com.example.web;
      public class CheckoutIT {}
      """
    And the baseline commit is captured
    And the diff modifies "src/main/java/com/example/config/SecurityConfig.java"
    When the affected-tests task runs with "--explain"
    Then the task succeeds
    And the situation is SPRING_CONFIG_CHANGED
    And the action is FULL_SUITE
    And the output contains "onConfigurationClassChanged = full_suite"
    And the output contains "Spring escalation:"
    And the output contains "src/main/java/com/example/config/SecurityConfig.java"

  Scenario: S133-18 — onConfigurationClassChanged = "integration_tests" selects integration tests that never import the class
    Given the affected-tests DSL contains:
      """
      onConfigurationClassChanged = "integration_tests"
      """
    Given a file at "src/main/java/com/example/config/SecurityConfig.java" with content:
      """
      package com.example.config;
      @Configuration
      public class SecurityConfig {}
      """
    And a file at "src/test/java/com/example/config/SecurityConfigTest.java" with content:
      """
      package com.example.config;
      public class SecurityConfigTest {}
      """
    And a file at "src/test/java/com/example/web/CheckoutIT.java" with content:
      """
      package com.example.web;
      public class CheckoutIT {}
      """
    And the baseline commit is captured
    And the diff modifies "src/main/java/com/example/config/SecurityConfig.java"
    When the affected-tests task runs with "--explain"
    Then the task succeeds
    And the situation is DISCOVERY_SUCCESS
    And the action is SELECTED
    And the selected tests include "com.example.config.SecurityConfigTest"
    And the selected tests include "com.example.web.CheckoutIT"
    And the output contains "Spring escalation:"
    And the output contains "src/main/java/com/example/config/SecurityConfig.java"

  Scenario: S133-2 — a non-configuration class does not escalate
    Given a file at "src/main/java/com/example/Plain.java" with content:
      """
      package com.example;
      public class Plain {}
      """
    And a file at "src/test/java/com/example/PlainTest.java" with content:
      """
      package com.example;
      public class PlainTest {}
      """
    And a file at "src/test/java/com/example/web/CheckoutIT.java" with content:
      """
      package com.example.web;
      public class CheckoutIT {}
      """
    And the baseline commit is captured
    And the diff modifies "src/main/java/com/example/Plain.java"
    When the affected-tests task runs with "--explain"
    Then the task succeeds
    And the situation is DISCOVERY_SUCCESS
    And the selected tests include "com.example.PlainTest"
    And the output does not contain "com.example.web.CheckoutIT"
    And the output does not contain "Spring escalation:"

  Scenario: S133-3 — a @SpringBootApplication change runs the full suite by default
    Given a file at "src/main/java/com/example/App.java" with content:
      """
      package com.example;
      @SpringBootApplication
      public class App {}
      """
    And a file at "src/test/java/com/example/AppTest.java" with content:
      """
      package com.example;
      public class AppTest {}
      """
    And the baseline commit is captured
    And the diff modifies "src/main/java/com/example/App.java"
    When the affected-tests task runs with "--explain"
    Then the task succeeds
    And the situation is SPRING_CONFIG_CHANGED
    And the action is FULL_SUITE
    And the output contains "Spring escalation:"

  Scenario: S133-4 — the same defaults apply in local mode
    Given the mode is local
    And a file at "src/main/java/com/example/App.java" with content:
      """
      package com.example;
      @SpringBootApplication
      public class App {}
      """
    And a file at "src/test/java/com/example/AppTest.java" with content:
      """
      package com.example;
      public class AppTest {}
      """
    And the baseline commit is captured
    And the diff modifies "src/main/java/com/example/App.java"
    When the affected-tests task runs with "--explain"
    Then the task succeeds
    And the situation is SPRING_CONFIG_CHANGED
    And the action is FULL_SUITE

  Scenario: S133-5 — onConfigurationClassChanged = "off" restores source-reference-only selection
    Given the affected-tests DSL contains:
      """
      onConfigurationClassChanged = "off"
      """
    And a file at "src/main/java/com/example/config/SecurityConfig.java" with content:
      """
      package com.example.config;
      @Configuration
      public class SecurityConfig {}
      """
    And a file at "src/test/java/com/example/config/SecurityConfigTest.java" with content:
      """
      package com.example.config;
      public class SecurityConfigTest {}
      """
    And a file at "src/test/java/com/example/web/CheckoutIT.java" with content:
      """
      package com.example.web;
      public class CheckoutIT {}
      """
    And the baseline commit is captured
    And the diff modifies "src/main/java/com/example/config/SecurityConfig.java"
    When the affected-tests task runs with "--explain"
    Then the task succeeds
    And the situation is DISCOVERY_SUCCESS
    And the selected tests include "com.example.config.SecurityConfigTest"
    And the output does not contain "com.example.web.CheckoutIT"
    And the output does not contain "Spring escalation:"

  Scenario: S133-6 — onApplicationClassChanged = "integration_tests" runs less than the default
    Given the affected-tests DSL contains:
      """
      onApplicationClassChanged = "integration_tests"
      """
    And a file at "src/main/java/com/example/App.java" with content:
      """
      package com.example;
      @SpringBootApplication
      public class App {}
      """
    And a file at "src/test/java/com/example/AppTest.java" with content:
      """
      package com.example;
      public class AppTest {}
      """
    And a file at "src/test/java/com/example/web/CheckoutIT.java" with content:
      """
      package com.example.web;
      public class CheckoutIT {}
      """
    And a file at "src/test/java/com/example/other/UnrelatedTest.java" with content:
      """
      package com.example.other;
      public class UnrelatedTest {}
      """
    And the baseline commit is captured
    And the diff modifies "src/main/java/com/example/App.java"
    When the affected-tests task runs with "--explain"
    Then the task succeeds
    And the situation is DISCOVERY_SUCCESS
    And the selected tests include "com.example.AppTest"
    And the selected tests include "com.example.web.CheckoutIT"
    And the output does not contain "com.example.other.UnrelatedTest"

  Scenario: S133-7 — onConfigurationClassChanged = "full_suite" runs more than the default
    Given the affected-tests DSL contains:
      """
      onConfigurationClassChanged = "full_suite"
      """
    And a file at "src/main/java/com/example/config/SecurityConfig.java" with content:
      """
      package com.example.config;
      @Configuration
      public class SecurityConfig {}
      """
    And a file at "src/test/java/com/example/config/SecurityConfigTest.java" with content:
      """
      package com.example.config;
      public class SecurityConfigTest {}
      """
    And the baseline commit is captured
    And the diff modifies "src/main/java/com/example/config/SecurityConfig.java"
    When the affected-tests task runs with "--explain"
    Then the task succeeds
    And the situation is SPRING_CONFIG_CHANGED
    And the action is FULL_SUITE

  Scenario: S133-8 — no test matches the integration patterns, so the escalation falls back to the full suite
    # Asking for "the integration tests" when none can be identified
    # must not silently run nothing extra; running everything is the
    # safe reading.
    Given the affected-tests DSL contains:
      """
      onConfigurationClassChanged = "integration_tests"
      """
    And a file at "src/main/java/com/example/config/SecurityConfig.java" with content:
      """
      package com.example.config;
      @Configuration
      public class SecurityConfig {}
      """
    And a file at "src/test/java/com/example/config/SecurityConfigTest.java" with content:
      """
      package com.example.config;
      public class SecurityConfigTest {}
      """
    And the baseline commit is captured
    And the diff modifies "src/main/java/com/example/config/SecurityConfig.java"
    When the affected-tests task runs with "--explain"
    Then the task succeeds
    And the situation is SPRING_CONFIG_CHANGED
    And the action is FULL_SUITE
    And the output contains "No test matched integrationTestPatterns, so the full suite runs."

  Scenario: S133-9 — custom configurationAnnotations make an in-house annotation a trigger
    Given the affected-tests DSL contains:
      """
      configurationAnnotations = ["PlatformConfig"]
      onConfigurationClassChanged = "integration_tests"
      """
    And a file at "src/main/java/com/example/config/WireConfig.java" with content:
      """
      package com.example.config;
      @PlatformConfig
      public class WireConfig {}
      """
    And a file at "src/test/java/com/example/config/WireConfigTest.java" with content:
      """
      package com.example.config;
      public class WireConfigTest {}
      """
    And a file at "src/test/java/com/example/web/CheckoutIT.java" with content:
      """
      package com.example.web;
      public class CheckoutIT {}
      """
    And the baseline commit is captured
    And the diff modifies "src/main/java/com/example/config/WireConfig.java"
    When the affected-tests task runs with "--explain"
    Then the task succeeds
    And the situation is DISCOVERY_SUCCESS
    And the selected tests include "com.example.web.CheckoutIT"

  Scenario: S133-10 — custom integrationTestPatterns choose which tests count as integration tests
    Given the affected-tests DSL contains:
      """
      integrationTestPatterns = ["**/*SpringTest"]
      onConfigurationClassChanged = "integration_tests"
      """
    And a file at "src/main/java/com/example/config/SecurityConfig.java" with content:
      """
      package com.example.config;
      @Configuration
      public class SecurityConfig {}
      """
    And a file at "src/test/java/com/example/config/SecurityConfigTest.java" with content:
      """
      package com.example.config;
      public class SecurityConfigTest {}
      """
    And a file at "src/test/java/com/example/web/CheckoutSpringTest.java" with content:
      """
      package com.example.web;
      public class CheckoutSpringTest {}
      """
    And a file at "src/test/java/com/example/web/CheckoutIT.java" with content:
      """
      package com.example.web;
      public class CheckoutIT {}
      """
    And the baseline commit is captured
    And the diff modifies "src/main/java/com/example/config/SecurityConfig.java"
    When the affected-tests task runs with "--explain"
    Then the task succeeds
    And the situation is DISCOVERY_SUCCESS
    And the selected tests include "com.example.web.CheckoutSpringTest"
    And the output does not contain "com.example.web.CheckoutIT"

  Scenario: S133-11 — a Kotlin @Configuration class triggers the same escalation
    Given the affected-tests DSL contains:
      """
      onConfigurationClassChanged = "integration_tests"
      """
    And a file at "src/main/java/com/example/config/KtConfig.kt" with content:
      """
      package com.example.config
      @Configuration
      class KtConfig
      """
    And a file at "src/test/java/com/example/config/KtConfigTest.kt" with content:
      """
      package com.example.config
      class KtConfigTest
      """
    And a file at "src/test/java/com/example/web/CheckoutIT.java" with content:
      """
      package com.example.web;
      public class CheckoutIT {}
      """
    And the baseline commit is captured
    And the diff modifies "src/main/java/com/example/config/KtConfig.kt"
    When the affected-tests task runs with "--explain"
    Then the task succeeds
    And the situation is DISCOVERY_SUCCESS
    And the selected tests include "com.example.web.CheckoutIT"

  Scenario: S133-12 — a fully-qualified annotation form is recognised
    # Pinned to local so the scenario does not depend on the runner. Under
    # CI the empty discovery would be a full suite, which hides the check.
    Given the affected-tests DSL contains:
      """
      onConfigurationClassChanged = "integration_tests"
      """
    And the mode is local
    And a file at "src/main/java/com/example/config/SecurityConfig.java" with content:
      """
      package com.example.config;
      @org.springframework.context.annotation.Configuration
      public class SecurityConfig {}
      """
    And a file at "src/test/java/com/example/web/CheckoutIT.java" with content:
      """
      package com.example.web;
      public class CheckoutIT {}
      """
    And the baseline commit is captured
    And the diff modifies "src/main/java/com/example/config/SecurityConfig.java"
    When the affected-tests task runs with "--explain"
    Then the task succeeds
    And the selected tests include "com.example.web.CheckoutIT"

  Scenario: S133-13 — an invalid effect value fails the build with a clear message
    Given the affected-tests DSL contains:
      """
      onConfigurationClassChanged = "everything"
      """
    And a file at "src/main/java/com/example/Plain.java" with content:
      """
      package com.example;
      public class Plain {}
      """
    And the baseline commit is captured
    And the diff modifies "src/main/java/com/example/Plain.java"
    When the affected-tests task runs with "--explain"
    Then the task fails
    And the output contains "Unknown onConfigurationClassChanged value 'everything'"
    And the output contains "Expected one of: full_suite, integration_tests, off"

  Scenario: S133-14 — in ci mode, a config class with no unit test keeps the full suite
    # Discovery finds nothing for the config class. CI's DISCOVERY_EMPTY
    # default is a full suite, which master runs. Adding the integration
    # tests first must not turn the empty selection into a partial run.
    Given the affected-tests DSL contains:
      """
      onConfigurationClassChanged = "integration_tests"
      """
    And the mode is ci
    And a file at "src/main/java/com/example/config/SecurityConfig.java" with content:
      """
      package com.example.config;
      @Configuration
      public class SecurityConfig {}
      """
    And a file at "src/test/java/com/example/web/CheckoutIT.java" with content:
      """
      package com.example.web;
      public class CheckoutIT {}
      """
    And the baseline commit is captured
    And the diff modifies "src/main/java/com/example/config/SecurityConfig.java"
    When the affected-tests task runs with "--explain"
    Then the task succeeds
    And the situation is DISCOVERY_EMPTY
    And the action is FULL_SUITE
    And the output contains "Spring escalation:"
    And the output contains "The full suite already includes the integration tests."

  Scenario: S133-15 — in local mode, a config class with no unit test adds the integration tests
    # Local mode skips an empty discovery, so the integration tests are the
    # only addition. This runs more than master's skip and must still hold.
    Given the affected-tests DSL contains:
      """
      onConfigurationClassChanged = "integration_tests"
      """
    And the mode is local
    And a file at "src/main/java/com/example/config/SecurityConfig.java" with content:
      """
      package com.example.config;
      @Configuration
      public class SecurityConfig {}
      """
    And a file at "src/test/java/com/example/web/CheckoutIT.java" with content:
      """
      package com.example.web;
      public class CheckoutIT {}
      """
    And the baseline commit is captured
    And the diff modifies "src/main/java/com/example/config/SecurityConfig.java"
    When the affected-tests task runs with "--explain"
    Then the task succeeds
    And the situation is DISCOVERY_SUCCESS
    And the action is SELECTED
    And the selected tests include "com.example.web.CheckoutIT"

  Scenario: S133-16 — a config class in one module adds integration tests from another module
    # The integration tests live in a different module from the config
    # class. They must be dispatched to their own module's test task.
    Given the affected-tests DSL contains:
      """
      onConfigurationClassChanged = "integration_tests"
      """
    And the mode is local
    And the project is multi-module with sub-projects "app" and "it-tests"
    And a file at "app/src/main/java/com/example/config/SecurityConfig.java" with content:
      """
      package com.example.config;
      @Configuration
      public class SecurityConfig {}
      """
    And a file at "app/src/test/java/com/example/config/SecurityConfigTest.java" with content:
      """
      package com.example.config;
      public class SecurityConfigTest {}
      """
    And a file at "it-tests/src/test/java/com/example/web/CheckoutIT.java" with content:
      """
      package com.example.web;
      public class CheckoutIT {}
      """
    And the baseline commit is captured
    And the diff modifies "app/src/main/java/com/example/config/SecurityConfig.java"
    When the affected-tests task runs with "--explain"
    Then the task succeeds
    And the situation is DISCOVERY_SUCCESS
    And the output contains "Modules:         2 modules, 2 test classes to dispatch"
    And the output contains ":app:test (1 test class)"
    And the output contains ":it-tests:test (1 test class)"

  Scenario: S133-17 — an integration test that discovery already selected is not listed twice
    Given the affected-tests DSL contains:
      """
      onConfigurationClassChanged = "integration_tests"
      """
    And the mode is local
    And a file at "src/main/java/com/example/config/SecurityConfig.java" with content:
      """
      package com.example.config;
      @Configuration
      public class SecurityConfig {}
      """
    And a file at "src/test/java/com/example/config/SecurityConfigIT.java" with content:
      """
      package com.example.config;
      public class SecurityConfigIT {}
      """
    And the baseline commit is captured
    And the diff modifies "src/main/java/com/example/config/SecurityConfig.java"
    When the affected-tests task runs with "--explain"
    Then the task succeeds
    And the situation is DISCOVERY_SUCCESS
    And the outcome is "SELECTED — 1 test class(es) will run"

  Scenario: S133-19 — a @ConfigurationProperties class runs the full suite by default
    Given a file at "src/main/java/com/example/config/PaymentLimits.java" with content:
      """
      package com.example.config;
      @ConfigurationProperties(prefix = "limits")
      public class PaymentLimits {}
      """
    And a file at "src/test/java/com/example/config/PaymentLimitsTest.java" with content:
      """
      package com.example.config;
      public class PaymentLimitsTest {}
      """
    And a file at "src/test/java/com/example/web/CheckoutIT.java" with content:
      """
      package com.example.web;
      public class CheckoutIT {}
      """
    And the baseline commit is captured
    And the diff modifies "src/main/java/com/example/config/PaymentLimits.java"
    When the affected-tests task runs with "--explain"
    Then the task succeeds
    And the situation is SPRING_CONFIG_CHANGED
    And the action is FULL_SUITE
    And the output contains "@ConfigurationProperties → onConfigurationClassChanged = full_suite"

  Scenario: S133-20 — a malformed integrationTestPatterns entry fails the build even when no trigger fires
    Given the affected-tests DSL contains:
      """
      integrationTestPatterns = ["**/broken["]
      """
    And a file at "src/main/java/com/example/Plain.java" with content:
      """
      package com.example;
      public class Plain {}
      """
    And the baseline commit is captured
    And the diff modifies "src/main/java/com/example/Plain.java"
    When the affected-tests task runs with "--explain"
    Then the task fails
    And the output contains "invalid glob at integrationTestPatterns[0]"

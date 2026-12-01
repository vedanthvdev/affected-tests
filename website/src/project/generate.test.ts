import { describe, expect, it } from 'vitest';
import { generateProject } from './generate';

const project = generateProject();

describe('generateProject', () => {
  it('is deterministic', () => {
    expect(generateProject().files.map((f) => f.path)).toEqual(project.files.map((f) => f.path));
  });

  it('has at least 200 test classes', () => {
    expect(project.tests.length).toBeGreaterThanOrEqual(200);
  });

  it('uses unique paths', () => {
    const paths = project.files.map((f) => f.path);
    expect(new Set(paths).size).toBe(paths.length);
  });

  it('names integration tests with the default patterns and leaves some e2e tests unmatched', () => {
    const integration = project.files.filter((f) => f.kind === 'integration' || f.kind === 'e2e');
    const matches = (p: string) => /(IT|ITTest|IntegrationTest)\.java$/.test(p);
    expect(integration.some((f) => matches(f.path))).toBe(true);
    expect(project.files.filter((f) => f.kind === 'e2e').some((f) => !matches(f.path))).toBe(true);
  });

  it('contains the spring and build files the engine reasons about', () => {
    const paths = project.files.map((f) => f.path);
    expect(paths).toContain('shop-app/src/main/resources/application.yml');
    expect(paths).toContain('build.gradle');
    expect(project.files.some((f) => f.content.includes('@SpringBootApplication'))).toBe(true);
    expect(project.files.some((f) => f.content.includes('@ConfigurationProperties'))).toBe(true);
    expect(project.files.some((f) => f.content.includes('@Configuration\n'))).toBe(true);
  });

  it('has real imports, implements clauses and fields', () => {
    const impl = project.files.find((f) => f.path.endsWith('DefaultRegistrationService.java'))!;
    expect(impl.content).toContain('implements RegistrationService');
    const crossModule = project.files.find((f) => f.path.endsWith('DefaultAuthenticationService.java'))!;
    expect(crossModule.content).toContain('private RegistrationService registrationService;');
    const propulsion = project.files.find((f) => f.path.endsWith('DefaultProductSearchService.java'))!;
    expect(propulsion.content).toContain('import com.acme.shop.customers.RegistrationService;');
  });

  it('maps every preset file to a generated file', () => {
    const paths = new Set(project.files.map((f) => f.path));
    for (const preset of project.presets) {
      for (const file of preset.files) {
        expect(paths.has(file), `${preset.id}: ${file}`).toBe(true);
      }
    }
  });

  it('derives fully qualified names from test paths', () => {
    expect(project.fqnOf('payments/src/test/java/com/acme/shop/payments/ReceiptTest.java'))
      .toBe('com.acme.shop.payments.ReceiptTest');
    expect(project.moduleOf('payments/src/test/java/x/Y.java')).toBe('payments');
  });

  it('builds the e2e module from Gherkin features, step definitions, clients and runners', () => {
    const paths = project.files.map((f) => f.path);
    const features = paths.filter((p) => p.startsWith('e2e-tests/src/test/resources/features/') && p.endsWith('.feature'));
    expect(features.length).toBe(18);
    expect(paths).toContain('e2e-tests/src/test/java/com/acme/shop/e2e/steps/CheckoutSteps.java');
    expect(paths).toContain('e2e-tests/src/test/java/com/acme/shop/e2e/client/CheckoutClient.java');
    expect(paths).toContain('e2e-tests/src/test/java/com/acme/shop/e2e/CheckoutCucumberIT.java');
    const feature = project.files.find((f) => f.path.endsWith('place-order.feature'))!;
    expect(feature.kind).toBe('feature');
    expect(feature.content).toMatch(/^Feature: Place order/);
    expect(feature.content).toContain('When the "place-order" flow runs');
  });

  it('keeps feature files and step or client classes out of the test list', () => {
    expect(project.tests.every((t) => t.path.endsWith('.java'))).toBe(true);
    expect(project.tests.some((t) => t.kind === 'feature' || t.kind === 'support')).toBe(false);
  });

  it('wires the steps to the client and the client to the module model', () => {
    const steps = project.files.find((f) => f.path.endsWith('CheckoutSteps.java'))!;
    expect(steps.content).toContain('@Given("the {string} precondition is set up")');
    expect(steps.content).toContain('private CheckoutClient client;');
    const client = project.files.find((f) => f.path.endsWith('CheckoutClient.java'))!;
    expect(client.content).toContain('import com.acme.shop.catalog.Product;');
  });

  it('wires a rate limiter through @Bean methods that no test or consumer names', () => {
    const byName = (name: string) => project.files.find((f) => f.path.endsWith(`/${name}.java`))!;
    const config = byName('NotificationsRateLimitConfig');
    expect(config.kind).toBe('config');
    expect(config.content).toContain('@Configuration\n');
    expect(config.content).toContain('public RateLimiter emailRateLimiter(RateLimiterFactory factory)');
    expect(byName('EmailSender').content).toContain('public EmailSender(RateLimiter rateLimiter)');
    const mentions = project.files.filter((f) => f.content.includes('NotificationsRateLimitConfig')).map((f) => f.path);
    expect(mentions).toEqual([config.path]);
    expect(byName('EmailSenderIT').kind).toBe('integration');
    expect(project.tests.map((t) => t.path)).not.toContain(byName('NotificationsTestApplication').path);
  });

  it('offers a preset that changes the @Bean config class', () => {
    const preset = project.presets.find((p) => p.id === 'bean')!;
    expect(preset.files).toEqual(['notifications/src/main/java/com/acme/shop/notifications/NotificationsRateLimitConfig.java']);
  });

  it('never reuses a simple class name across modules', () => {
    const names = project.files.filter((f) => f.path.endsWith('.java')).map((f) => f.path.slice(f.path.lastIndexOf('/') + 1));
    expect(new Set(names).size).toBe(names.length);
  });

  it('keeps every Java file parseable at a glance: balanced braces', () => {
    for (const f of project.files.filter((x) => x.path.endsWith('.java'))) {
      const open = (f.content.match(/\{/g) ?? []).length;
      const close = (f.content.match(/\}/g) ?? []).length;
      expect(open, f.path).toBe(close);
    }
  });
});

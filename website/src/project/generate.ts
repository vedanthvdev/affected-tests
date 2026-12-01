export type FileKind = 'production' | 'test' | 'integration' | 'e2e' | 'feature' | 'support' | 'config' | 'build' | 'docs';

export interface ProjectFile {
  path: string;
  content: string;
  kind: FileKind;
}

export interface Preset {
  id: string;
  title: string;
  hint: string;
  files: string[];
}

export interface Project {
  files: ProjectFile[];
  tests: ProjectFile[];
  modules: string[];
  moduleCount: number;
  presets: Preset[];
  fqnOf: (path: string) => string;
  moduleOf: (path: string) => string;
}

interface ModuleSpec {
  id: string;
  blurb: string;
  services: string[];
  models: string[];
}

const MODULES: ModuleSpec[] = [
  {
    id: 'customers',
    blurb: 'Registration, authentication and customer profiles.',
    services: ['Registration', 'Authentication', 'Profile', 'Address', 'Preferences', 'Loyalty', 'Consent', 'Segmentation'],
    models: ['Customer', 'Account', 'Credential', 'PostalAddress', 'Preference', 'LoyaltyTier'],
  },
  {
    id: 'catalog',
    blurb: 'Products, pricing and search.',
    services: ['ProductSearch', 'Pricing', 'Category', 'Promotion', 'Review', 'Recommendation', 'Media', 'Availability'],
    models: ['Product', 'Sku', 'Price', 'Brand', 'ProductCategory', 'ProductReview'],
  },
  {
    id: 'inventory',
    blurb: 'Stock levels, reservations and warehouses.',
    services: ['StockLevel', 'Reservation', 'Warehouse', 'Replenishment', 'Allocation', 'Audit', 'Transfer', 'Forecast'],
    models: ['StockItem', 'StockReservation', 'WarehouseSite', 'Batch', 'BinLocation', 'Shortage'],
  },
  {
    id: 'orders',
    blurb: 'Carts, checkout and order lifecycle.',
    services: ['OrderPlacement', 'Cart', 'Checkout', 'OrderHistory', 'Cancellation', 'Returns', 'Fulfilment', 'OrderTracking'],
    models: ['Order', 'OrderLine', 'ShoppingCart', 'CheckoutSession', 'ReturnRequest', 'OrderNote'],
  },
  {
    id: 'payments',
    blurb: 'Authorisation, capture, refunds and fraud checks.',
    services: ['Authorisation', 'Capture', 'Refund', 'Fraud', 'Tokenisation', 'Reconciliation', 'Settlement', 'Chargeback'],
    models: ['Payment', 'Card', 'Money', 'Transaction', 'PaymentMethod', 'Receipt'],
  },
  {
    id: 'shipping',
    blurb: 'Carriers, rates, labels and delivery.',
    services: ['CarrierSelection', 'RateQuote', 'LabelPrinting', 'ParcelTracking', 'Delivery', 'Customs', 'Pickup', 'RouteOptimisation'],
    models: ['Shipment', 'Parcel', 'Carrier', 'Rate', 'DeliverySlot', 'Manifest'],
  },
  {
    id: 'notifications',
    blurb: 'Email, SMS and push messages.',
    services: ['EmailDispatch', 'SmsDispatch', 'PushDispatch', 'TemplateRendering', 'SubscriptionManagement', 'DigestBuilder', 'RateLimiting', 'Unsubscribe'],
    models: ['Notification', 'MessageTemplate', 'Channel', 'Recipient', 'Subscription', 'DeliveryLog'],
  },
  {
    id: 'billing',
    blurb: 'Invoices, tax and credit notes.',
    services: ['InvoiceGeneration', 'TaxCalculation', 'Dunning', 'CreditNote', 'Statement', 'Proration', 'Currency', 'Ledger'],
    models: ['Invoice', 'TaxRate', 'InvoiceLine', 'CreditMemo', 'LedgerEntry', 'BillingCycle'],
  },
  {
    id: 'reporting',
    blurb: 'Sales reports, dashboards and exports.',
    services: ['SalesReport', 'Revenue', 'Cohort', 'Export', 'Dashboard', 'ReportScheduling', 'AnomalyDetection', 'Funnel'],
    models: ['Report', 'Metric', 'Dimension', 'TimeRange', 'CohortGroup', 'Widget'],
  },
];

const FEATURE_AREAS: { id: string; title: string; scenarios: string[]; runner: string }[] = [
  {
    id: 'checkout',
    title: 'Checkout',
    scenarios: ['PlaceOrder', 'GuestCheckout', 'ApplyPromotion', 'LoyaltyRedemption', 'TaxByRegion', 'FraudReview'],
    runner: 'CheckoutCucumberIT',
  },
  {
    id: 'fulfilment',
    title: 'Fulfilment',
    scenarios: ['OutOfStock', 'MultiWarehouseAllocation', 'CarrierFallback', 'DeliveryReschedule', 'CancelBeforeShipment', 'ReturnWithinWindow'],
    runner: 'FulfilmentCucumberIT',
  },
  {
    id: 'back-office',
    title: 'Back office',
    scenarios: ['PartialRefund', 'InvoiceDunning', 'SubscriptionRenewal', 'EmailDigest', 'RevenueExport', 'ErasureRequest'],
    runner: 'RunBackOfficeFeatures',
  },
];

const IT_SUFFIXES = ['IT', 'ITTest', 'IntegrationTest'];

const kebab = (name: string) => name.replace(/([a-z0-9])([A-Z])/g, '$1-$2').toLowerCase();
const sentence = (name: string) => name.replace(/([a-z0-9])([A-Z])/g, '$1 $2').toLowerCase();

const ROOT_PACKAGE = 'com.acme.shop';

const camel = (name: string) => name.charAt(0).toLowerCase() + name.slice(1);
const pkgOf = (moduleId: string) => `${ROOT_PACKAGE}.${moduleId.replace(/-/g, '')}`;
const dirOf = (pkg: string) => pkg.replace(/\./g, '/');
const javaPath = (moduleId: string, source: 'main' | 'test', pkg: string, type: string) =>
  `${moduleId}/src/${source}/java/${dirOf(pkg)}/${type}.java`;
const configType = (moduleId: string) =>
  moduleId.split('-').map((p) => p.charAt(0).toUpperCase() + p.slice(1)).join('') + 'ModuleConfig';
const propertiesType = (moduleId: string) =>
  moduleId.split('-').map((p) => p.charAt(0).toUpperCase() + p.slice(1)).join('') + 'Properties';
const unit = (source: string[]) => source.join('\n') + '\n';

export function generateProject(): Project {
  const files: ProjectFile[] = [];
  const add = (path: string, kind: FileKind, content: string) => files.push({ path, kind, content });

  const typeIndex = new Map<string, { pkg: string; module: string }>();
  MODULES.forEach((m) => {
    m.services.forEach((s) => typeIndex.set(`${s}Service`, { pkg: pkgOf(m.id), module: m.id }));
    m.models.forEach((n) => typeIndex.set(n, { pkg: pkgOf(m.id), module: m.id }));
  });
  const importOf = (type: string) => `import ${typeIndex.get(type)!.pkg}.${type};`;

  add('settings.gradle', 'build', unit([
    "rootProject.name = 'acme-shop'",
    '',
    ...MODULES.map((m) => `include '${m.id}'`),
    "include 'shop-app'",
    "include 'e2e-tests'",
  ]));
  add('build.gradle', 'build', unit([
    'plugins {',
    "    id 'java'",
    "    id 'org.springframework.boot' version '3.3.4' apply false",
    '}',
    '',
    'subprojects {',
    "    apply plugin: 'java'",
    '    repositories { mavenCentral() }',
    '    java { toolchain { languageVersion = JavaLanguageVersion.of(21) } }',
    "    tasks.withType(Test).configureEach { useJUnitPlatform() }",
    '}',
  ]));
  add('gradle.properties', 'build', unit(['org.gradle.parallel=true', 'org.gradle.caching=true']));
  add('README.md', 'docs', unit([
    '# Acme Shop',
    '',
    'An online shop split into one Gradle module per business area.',
    '',
    '## Modules',
    '',
    ...MODULES.map((m) => `- \`${m.id}\`: ${m.blurb}`),
    '- `shop-app`: the Spring Boot application that wires every module together.',
    '- `e2e-tests`: end-to-end shopping scenarios.',
  ]));
  add('docs/runbook.md', 'docs', unit([
    '# Release runbook',
    '',
    '1. Confirm the pipeline is green on master.',
    '2. Run the smoke tests against staging.',
    '3. Roll out to production and watch the error rate.',
  ]));

  MODULES.forEach((m, mi) => {
    const pkg = pkgOf(m.id);
    const previous = mi > 0 ? MODULES[mi - 1] : undefined;

    add(`${m.id}/build.gradle`, 'build', unit([
      'dependencies {',
      ...(previous ? [`    implementation project(':${previous.id}')`] : []),
      "    implementation 'org.springframework.boot:spring-boot-starter'",
      "    testImplementation 'org.springframework.boot:spring-boot-starter-test'",
      '}',
    ]));
    add(`${m.id}/README.md`, 'docs', unit([`# ${m.id}`, '', m.blurb]));

    m.models.forEach((model, i) => {
      const related = i % 2 === 1 ? m.models[i - 1] : undefined;
      add(javaPath(m.id, 'main', pkg, model), 'production', unit([
        `package ${pkg};`,
        '',
        'public class ' + model + ' {',
        '',
        '    private final String id;',
        ...(related ? [`    private final ${related} related;`] : []),
        '',
        `    public ${model}(String id${related ? `, ${related} related` : ''}) {`,
        '        this.id = id;',
        ...(related ? ['        this.related = related;'] : []),
        '    }',
        '',
        '    public String id() {',
        '        return id;',
        '    }',
        ...(related
          ? ['', `    public ${related} related() {`, '        return related;', '    }']
          : []),
        '}',
      ]));
      add(javaPath(m.id, 'test', pkg, `${model}Test`), 'test', unit([
        `package ${pkg};`,
        '',
        'import org.junit.jupiter.api.Test;',
        '',
        'import static org.junit.jupiter.api.Assertions.assertEquals;',
        '',
        `class ${model}Test {`,
        '',
        '    @Test',
        '    void exposesItsId() {',
        `        ${model} subject = new ${model}("${model.toUpperCase().slice(0, 3)}-1"${related ? ', null' : ''});`,
        `        assertEquals("${model.toUpperCase().slice(0, 3)}-1", subject.id());`,
        '    }',
        '}',
      ]));
    });

    m.services.forEach((service, i) => {
      const iface = `${service}Service`;
      const impl = `Default${iface}`;
      const subject = m.models[i % m.models.length];
      const sibling = i % 2 === 1 ? `${m.services[i - 1]}Service` : undefined;
      const upstream = i === 0 && previous && mi % 3 !== 0 ? `${previous.services[0]}Service` : undefined;
      const collaborator = sibling ?? upstream;

      add(javaPath(m.id, 'main', pkg, iface), 'production', unit([
        `package ${pkg};`,
        '',
        `public interface ${iface} {`,
        '',
        `    boolean verify(${subject} subject);`,
        '}',
      ]));
      add(javaPath(m.id, 'main', pkg, impl), 'production', unit([
        `package ${pkg};`,
        '',
        ...(upstream ? [importOf(upstream), ''] : []),
        'import org.springframework.beans.factory.annotation.Autowired;',
        'import org.springframework.stereotype.Service;',
        '',
        '@Service',
        `public class ${impl} implements ${iface} {`,
        '',
        ...(collaborator ? ['    @Autowired(required = false)', `    private ${collaborator} ${camel(collaborator)};`, ''] : []),
        '    @Override',
        `    public boolean verify(${subject} subject) {`,
        '        return subject != null && subject.id() != null;',
        '    }',
        '}',
      ]));
      add(javaPath(m.id, 'test', pkg, `${impl}Test`), 'test', unit([
        `package ${pkg};`,
        '',
        'import org.junit.jupiter.api.Test;',
        '',
        'import static org.junit.jupiter.api.Assertions.assertFalse;',
        '',
        `class ${impl}Test {`,
        '',
        `    private final ${iface} subject = new ${impl}();`,
        '',
        '    @Test',
        '    void rejectsAMissingSubject() {',
        '        assertFalse(subject.verify(null));',
        '    }',
        '}',
      ]));
      const itType = `${iface.replace(/Service$/, '')}Service${IT_SUFFIXES[(mi + i) % IT_SUFFIXES.length]}`;
      add(javaPath(m.id, 'test', pkg, itType), 'integration', unit([
        `package ${pkg};`,
        '',
        'import org.junit.jupiter.api.Test;',
        'import org.springframework.beans.factory.annotation.Autowired;',
        'import org.springframework.boot.test.context.SpringBootTest;',
        '',
        'import static org.junit.jupiter.api.Assertions.assertNotNull;',
        '',
        `@SpringBootTest(classes = ${configType(m.id)}.class)`,
        `class ${itType} {`,
        '',
        '    @Autowired',
        `    private ${iface} service;`,
        '',
        '    @Test',
        '    void contextProvidesTheService() {',
        '        assertNotNull(service);',
        '    }',
        '}',
      ]));
    });

    const first = m.services[0];
    add(javaPath(m.id, 'main', pkg, propertiesType(m.id)), 'config', unit([
      `package ${pkg};`,
      '',
      'import org.springframework.boot.context.properties.ConfigurationProperties;',
      '',
      `@ConfigurationProperties(prefix = "shop.${m.id}")`,
      `public class ${propertiesType(m.id)} {`,
      '',
      '    private boolean enabled = true;',
      '    private int timeoutSeconds = 30;',
      '',
      '    public boolean isEnabled() {',
      '        return enabled;',
      '    }',
      '',
      '    public void setEnabled(boolean enabled) {',
      '        this.enabled = enabled;',
      '    }',
      '',
      '    public int getTimeoutSeconds() {',
      '        return timeoutSeconds;',
      '    }',
      '',
      '    public void setTimeoutSeconds(int timeoutSeconds) {',
      '        this.timeoutSeconds = timeoutSeconds;',
      '    }',
      '}',
    ]));
    add(javaPath(m.id, 'main', pkg, configType(m.id)), 'config', unit([
      `package ${pkg};`,
      '',
      'import org.springframework.boot.context.properties.EnableConfigurationProperties;',
      'import org.springframework.context.annotation.Bean;',
      'import org.springframework.context.annotation.Configuration;',
      '',
      '@Configuration',
      `@EnableConfigurationProperties(${propertiesType(m.id)}.class)`,
      `public class ${configType(m.id)} {`,
      '',
      '    @Bean',
      `    public ${first}Service ${camel(first)}Service() {`,
      `        return new Default${first}Service();`,
      '    }',
      '}',
    ]));
    add(javaPath(m.id, 'test', pkg, `${configType(m.id)}Test`), 'test', unit([
      `package ${pkg};`,
      '',
      'import org.junit.jupiter.api.Test;',
      '',
      'import static org.junit.jupiter.api.Assertions.assertNotNull;',
      '',
      `class ${configType(m.id)}Test {`,
      '',
      '    @Test',
      '    void exposesTheFirstService() {',
      `        assertNotNull(new ${configType(m.id)}().${camel(first)}Service());`,
      '    }',
      '}',
    ]));
  });

  const notificationsPkg = pkgOf('notifications');
  add(javaPath('notifications', 'main', notificationsPkg, 'RateLimiter'), 'production', unit([
    `package ${notificationsPkg};`,
    '',
    'public class RateLimiter {',
    '',
    '    private final String name;',
    '    private final int permitsPerMinute;',
    '    private int used;',
    '',
    '    public RateLimiter(String name, int permitsPerMinute) {',
    '        this.name = name;',
    '        this.permitsPerMinute = permitsPerMinute;',
    '    }',
    '',
    '    public String name() {',
    '        return name;',
    '    }',
    '',
    '    public synchronized boolean tryAcquire() {',
    '        if (used >= permitsPerMinute) {',
    '            return false;',
    '        }',
    '        used++;',
    '        return true;',
    '    }',
    '}',
  ]));
  add(javaPath('notifications', 'main', notificationsPkg, 'RateLimiterFactory'), 'production', unit([
    `package ${notificationsPkg};`,
    '',
    'public class RateLimiterFactory {',
    '',
    '    public RateLimiter create(String name, int permitsPerMinute) {',
    '        return new RateLimiter(name, permitsPerMinute);',
    '    }',
    '}',
  ]));
  add(javaPath('notifications', 'main', notificationsPkg, 'NotificationsRateLimitConfig'), 'config', unit([
    `package ${notificationsPkg};`,
    '',
    'import org.springframework.context.annotation.Bean;',
    'import org.springframework.context.annotation.Configuration;',
    '',
    '@Configuration',
    'public class NotificationsRateLimitConfig {',
    '',
    '    @Bean',
    '    public RateLimiterFactory rateLimiterFactory() {',
    '        return new RateLimiterFactory();',
    '    }',
    '',
    '    @Bean',
    '    public RateLimiter emailRateLimiter(RateLimiterFactory factory) {',
    '        return factory.create("email", 60);',
    '    }',
    '}',
  ]));
  add(javaPath('notifications', 'main', notificationsPkg, 'EmailSender'), 'production', unit([
    `package ${notificationsPkg};`,
    '',
    'import org.springframework.stereotype.Component;',
    '',
    '@Component',
    'public class EmailSender {',
    '',
    '    private final RateLimiter rateLimiter;',
    '',
    '    public EmailSender(RateLimiter rateLimiter) {',
    '        this.rateLimiter = rateLimiter;',
    '    }',
    '',
    '    public boolean send(String recipient) {',
    '        return recipient != null && rateLimiter.tryAcquire();',
    '    }',
    '}',
  ]));
  add(javaPath('notifications', 'test', notificationsPkg, 'EmailSenderTest'), 'test', unit([
    `package ${notificationsPkg};`,
    '',
    'import org.junit.jupiter.api.Test;',
    '',
    'import static org.junit.jupiter.api.Assertions.assertFalse;',
    'import static org.junit.jupiter.api.Assertions.assertTrue;',
    '',
    'class EmailSenderTest {',
    '',
    '    @Test',
    '    void sendsWhilePermitsRemain() {',
    '        EmailSender sender = new EmailSender(new RateLimiter("email", 1));',
    '        assertTrue(sender.send("ada@example.com"));',
    '        assertFalse(sender.send("ada@example.com"));',
    '    }',
    '}',
  ]));
  add(javaPath('notifications', 'test', notificationsPkg, 'NotificationsTestApplication'), 'support', unit([
    `package ${notificationsPkg};`,
    '',
    'import org.springframework.boot.autoconfigure.SpringBootApplication;',
    '',
    '@SpringBootApplication',
    'class NotificationsTestApplication {',
    '}',
  ]));
  add(javaPath('notifications', 'test', notificationsPkg, 'EmailSenderIT'), 'integration', unit([
    `package ${notificationsPkg};`,
    '',
    'import org.junit.jupiter.api.Test;',
    'import org.springframework.beans.factory.annotation.Autowired;',
    'import org.springframework.boot.test.context.SpringBootTest;',
    '',
    'import static org.junit.jupiter.api.Assertions.assertTrue;',
    '',
    '@SpringBootTest(classes = NotificationsTestApplication.class)',
    'class EmailSenderIT {',
    '',
    '    @Autowired',
    '    private EmailSender sender;',
    '',
    '    @Test',
    '    void sendsThroughTheRateLimiterBean() {',
    '        assertTrue(sender.send("ada@example.com"));',
    '    }',
    '}',
  ]));

  const appPackage = `${ROOT_PACKAGE}.app`;
  add('shop-app/build.gradle', 'build', unit([
    'dependencies {',
    ...MODULES.map((m) => `    implementation project(':${m.id}')`),
    "    implementation 'org.springframework.boot:spring-boot-starter-web'",
    "    testImplementation 'org.springframework.boot:spring-boot-starter-test'",
    '}',
  ]));
  add(javaPath('shop-app', 'main', appPackage, 'ShopApplication'), 'config', unit([
    `package ${appPackage};`,
    '',
    ...MODULES.map((m) => `import ${pkgOf(m.id)}.${configType(m.id)};`),
    'import org.springframework.boot.SpringApplication;',
    'import org.springframework.boot.autoconfigure.SpringBootApplication;',
    'import org.springframework.context.annotation.Import;',
    '',
    '@SpringBootApplication',
    `@Import({${MODULES.map((m) => configType(m.id) + '.class').join(', ')}})`,
    'public class ShopApplication {',
    '',
    '    public static void main(String[] args) {',
    '        SpringApplication.run(ShopApplication.class, args);',
    '    }',
    '}',
  ]));
  add(javaPath('shop-app', 'main', appPackage, 'StorefrontFacade'), 'production', unit([
    `package ${appPackage};`,
    '',
    ...MODULES.map((m) => importOf(`${m.services[0]}Service`)),
    'import org.springframework.beans.factory.annotation.Autowired;',
    'import org.springframework.stereotype.Component;',
    '',
    '@Component',
    'public class StorefrontFacade {',
    '',
    ...MODULES.flatMap((m) => ['    @Autowired', `    private ${m.services[0]}Service ${camel(m.services[0])};`, '']),
    '    public boolean ready() {',
    `        return ${MODULES.map((m) => `${camel(m.services[0])} != null`).join('\n            && ')};`,
    '    }',
    '}',
  ]));
  add(javaPath('shop-app', 'test', appPackage, 'StorefrontFacadeTest'), 'test', unit([
    `package ${appPackage};`,
    '',
    'import org.junit.jupiter.api.Test;',
    '',
    'import static org.junit.jupiter.api.Assertions.assertFalse;',
    '',
    'class StorefrontFacadeTest {',
    '',
    '    @Test',
    '    void isNotReadyWithoutWiring() {',
    '        assertFalse(new StorefrontFacade().ready());',
    '    }',
    '}',
  ]));
  add(javaPath('shop-app', 'test', appPackage, 'ShopApplicationIT'), 'integration', unit([
    `package ${appPackage};`,
    '',
    'import org.junit.jupiter.api.Test;',
    'import org.springframework.boot.test.context.SpringBootTest;',
    '',
    '@SpringBootTest',
    'class ShopApplicationIT {',
    '',
    '    @Test',
    '    void contextLoads() {',
    '    }',
    '}',
  ]));
  add('shop-app/src/main/resources/application.yml', 'config', unit([
    'spring:',
    '  application:',
    '    name: shop',
    'server:',
    '  port: 8080',
    'shop:',
    ...MODULES.flatMap((m) => [`  ${m.id}:`, '    enabled: true', '    timeout-seconds: 30']),
  ]));
  add('shop-app/src/main/resources/application-prod.yml', 'config', unit([
    'spring:',
    '  application:',
    '    name: shop-prod',
    'server:',
    '  port: 443',
    '  ssl:',
    '    enabled: true',
  ]));

  add('e2e-tests/build.gradle', 'build', unit([
    'dependencies {',
    "    testImplementation project(':shop-app')",
    ...MODULES.map((m) => `    testImplementation project(':${m.id}')`),
    "    testImplementation 'org.springframework.boot:spring-boot-starter-test'",
    "    testImplementation 'org.springframework.boot:spring-boot-starter-web'",
    "    testImplementation 'io.cucumber:cucumber-java:7.20.1'",
    "    testImplementation 'io.cucumber:cucumber-spring:7.20.1'",
    "    testImplementation 'io.cucumber:cucumber-junit-platform-engine:7.20.1'",
    "    testImplementation 'org.junit.platform:junit-platform-suite:1.11.4'",
    '}',
  ]));
  const e2ePackage = `${ROOT_PACKAGE}.e2e`;
  const e2eRoot = 'e2e-tests/src/test';
  FEATURE_AREAS.forEach((area, ai) => {
    const steps = `${area.id.split('-').map((p) => p.charAt(0).toUpperCase() + p.slice(1)).join('')}Steps`;
    const client = steps.replace(/Steps$/, 'Client');
    const primary = MODULES[(ai * 3 + 1) % MODULES.length];
    const primaryService = `${primary.services[0]}Service`;
    const primaryModel = primary.models[0];

    area.scenarios.forEach((scenario) => {
      add(`${e2eRoot}/resources/features/${area.id}/${kebab(scenario)}.feature`, 'feature', unit([
        `Feature: ${sentence(scenario).replace(/^./, (c) => c.toUpperCase())}`,
        '',
        `  Scenario: ${sentence(scenario).replace(/^./, (c) => c.toUpperCase())}`,
        `    Given the "${kebab(scenario)}" precondition is set up`,
        `    When the "${kebab(scenario)}" flow runs`,
        `    Then the "${kebab(scenario)}" outcome is recorded`,
      ]));
    });

    add(javaPath('e2e-tests', 'test', `${e2ePackage}.steps`, steps), 'support', unit([
      `package ${e2ePackage}.steps;`,
      '',
      `import ${e2ePackage}.client.${client};`,
      importOf(primaryService),
      'import io.cucumber.java.en.Given;',
      'import io.cucumber.java.en.Then;',
      'import io.cucumber.java.en.When;',
      'import org.springframework.beans.factory.annotation.Autowired;',
      '',
      'import static org.junit.jupiter.api.Assertions.assertNotNull;',
      'import static org.junit.jupiter.api.Assertions.assertTrue;',
      '',
      `public class ${steps} {`,
      '',
      '    @Autowired',
      `    private ${client} client;`,
      '',
      '    @Autowired',
      `    private ${primaryService} ${camel(primaryService)};`,
      '',
      '    @Given("the {string} precondition is set up")',
      '    public void precondition(String flow) {',
      '        client.prepare(flow);',
      '    }',
      '',
      '    @When("the {string} flow runs")',
      '    public void flowRuns(String flow) {',
      '        client.run(flow);',
      '    }',
      '',
      '    @Then("the {string} outcome is recorded")',
      '    public void outcomeRecorded(String flow) {',
      `        assertNotNull(${camel(primaryService)});`,
      '        assertTrue(client.outcomeRecorded(flow));',
      '    }',
      '}',
    ]));

    add(javaPath('e2e-tests', 'test', `${e2ePackage}.client`, client), 'support', unit([
      `package ${e2ePackage}.client;`,
      '',
      importOf(primaryModel),
      'import org.springframework.web.client.RestClient;',
      '',
      `public class ${client} {`,
      '',
      '    private final RestClient restClient;',
      '    private final String baseUrl;',
      '',
      `    public ${client}(RestClient restClient, String baseUrl) {`,
      '        this.restClient = restClient;',
      '        this.baseUrl = baseUrl;',
      '    }',
      '',
      '    public void prepare(String flow) {',
      `        restClient.post().uri(baseUrl + "/e2e/${area.id}/{flow}/prepare", flow).retrieve().toBodilessEntity();`,
      '    }',
      '',
      '    public void run(String flow) {',
      `        restClient.post().uri(baseUrl + "/e2e/${area.id}/{flow}/run", flow).retrieve().toBodilessEntity();`,
      '    }',
      '',
      '    public boolean outcomeRecorded(String flow) {',
      `        ${primaryModel} outcome = restClient.get().uri(baseUrl + "/e2e/${area.id}/{flow}/outcome", flow)`,
      `                .retrieve().body(${primaryModel}.class);`,
      '        return outcome != null && outcome.id() != null;',
      '    }',
      '}',
    ]));

    const runnerClass = area.runner;
    add(javaPath('e2e-tests', 'test', e2ePackage, runnerClass), 'e2e', unit([
      `package ${e2ePackage};`,
      '',
      'import org.junit.platform.suite.api.ConfigurationParameter;',
      'import org.junit.platform.suite.api.IncludeEngines;',
      'import org.junit.platform.suite.api.SelectClasspathResource;',
      'import org.junit.platform.suite.api.Suite;',
      '',
      'import static io.cucumber.junit.platform.engine.Constants.GLUE_PROPERTY_NAME;',
      '',
      '@Suite',
      '@IncludeEngines("cucumber")',
      `@SelectClasspathResource("features/${area.id}")`,
      `@ConfigurationParameter(key = GLUE_PROPERTY_NAME, value = "${e2ePackage}.steps")`,
      `public class ${runnerClass} {`,
      '}',
    ]));
  });

  const ordered = [...files].sort((a, b) => a.path.localeCompare(b.path));
  const tests = ordered.filter((f) => f.path.endsWith('.java') && (f.kind === 'test' || f.kind === 'integration' || f.kind === 'e2e'));

  const fqnOf = (path: string) =>
    path.replace(/^.*?\/src\/(?:main|test)\/java\//, '').replace(/\.java$/, '').replace(/\//g, '.');
  const moduleOf = (path: string) => (path.includes('/') ? path.slice(0, path.indexOf('/')) : '');

  const at = (module: string, type: string, source: 'main' | 'test' = 'main') =>
    javaPath(module, source, pkgOf(module), type);
  const presets: Preset[] = [
    { id: 'model', title: 'Change a plain class', hint: 'A model with its own ReceiptTest', files: [at('payments', 'Receipt')] },
    { id: 'interface', title: 'Change an interface', hint: 'Selects the implementation test and the classes that use it', files: [at('payments', 'CaptureService')] },
    { id: 'impl', title: 'Change an implementation', hint: 'DefaultFraudService and its test', files: [at('payments', 'DefaultFraudService')] },
    { id: 'core', title: 'Change a wired-in service', hint: 'Registered as a bean, so every integration test loads it', files: [at('orders', 'OrderPlacementService')] },
    { id: 'config', title: 'Change a @Configuration class', hint: 'Triggers Spring escalation', files: [at('payments', 'PaymentsModuleConfig')] },
    {
      id: 'bean',
      title: 'Change a @Bean method',
      hint: 'EmailSender gets its RateLimiter by constructor injection and no test names the config class',
      files: [at('notifications', 'NotificationsRateLimitConfig')],
    },
    { id: 'app', title: 'Change the @SpringBootApplication', hint: 'The widest blast radius', files: [javaPath('shop-app', 'main', `${ROOT_PACKAGE}.app`, 'ShopApplication')] },
    { id: 'yaml', title: 'Change application.yml', hint: 'A resource file, no Java', files: ['shop-app/src/main/resources/application.yml'] },
    { id: 'build', title: 'Change build.gradle', hint: 'A build script', files: ['build.gradle'] },
    {
      id: 'e2e',
      title: 'Change the e2e module',
      hint: 'A feature, its steps and a runner. Out of scope in build.gradle',
      files: [
        'e2e-tests/src/test/resources/features/checkout/place-order.feature',
        javaPath('e2e-tests', 'test', `${ROOT_PACKAGE}.e2e.steps`, 'CheckoutSteps'),
        javaPath('e2e-tests', 'test', `${ROOT_PACKAGE}.e2e`, 'CheckoutCucumberIT'),
      ],
    },
    { id: 'docs', title: 'Change docs only', hint: 'README and runbook', files: ['README.md', 'docs/runbook.md'] },
    {
      id: 'multi',
      title: 'Change three modules',
      hint: 'customers, inventory and shipping',
      files: [at('customers', 'Customer'), at('inventory', 'ReservationService'), at('shipping', 'RateQuoteService')],
    },
  ];

  const modules = [...MODULES.map((m) => m.id), 'shop-app', 'e2e-tests'];

  return { files: ordered, tests, modules, moduleCount: modules.length, presets, fqnOf, moduleOf };
}

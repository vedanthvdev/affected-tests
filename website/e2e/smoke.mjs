import { spawn } from 'node:child_process';
import { mkdirSync } from 'node:fs';
import { chromium } from 'playwright';

const PORT = 4173;
const SHOTS = process.env.SHOTS ?? '';
const server = spawn('npx', ['vite', 'preview', '--port', String(PORT), '--strictPort'], { stdio: 'ignore' });
const stop = () => server.kill();
process.on('exit', stop);

const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
const failures = [];
const check = (name, ok, detail = '') => {
  console.log(`${ok ? 'PASS' : 'FAIL'}  ${name}${ok ? '' : `  ${detail}`}`);
  if (!ok) failures.push(name);
};
const shot = async (page, name) => {
  if (!SHOTS) return;
  mkdirSync(SHOTS, { recursive: true });
  await page.screenshot({ path: `${SHOTS}/${name}.png` });
};

async function waitForServer() {
  for (let i = 0; i < 50; i++) {
    try {
      if ((await fetch(`http://localhost:${PORT}/`)).ok) return;
    } catch {}
    await sleep(200);
  }
  throw new Error('preview server did not start');
}

const browser = await chromium.launch();
try {
  await waitForServer();
  const page = await browser.newPage({ viewport: { width: 1440, height: 900 } });
  const errors = [];
  page.on('pageerror', (e) => errors.push(e.message));
  await page.goto(`http://localhost:${PORT}/`);
  await page.waitForTimeout(2600);
  await shot(page, '01-hero');

  await page.waitForSelector('.status.ready', { timeout: 180000 });
  check('engine becomes ready', true);

  const navLinks = await page.locator('.nav .nav-link').evaluateAll((els) => els.map((e) => [e.textContent.trim(), e.getAttribute('href')]));
  const hrefOf = (label) => navLinks.find(([text]) => text === label)?.[1];
  check('nav links to the docs', hrefOf('Docs') === './docs/', JSON.stringify(navLinks));
  check('nav links to the Gradle plugin portal', hrefOf('Gradle Plugin') === 'https://plugins.gradle.org/plugin/io.github.vedanthvdev.affectedtests', JSON.stringify(navLinks));
  check('nav links to Maven Central', hrefOf('Maven Central') === 'https://central.sonatype.com/artifact/io.github.vedanthvdev/affected-tests-gradle', JSON.stringify(navLinks));
  const docsPage = await browser.newPage();
  for (const [path, heading] of [['docs/', 'Affected Tests documentation'], ['docs/spring/', 'Spring and @Bean changes'], ['docs/configuration/', 'Configuration']]) {
    const response = await docsPage.goto(`http://localhost:${PORT}/${path}`);
    check(`docs page ${path} loads`, response?.ok() === true && (await docsPage.locator('h1').first().innerText()) === heading, path);
  }
  check('docs pages are crawlable', (await docsPage.locator('link[rel=canonical]').getAttribute('href')) === 'https://vedanthvdev.github.io/affected-tests/docs/configuration/');
  for (const path of ['docs/', 'docs/decision-model/']) {
    await docsPage.goto(`http://localhost:${PORT}/${path}`, { waitUntil: 'networkidle' });
    const tree = await docsPage.locator('img[src$="decision-tree.svg"]').evaluate((img) => img.naturalWidth);
    check(`docs page ${path} shows the decision tree`, tree > 0, String(tree));
  }
  await docsPage.close();

  await page.locator('#payload').scrollIntoViewIfNeeded();
  await page.waitForTimeout(900);
  await shot(page, '02-explorer');

  await page.getByRole('button', { name: /Change a plain class/ }).click();
  check('preset adds one changed file', (await page.locator('.changed-item').count()) === 1);

  await page.locator('.row.dir', { hasText: 'payments' }).first().click();
  await page.waitForTimeout(500);
  await shot(page, '03-tree-open');

  check('top-level folders are labelled as Gradle modules', (await page.locator('.mod-badge').count()) === 11, String(await page.locator('.mod-badge').count()));
  await page.getByLabel('Search files').fill('Receipt.java');
  await page.waitForTimeout(500);
  await shot(page, '03a-search');
  await page.locator('.row.file', { hasText: 'Receipt.java' }).locator('.row-open').click();
  await page.waitForSelector('.drawer');
  await page.waitForTimeout(900);
  await shot(page, '03b-drawer');
  check('drawer shows the file source', (await page.locator('.drawer .code').innerText()).includes('class Receipt'));
  await page.keyboard.press('Escape');
  await page.waitForSelector('.drawer', { state: 'detached' });
  await page.getByLabel('Search files').fill('');

  await page.locator('#parameters').scrollIntoViewIfNeeded();
  await page.waitForTimeout(1200);
  const deckText = await page.locator('.deck').first().innerText();
  check('mode default shown from the engine', /mode\s*=\s*"auto"/.test(deckText), deckText);
  check('transitive depth default shown from the engine', /transitiveDepth\s*=\s*4/.test(deckText), deckText);
  const demoSnippet = await page.locator('.snippet .code').innerText();
  check('build.gradle starts with the demo e2e setting and explains it', /Not a default/.test(demoSnippet) && /outOfScopeTestDirs = \["e2e-tests\/\*\*"\]/.test(demoSnippet), demoSnippet);
  await shot(page, '04-settings');

  await page.getByRole('button', { name: /Advanced settings/ }).click();
  await page.waitForTimeout(1200);
  const advancedCards = await page.locator('.card').count();
  check('advanced reveals the remaining cards', advancedCards === 10, String(advancedCards));
  await shot(page, '05-advanced');

  await page.locator('.card', { hasText: 'Core 01' }).click();
  await page.waitForSelector('.sheet');
  await page.waitForTimeout(700);
  await shot(page, '06-sheet');
  await page.getByRole('radio', { name: 'CI', exact: true }).click();
  await page.waitForTimeout(300);
  await page.getByRole('button', { name: 'Reset' }).click();
  await page.getByRole('radio', { name: 'CI', exact: true }).click();
  await page.keyboard.press('Escape');
  await page.waitForSelector('.sheet', { state: 'detached' });
  await page.waitForTimeout(400);
  const snippet = await page.locator('.snippet .code').innerText();
  check('build.gradle snippet reflects the changed setting', /mode = "ci"/.test(snippet), snippet);
  await shot(page, '06b-snippet');
  await page.locator('.card', { hasText: 'Core 01' }).click();
  await page.getByRole('button', { name: 'Reset' }).click();
  await page.keyboard.press('Escape');
  await page.waitForSelector('.sheet', { state: 'detached' });
  await page.waitForTimeout(400);
  check('resetting empties the snippet', !/mode = /.test(await page.locator('.snippet .code').innerText()));

  await page.locator('.launch .btn').click();
  await page.waitForSelector('.count-num');
  await shot(page, '07-countdown');
  await page.waitForSelector('.big .num', { timeout: 60000 });
  await page.waitForTimeout(3200);
  await shot(page, '08-result');
  const verdict = await page.locator('.big .unit b').innerText();
  const number = Number((await page.locator('.big .num').innerText()).trim());
  check('selection verdict', /selected tests/i.test(verdict), verdict);
  check('a single model selects a small number of tests', number >= 1 && number <= 12, String(number));

  check('timing note is shown', (await page.locator('.timing-note').innerText()).includes('warm JVM'));
  check('constellation explains modules', (await page.locator('.constellation-note').innerText()).includes('Gradle module'));
  await page.getByRole('button', { name: /^Explain$/ }).click();
  await page.waitForTimeout(500);
  const explain = await page.locator('pre.explain').innerText();
  check('explain output mentions the changed file', explain.includes('Receipt.java'), explain.slice(0, 400));
  await shot(page, '09-explain');

  await page.getByRole('button', { name: /Back to project/ }).click();
  await page.waitForSelector('.mission', { state: 'detached' });

  await page.getByRole('button', { name: /Change the @SpringBootApplication/ }).click();
  await page.locator('.launch .btn').click();
  await page.waitForSelector('.big .num', { timeout: 60000 });
  await page.waitForTimeout(3200);
  const fullVerdict = await page.locator('.big .unit b').innerText();
  check('application change runs the full suite', /full suite/i.test(fullVerdict), fullVerdict);
  await shot(page, '10-full-suite');
  await page.getByRole('button', { name: /Back to project/ }).click();
  await page.waitForSelector('.mission', { state: 'detached' });

  await page.getByRole('button', { name: /^Clear$/ }).click();
  await page.locator('.launch .btn').click();
  await page.waitForSelector('.big .num', { timeout: 60000 });
  await page.waitForTimeout(2200);
  const emptyVerdict = await page.locator('.big .unit b').innerText();
  check('empty diff is skipped', /skipped/i.test(emptyVerdict), emptyVerdict);
  await page.getByRole('button', { name: /Back to project/ }).click();
  await page.waitForSelector('.mission', { state: 'detached' });

  const runAndRead = async () => {
    await page.locator('.launch .btn').click();
    await page.waitForSelector('.big .num', { timeout: 60000 });
    await page.waitForTimeout(2800);
    const verdictText = await page.locator('.big .unit b').innerText();
    const count = Number((await page.locator('.big .num').innerText()).trim());
    await page.getByRole('button', { name: /^Explain$/ }).click();
    await page.waitForTimeout(300);
    const text = await page.locator('pre.explain').innerText();
    await page.getByRole('button', { name: /Back to project/ }).click();
    await page.waitForSelector('.mission', { state: 'detached' });
    return { verdictText, count, text };
  };

  await page.locator('.preset', { hasText: 'Change the e2e module' }).click();
  const outOfScope = await runAndRead();
  check('e2e change runs nothing with the demo configuration', /skipped/i.test(outOfScope.verdictText) && outOfScope.count === 0, outOfScope.verdictText);
  check('the engine reports every file as out of scope', outOfScope.text.includes('ALL_FILES_OUT_OF_SCOPE'));

  await page.getByLabel('Search files').fill('Receipt.java');
  await page.locator('.row.file', { hasText: 'Receipt.java' }).locator('.box').click();
  const mixed = await runAndRead();
  check('e2e files beside a Java change never add e2e tests', /selected tests/i.test(mixed.verdictText) && !mixed.text.includes('com.acme.shop.e2e'), mixed.verdictText);

  await page.locator('#parameters').scrollIntoViewIfNeeded();
  await page.locator('.card', { hasText: 'Project layout' }).click();
  await page.waitForSelector('.sheet');
  await page.getByRole('button', { name: 'Reset' }).click();
  await page.keyboard.press('Escape');
  await page.waitForSelector('.sheet', { state: 'detached' });
  await page.waitForTimeout(400);
  check('resetting removes the demo setting from build.gradle', !/outOfScopeTestDirs/.test(await page.locator('.snippet .code').innerText()));
  await page.locator('.preset', { hasText: 'Change the e2e module' }).click();
  const defaults = await runAndRead();
  check('with the plugin defaults an e2e change runs the full suite', /full suite/i.test(defaults.verdictText), defaults.verdictText);

  await page.getByRole('button', { name: /^Clear$/ }).click();
  await page.locator('.preset', { hasText: 'Change a @Bean method' }).click();
  await page.waitForTimeout(600);
  check('bean preset adds one changed file', (await page.locator('.changed-item').count()) === 1);
  const beanDefault = await runAndRead();
  check('a @Bean config change runs the full suite by default', /full suite/i.test(beanDefault.verdictText), beanDefault.verdictText);
  check('only the config class is in the diff', /Changed files:\s+1\b/.test(beanDefault.text), beanDefault.text.slice(0, 200));
  check('the engine names the Spring trigger', beanDefault.text.includes('SPRING_CONFIG_CHANGED') && beanDefault.text.includes('NotificationsRateLimitConfig'), beanDefault.text.slice(0, 600));

  const setConfigEffect = async (label) => {
    await page.locator('#parameters').scrollIntoViewIfNeeded();
    await page.locator('.card', { hasText: 'Core 03' }).click();
    await page.waitForSelector('.sheet');
    await page.waitForTimeout(500);
    await page.locator('.field', { hasText: 'On configuration class changed' }).getByRole('radio', { name: label, exact: true }).click();
    await page.keyboard.press('Escape');
    await page.waitForSelector('.sheet', { state: 'detached' });
    await page.waitForTimeout(400);
  };

  await setConfigEffect('Off');
  const beanOff = await runAndRead();
  check('with Spring escalation off nothing names the config class, so nothing runs', /skipped/i.test(beanOff.verdictText) && beanOff.count === 0, beanOff.verdictText);
  check('the engine reports an empty discovery', beanOff.text.includes('DISCOVERY_EMPTY'), beanOff.text.slice(0, 600));

  await setConfigEffect('Integration tests');
  const beanIntegration = await runAndRead();
  check('integration_tests selects the integration tests instead of everything', /integration tests/i.test(beanIntegration.verdictText) && beanIntegration.count > 0 && beanIntegration.count < 120, `${beanIntegration.verdictText} ${beanIntegration.count}`);

  check('no uncaught page errors', errors.length === 0, errors.join(' | '));
} catch (e) {
  failures.push(String(e));
  console.log('ERROR', e);
} finally {
  await browser.close();
  stop();
}

if (failures.length) {
  console.log(`\n${failures.length} failure(s)`);
  process.exit(1);
}
console.log('\nsmoke ok');

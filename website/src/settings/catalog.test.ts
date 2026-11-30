import { describe, expect, it } from 'vitest';
import { ALL_SETTINGS, DEMO_OVERRIDES, GROUPS, UNSET_ACTION_KEYS, dslSummary, dslValue, encodeSettings, isModified, modifiedKeys, renderDsl, type Defaults } from './catalog';

const defaults: Defaults = {
  mode: 'auto',
  strategies: ['naming', 'usage', 'impl', 'transitive', 'headerEdges'],
  transitiveDepth: 4,
  testSuffixes: ['Test', 'IT'],
  parallelDiscovery: true,
};

describe('catalog', () => {
  it('has unique setting keys', () => {
    const keys = ALL_SETTINGS.map((s) => s.key);
    expect(new Set(keys).size).toBe(keys.length);
  });

  it('keeps the curated cards ahead of the advanced ones', () => {
    const firstAdvanced = GROUPS.findIndex((g) => g.tier === 'advanced');
    expect(GROUPS.slice(0, firstAdvanced).every((g) => g.tier === 'core')).toBe(true);
    expect(GROUPS.slice(firstAdvanced).every((g) => g.tier === 'advanced')).toBe(true);
  });

  it('knows the six situation settings that have no engine default', () => {
    expect(UNSET_ACTION_KEYS).toHaveLength(6);
  });
});

describe('encodeSettings', () => {
  it('sends nothing when nothing differs from the defaults', () => {
    expect(encodeSettings({ mode: 'auto', transitiveDepth: 4 }, defaults)).toBe('');
  });

  it('sends only modified keys, one per line', () => {
    expect(encodeSettings({ mode: 'strict', transitiveDepth: 4, parallelDiscovery: false }, defaults))
      .toBe('mode=strict\nparallelDiscovery=false');
  });

  it('joins lists with the unit separator', () => {
    expect(encodeSettings({ testSuffixes: ['Spec', 'Test'] }, defaults)).toBe('testSuffixes=Spec\u001fTest');
  });

  it('encodes an emptied list as an empty value', () => {
    expect(encodeSettings({ testSuffixes: [] }, defaults)).toBe('testSuffixes=');
  });

  it('treats strategies as a set when comparing', () => {
    const strategies = ALL_SETTINGS.find((s) => s.key === 'strategies')!;
    expect(isModified(strategies, ['headerEdges', 'naming', 'usage', 'impl', 'transitive'], defaults)).toBe(false);
    expect(isModified(strategies, ['naming'], defaults)).toBe(true);
  });

  it('treats an action with no default as modified once chosen', () => {
    expect(modifiedKeys({ onEmptyDiff: 'skipped' }, defaults)).toEqual(['onEmptyDiff']);
  });
});

describe('renderDsl', () => {
  it('renders an empty block when nothing is modified', () => {
    expect(renderDsl({ mode: 'auto' }, defaults)).toBe('affectedTests {\n}');
  });

  it('renders strings, numbers, booleans and lists in Gradle syntax', () => {
    expect(
      renderDsl({ mode: 'ci', transitiveDepth: 2, parallelDiscovery: false, testSuffixes: ['Spec', 'Test'] }, defaults),
    ).toBe(
      'affectedTests {\n    mode = "ci"\n    transitiveDepth = 2\n    testSuffixes = ["Spec", "Test"]\n    parallelDiscovery = false\n}',
    );
  });

  it('explains the demo e2e setting right above it', () => {
    expect(renderDsl(DEMO_OVERRIDES, defaults)).toBe(
      'affectedTests {\n    // Not a default. e2e-tests runs in its own pipeline, so a change there never selects a unit or integration test.\n    outOfScopeTestDirs = ["e2e-tests/**"]\n}',
    );
  });

  it('renders an emptied list', () => {
    expect(dslValue([])).toBe('[]');
  });

  it('summarises long lists for card pills', () => {
    expect(dslSummary(['a', 'b'])).toBe('["a", "b"]');
    expect(dslSummary(['a', 'b', 'c'])).toBe('[3 entries]');
  });
});

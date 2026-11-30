import { describe, expect, it } from 'vitest';
import type { Analysis } from './engine';
import { verdictOf } from './verdict';

const analysis = (patch: Partial<Analysis>): Analysis => ({
  situation: 'DISCOVERY_SUCCESS',
  action: 'SELECTED',
  runAll: false,
  tests: [],
  springEffect: 'OFF',
  springTriggers: [],
  explainText: '',
  explainJson: '',
  elapsedMs: 1,
  ...patch,
});

describe('verdictOf', () => {
  it('reports the whole suite for a full-suite run', () => {
    const v = verdictOf(analysis({ action: 'FULL_SUITE', runAll: true }), 200);
    expect(v).toMatchObject({ kind: 'full', title: 'Full suite', number: 200, savedPercent: 0 });
  });

  it('reports a skip as zero tests and everything saved', () => {
    expect(verdictOf(analysis({ action: 'SKIPPED' }), 200)).toMatchObject({ kind: 'skipped', number: 0, savedPercent: 100 });
  });

  it('explains why a skip happened', () => {
    expect(verdictOf(analysis({ action: 'SKIPPED', situation: 'ALL_FILES_OUT_OF_SCOPE' }), 200).unit).toBe('every file is out of scope, nothing runs');
    expect(verdictOf(analysis({ action: 'SKIPPED', situation: 'EMPTY_DIFF' }), 200).unit).toBe('empty diff, nothing runs');
    expect(verdictOf(analysis({ action: 'SKIPPED', situation: 'DISCOVERY_EMPTY' }), 200).unit).toBe('no test classes run');
  });

  it('reports a plain selection with the saving', () => {
    const v = verdictOf(analysis({ tests: ['a.RocketTest', 'a.EngineTest'] }), 200);
    expect(v).toMatchObject({ kind: 'selected', number: 2, savedPercent: 99 });
  });

  it('says integration tests only when escalation selected nothing else', () => {
    const v = verdictOf(analysis({ springEffect: 'INTEGRATION_TESTS', tests: ['a.LaunchIT', 'a.OrbitIntegrationTest'] }), 200);
    expect(v.kind).toBe('integration-only');
  });

  it('does not claim integration only when unit tests were also selected', () => {
    const v = verdictOf(analysis({ springEffect: 'INTEGRATION_TESTS', tests: ['a.LaunchIT', 'a.RocketTest'] }), 200);
    expect(v).toMatchObject({ kind: 'integration-plus', integration: 1, unitTests: 1 });
  });

  it('treats an empty selection as skipped even when the action says selected', () => {
    expect(verdictOf(analysis({ tests: [] }), 200).kind).toBe('skipped');
  });
});

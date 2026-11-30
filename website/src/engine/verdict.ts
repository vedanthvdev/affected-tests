import type { Analysis } from './engine';

export type VerdictKind = 'full' | 'integration-only' | 'integration-plus' | 'selected' | 'skipped';

export interface Verdict {
  kind: VerdictKind;
  title: string;
  number: number;
  unit: string;
  savedPercent: number | null;
  integration: number;
  unitTests: number;
}

const SKIP_REASON: Record<string, string> = {
  EMPTY_DIFF: 'empty diff, nothing runs',
  ALL_FILES_IGNORED: 'every file is ignored, nothing runs',
  ALL_FILES_OUT_OF_SCOPE: 'every file is out of scope, nothing runs',
};

const INTEGRATION_NAME = /(IT|ITTest|IntegrationTest)$/;

export const isIntegrationName = (fqn: string) => INTEGRATION_NAME.test(fqn);

export function verdictOf(analysis: Analysis, totalTests: number): Verdict {
  const integration = analysis.tests.filter(isIntegrationName).length;
  const unitTests = analysis.tests.length - integration;
  const saved = (n: number) => (totalTests === 0 ? null : Math.round((1 - n / totalTests) * 100));

  if (analysis.action === 'FULL_SUITE') {
    return { kind: 'full', title: 'Full suite', number: totalTests, unit: 'test classes run', savedPercent: 0, integration, unitTests };
  }
  if (analysis.action === 'SKIPPED' || analysis.tests.length === 0) {
    return { kind: 'skipped', title: 'Skipped', number: 0, unit: SKIP_REASON[analysis.situation] ?? 'no test classes run', savedPercent: 100, integration, unitTests };
  }
  const n = analysis.tests.length;
  if (analysis.springEffect === 'INTEGRATION_TESTS') {
    const only = unitTests === 0;
    return {
      kind: only ? 'integration-only' : 'integration-plus',
      title: only ? 'Integration tests only' : 'Selected plus integration tests',
      number: n,
      unit: only ? 'integration tests' : 'test classes selected',
      savedPercent: saved(n),
      integration,
      unitTests,
    };
  }
  return { kind: 'selected', title: 'Selected tests', number: n, unit: n === 1 ? 'test class selected' : 'test classes selected', savedPercent: saved(n), integration, unitTests };
}

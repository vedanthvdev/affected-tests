import type { CSSProperties } from 'react';
import type { FileKind } from '../project/generate';

export const KIND_LABEL: Record<FileKind, string> = {
  production: 'Production',
  test: 'Unit test',
  integration: 'Integration test',
  e2e: 'E2E runner',
  feature: 'Gherkin feature',
  support: 'Steps and clients',
  config: 'Config',
  build: 'Build',
  docs: 'Docs',
};

export const kindStyle = (kind: FileKind): CSSProperties => ({ ['--kind' as string]: `var(--kind-${kind})` });

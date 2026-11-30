export type SettingValue = string | number | boolean | string[];
export type Overrides = Record<string, SettingValue>;
export type Defaults = Record<string, SettingValue>;

export interface Option {
  value: string;
  label: string;
  hint?: string;
}

export type SettingDef =
  | { key: string; label: string; description: string; kind: 'choice'; options: Option[]; unsetLabel?: string }
  | { key: string; label: string; description: string; kind: 'multi'; options: Option[] }
  | { key: string; label: string; description: string; kind: 'number'; min: number; max: number }
  | { key: string; label: string; description: string; kind: 'bool' }
  | { key: string; label: string; description: string; kind: 'list'; placeholder: string };

export interface GroupDef {
  id: string;
  code: string;
  title: string;
  tagline: string;
  tier: 'core' | 'advanced';
  settings: SettingDef[];
}

const ACTION_OPTIONS: Option[] = [
  { value: 'selected', label: 'Selected' },
  { value: 'full_suite', label: 'Full suite' },
  { value: 'skipped', label: 'Skipped' },
];

const SPRING_OPTIONS: Option[] = [
  { value: 'off', label: 'Off', hint: 'Treat it like any other class' },
  { value: 'integration_tests', label: 'Integration tests', hint: 'Add every integration test' },
  { value: 'full_suite', label: 'Full suite', hint: 'Run everything' },
];

const action = (key: string, label: string, description: string): SettingDef => ({
  key,
  label,
  description,
  kind: 'choice',
  options: ACTION_OPTIONS,
  unsetLabel: 'Mode default',
});

export const GROUPS: GroupDef[] = [
  {
    id: 'mode',
    code: 'Core 01',
    title: 'Mode',
    tagline: 'How cautiously the plugin behaves locally and in CI.',
    tier: 'core',
    settings: [
      {
        key: 'mode',
        label: 'Mode',
        description:
          'Auto picks CI behaviour on a CI server and local behaviour everywhere else. Local trusts the diff, CI runs more when unsure, strict never skips.',
        kind: 'choice',
        options: [
          { value: 'auto', label: 'Auto' },
          { value: 'local', label: 'Local' },
          { value: 'ci', label: 'CI' },
          { value: 'strict', label: 'Strict' },
        ],
      },
    ],
  },
  {
    id: 'strategies',
    code: 'Core 02',
    title: 'Strategies',
    tagline: 'How a changed class is traced to its tests.',
    tier: 'core',
    settings: [
      {
        key: 'strategies',
        label: 'Strategies',
        description:
          'Naming matches Foo to FooTest. Usage finds tests that reference the class. Impl follows interfaces to implementations. Transitive walks the dependency graph. Header edges link classes through their imports and signatures.',
        kind: 'multi',
        options: [
          { value: 'naming', label: 'Naming' },
          { value: 'usage', label: 'Usage' },
          { value: 'impl', label: 'Impl' },
          { value: 'transitive', label: 'Transitive' },
          { value: 'headerEdges', label: 'Header edges' },
        ],
      },
      {
        key: 'transitiveDepth',
        label: 'Transitive depth',
        description: 'How many hops the transitive strategy follows from a changed class. Zero disables it.',
        kind: 'number',
        min: 0,
        max: 8,
      },
    ],
  },
  {
    id: 'spring',
    code: 'Core 03',
    title: 'Spring escalation',
    tagline: 'What happens when a @Configuration or @SpringBootApplication class changes.',
    tier: 'core',
    settings: [
      {
        key: 'onApplicationClassChanged',
        label: 'On application class changed',
        description: 'Effect when a class annotated with an application annotation is part of the diff.',
        kind: 'choice',
        options: SPRING_OPTIONS,
      },
      {
        key: 'onConfigurationClassChanged',
        label: 'On configuration class changed',
        description: 'Effect when a class annotated with a configuration annotation is part of the diff.',
        kind: 'choice',
        options: SPRING_OPTIONS,
      },
    ],
  },
  {
    id: 'naming',
    code: 'Core 04',
    title: 'Test naming',
    tagline: 'Which classes count as tests and which are integration tests.',
    tier: 'core',
    settings: [
      {
        key: 'testSuffixes',
        label: 'Test suffixes',
        description: 'Suffixes the naming strategy tries when it looks for the test of a class.',
        kind: 'list',
        placeholder: 'Test',
      },
      {
        key: 'integrationTestPatterns',
        label: 'Integration test patterns',
        description: 'Globs that identify integration tests, used when escalation selects integration tests only.',
        kind: 'list',
        placeholder: '**/*IT',
      },
    ],
  },
  {
    id: 'layout',
    code: 'Advanced 01',
    title: 'Project layout',
    tagline: 'Where sources and tests live and what to leave out.',
    tier: 'advanced',
    settings: [
      { key: 'sourceDirs', label: 'Source directories', description: 'Directories that hold production code.', kind: 'list', placeholder: 'src/main/java' },
      { key: 'testDirs', label: 'Test directories', description: 'Directories that hold test code.', kind: 'list', placeholder: 'src/test/java' },
      { key: 'testTaskNames', label: 'Test task names', description: 'Gradle tasks that run the selected tests.', kind: 'list', placeholder: 'test' },
      { key: 'ignorePaths', label: 'Ignored paths', description: 'Globs for changed files that never influence the selection.', kind: 'list', placeholder: '**/*.md' },
      { key: 'outOfScopeTestDirs', label: 'Out-of-scope test directories', description: 'Test directories the plugin treats as outside its remit.', kind: 'list', placeholder: 'src/e2e/java' },
      { key: 'outOfScopeSourceDirs', label: 'Out-of-scope source directories', description: 'Source directories the plugin treats as outside its remit.', kind: 'list', placeholder: 'src/generated/java' },
    ],
  },
  {
    id: 'implementations',
    code: 'Advanced 02',
    title: 'Implementations',
    tagline: 'Following interfaces down to their implementations.',
    tier: 'advanced',
    settings: [
      { key: 'includeImplementationTests', label: 'Include implementation tests', description: 'Select the tests of classes that implement a changed interface.', kind: 'bool' },
      { key: 'implementationNaming', label: 'Implementation naming', description: 'Prefixes and suffixes that mark a class as an implementation of its interface.', kind: 'list', placeholder: 'Impl' },
    ],
  },
  {
    id: 'headerEdges',
    code: 'Advanced 03',
    title: 'Header edges',
    tagline: 'Linking classes through imports and signatures.',
    tier: 'advanced',
    settings: [
      { key: 'headerEdgesEnabled', label: 'Enabled', description: 'Turns header-edge discovery on or off independently of the strategies list.', kind: 'bool' },
      { key: 'headerEdgesDepth', label: 'Depth', description: 'How many edges are followed from a changed class.', kind: 'number', min: 0, max: 6 },
      { key: 'headerEdgesMaxSiblings', label: 'Max siblings', description: 'Largest group of sibling classes that is still followed.', kind: 'number', min: 0, max: 50 },
      { key: 'headerEdgesExclude', label: 'Excluded kinds', description: 'Edge kinds that are never followed.', kind: 'list', placeholder: 'kind' },
      { key: 'headerEdgesIgnore', label: 'Ignored types', description: 'Globs for types that never create an edge, such as java.lang and logging.', kind: 'list', placeholder: 'java.lang.*' },
    ],
  },
  {
    id: 'annotations',
    code: 'Advanced 04',
    title: 'Spring annotations',
    tagline: 'Which annotations make a class application or configuration.',
    tier: 'advanced',
    settings: [
      { key: 'applicationAnnotations', label: 'Application annotations', description: 'Annotations that mark an application entry point.', kind: 'list', placeholder: 'SpringBootApplication' },
      { key: 'configurationAnnotations', label: 'Configuration annotations', description: 'Annotations that mark a configuration class.', kind: 'list', placeholder: 'Configuration' },
    ],
  },
  {
    id: 'situations',
    code: 'Advanced 05',
    title: 'Situations',
    tagline: 'Override what happens in each edge case.',
    tier: 'advanced',
    settings: [
      action('onEmptyDiff', 'Empty diff', 'Nothing changed.'),
      action('onAllFilesIgnored', 'All files ignored', 'Every changed file matches an ignored path.'),
      action('onAllFilesOutOfScope', 'All files out of scope', 'Every changed file is outside the source and test directories.'),
      action('onUnmappedFile', 'Unmapped file', 'A changed file could not be tied to any class.'),
      action('onDiscoveryEmpty', 'Discovery empty', 'Changes were understood but no test was found.'),
      action('onDiscoveryIncomplete', 'Discovery incomplete', 'Some changed files could not be analysed.'),
    ],
  },
  {
    id: 'performance',
    code: 'Advanced 06',
    title: 'Performance',
    tagline: 'How discovery uses the machine.',
    tier: 'advanced',
    settings: [
      { key: 'parallelDiscovery', label: 'Parallel discovery', description: 'Scan and parse files on several threads.', kind: 'bool' },
    ],
  },
];

export const ALL_SETTINGS: SettingDef[] = GROUPS.flatMap((g) => g.settings);

export const UNSET_ACTION_KEYS = ALL_SETTINGS
  .filter((s) => s.kind === 'choice' && s.unsetLabel !== undefined)
  .map((s) => s.key);

const LIST_SEPARATOR = '\u001f';

const sameValue = (def: SettingDef, a: SettingValue | undefined, b: SettingValue | undefined): boolean => {
  if (Array.isArray(a) && Array.isArray(b)) {
    if (a.length !== b.length) return false;
    if (def.kind === 'multi') {
      const sorted = (x: string[]) => [...x].sort();
      return sorted(a).every((v, i) => v === sorted(b)[i]);
    }
    return a.every((v, i) => v === b[i]);
  }
  return a === b;
};

export const isModified = (def: SettingDef, value: SettingValue | undefined, defaults: Defaults): boolean =>
  value !== undefined && !sameValue(def, value, defaults[def.key]);

export const modifiedKeys = (overrides: Overrides, defaults: Defaults): string[] =>
  ALL_SETTINGS.filter((d) => isModified(d, overrides[d.key], defaults)).map((d) => d.key);

export const encodeSettings = (overrides: Overrides, defaults: Defaults): string =>
  ALL_SETTINGS.filter((d) => isModified(d, overrides[d.key], defaults))
    .map((d) => {
      const v = overrides[d.key];
      return `${d.key}=${Array.isArray(v) ? v.join(LIST_SEPARATOR) : String(v)}`;
    })
    .join('\n');

export const describeValue = (def: SettingDef, value: SettingValue | undefined): string => {
  if (value === undefined) return def.kind === 'choice' && def.unsetLabel ? def.unsetLabel : '—';
  if (Array.isArray(value)) {
    if (value.length === 0) return 'none';
    if (def.kind === 'multi') {
      return value.map((v) => def.options.find((o) => o.value === v)?.label ?? v).join(' · ');
    }
    return value.length <= 2 ? value.join(', ') : `${value.length} entries`;
  }
  if (typeof value === 'boolean') return value ? 'On' : 'Off';
  if (def.kind === 'choice') return def.options.find((o) => o.value === value)?.label ?? String(value);
  return String(value);
};

export const dslValue = (value: SettingValue): string => {
  if (Array.isArray(value)) return `[${value.map((v) => JSON.stringify(v)).join(', ')}]`;
  if (typeof value === 'string') return JSON.stringify(value);
  return String(value);
};

export const dslSummary = (value: SettingValue): string =>
  Array.isArray(value) && value.length > 2 ? `[${value.length} entries]` : dslValue(value);

export const DEMO_OVERRIDES: Overrides = { outOfScopeTestDirs: ['e2e-tests/**'] };

const NOTES: Record<string, string> = {
  outOfScopeTestDirs:
    'Not a default. e2e-tests runs in its own pipeline, so a change there never selects a unit or integration test.',
};

export const renderDsl = (overrides: Overrides, defaults: Defaults): string =>
  [
    'affectedTests {',
    ...ALL_SETTINGS.filter((d) => isModified(d, overrides[d.key], defaults)).flatMap((d) => [
      ...(NOTES[d.key] ? [`    // ${NOTES[d.key]}`] : []),
      `    ${d.key} = ${dslValue(overrides[d.key] as SettingValue)}`,
    ]),
    '}',
  ].join('\n');

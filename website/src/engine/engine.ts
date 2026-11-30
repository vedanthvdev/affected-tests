import type { Project } from '../project/generate';
import type { Defaults } from '../settings/catalog';

export interface SpringTrigger {
  file: string;
  annotation: string;
  kind: string;
  effect: string;
}

export interface Analysis {
  situation: string;
  action: 'SELECTED' | 'FULL_SUITE' | 'SKIPPED';
  runAll: boolean;
  tests: string[];
  springEffect: 'OFF' | 'INTEGRATION_TESTS' | 'FULL_SUITE';
  springTriggers: SpringTrigger[];
  explainText: string;
  explainJson: string;
  elapsedMs: number;
}

export type EngineStatus =
  | { phase: 'loading'; label: string }
  | { phase: 'ready'; loadMs: number }
  | { phase: 'error'; message: string };

export interface Engine {
  defaults: Defaults;
  analyse: (settings: string, changed: string[]) => Promise<Analysis>;
}

interface PlaygroundClass {
  init: (root: string, blob: string) => Promise<string>;
  analyse: (root: string, settings: string, changed: string) => Promise<string>;
  defaults: () => Promise<string>;
}

interface CheerpJ {
  cheerpjInit: (options: { version: number }) => Promise<void>;
  cheerpjRunLibrary: (classPath: string) => Promise<{ io: { affectedtests: { playground: { Playground: Promise<PlaygroundClass> } } } }>;
}

const ROOT = '/files/project';
const JARS = ['playground', 'core', 'javaparser', 'slf4j-api'];
const ENTRY = '\u0001';
const SPLIT = '\u0002';

const jarPath = (name: string) => '/app' + new URL(`engine/${name}.jar`, document.baseURI).pathname;

const encodeProject = (project: Project) => project.files.map((f) => f.path + SPLIT + f.content).join(ENTRY);

export async function startEngine(project: Project, onStatus: (status: EngineStatus) => void): Promise<Engine> {
  const started = performance.now();
  const cheerpj = window as unknown as CheerpJ;
  if (typeof cheerpj.cheerpjInit !== 'function') {
    throw new Error('The Java runtime could not be downloaded. Check your connection and reload.');
  }
  onStatus({ phase: 'loading', label: 'Starting the Java runtime' });
  await cheerpj.cheerpjInit({ version: 21 });
  onStatus({ phase: 'loading', label: 'Loading the plugin engine' });
  const library = await cheerpj.cheerpjRunLibrary(JARS.map(jarPath).join(':'));
  const playground = await library.io.affectedtests.playground.Playground;
  onStatus({ phase: 'loading', label: 'Preparing the project' });
  await playground.init(ROOT, encodeProject(project));
  const defaults = JSON.parse(await playground.defaults()) as Defaults;
  onStatus({ phase: 'ready', loadMs: Math.round(performance.now() - started) });

  return {
    defaults,
    analyse: async (settings, changed) => {
      const raw = JSON.parse(await playground.analyse(ROOT, settings, changed.join(','))) as
        | ({ ok: true } & Analysis)
        | { ok: false; error: string };
      if (!raw.ok) {
        throw new Error(raw.error);
      }
      return raw;
    },
  };
}

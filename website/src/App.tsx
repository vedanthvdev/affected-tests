import { AnimatePresence, MotionConfig } from 'motion/react';
import { useCallback, useEffect, useMemo, useState } from 'react';
import { Explorer } from './components/Explorer';
import { FileDrawer } from './components/FileDrawer';
import { Footer, Hero, LaunchBar, Nav, SectionHead } from './components/Chrome';
import { MissionOverlay, type MissionState } from './components/MissionOverlay';
import { ConfigSnippet, GroupSheet, SettingsDeck } from './components/SettingsDeck';
import { Starfield } from './components/Starfield';
import { startEngine, type Engine, type EngineStatus } from './engine/engine';
import { generateProject, type Preset } from './project/generate';
import { DEMO_OVERRIDES, GROUPS, encodeSettings, modifiedKeys, type Overrides, type SettingValue } from './settings/catalog';

const COUNTDOWN_MS = 2800;
const wait = (ms: number) => new Promise((resolve) => window.setTimeout(resolve, ms));

let boot: Promise<Engine> | undefined;

export function App() {
  const project = useMemo(generateProject, []);
  const [status, setStatus] = useState<EngineStatus>({ phase: 'loading', label: 'Downloading the Java runtime' });
  const [engine, setEngine] = useState<Engine | null>(null);
  const [changed, setChanged] = useState<string[]>([]);
  const [overrides, setOverrides] = useState<Overrides>(DEMO_OVERRIDES);
  const [openFile, setOpenFile] = useState<string | null>(null);
  const [openGroup, setOpenGroup] = useState<string | null>(null);
  const [advanced, setAdvanced] = useState(false);
  const [mission, setMission] = useState<MissionState | null>(null);
  const [pastHero, setPastHero] = useState(false);

  useEffect(() => {
    boot ??= startEngine(project, setStatus);
    boot.then(setEngine).catch((e: unknown) => setStatus({ phase: 'error', message: e instanceof Error ? e.message : String(e) }));
  }, [project]);

  useEffect(() => {
    const onScroll = () => setPastHero(window.scrollY > window.innerHeight * 0.6);
    onScroll();
    window.addEventListener('scroll', onScroll, { passive: true });
    return () => window.removeEventListener('scroll', onScroll);
  }, []);

  const toggleChanged = useCallback(
    (path: string) => setChanged((prev) => (prev.includes(path) ? prev.filter((p) => p !== path) : [...prev, path])),
    [],
  );
  const applyPreset = useCallback((preset: Preset) => setChanged(preset.files), []);

  const setValue = useCallback((key: string, value: SettingValue | undefined) => {
    setOverrides((prev) => {
      const next = { ...prev };
      if (value === undefined) delete next[key];
      else next[key] = value;
      return next;
    });
  }, []);

  const modified = engine ? modifiedKeys(overrides, engine.defaults).length : 0;

  const launch = useCallback(async () => {
    if (!engine) return;
    setMission({ phase: 'countdown' });
    try {
      const [analysis] = await Promise.all([engine.analyse(encodeSettings(overrides, engine.defaults), changed), wait(COUNTDOWN_MS)]);
      setMission({ phase: 'result', analysis });
    } catch (e) {
      await wait(COUNTDOWN_MS);
      setMission({ phase: 'error', message: e instanceof Error ? e.message : String(e) });
    }
  }, [engine, overrides, changed]);

  const closeMission = useCallback(() => setMission(null), []);
  const closeFile = useCallback(() => setOpenFile(null), []);
  const closeGroup = useCallback(() => setOpenGroup(null), []);

  const moduleCount = project.moduleCount;
  const stats = [
    { label: 'Test classes', value: String(project.tests.length) },
    { label: 'Gradle modules', value: String(moduleCount) },
    { label: 'Files', value: String(project.files.length) },
    { label: 'Plugin engine', value: 'Real' },
  ];

  const file = openFile ? project.files.find((f) => f.path === openFile) : undefined;
  const group = openGroup ? GROUPS.find((g) => g.id === openGroup) : undefined;

  return (
    <MotionConfig reducedMotion="user">
      <Starfield />
      <div className="page">
        <Nav status={status} />
        <Hero stats={stats} tests={project.tests.length} />
        <main className="wrap">
          <section className="section" id="payload">
            <SectionHead index="01" title="Choose the changed files">
              This is the diff the plugin receives. The project is a multi-module Spring Boot build with real imports, interfaces and fields. Open a file to read it, tick the ones you changed, or start from a scenario.
            </SectionHead>
            <Explorer project={project} changed={changed} onToggleChanged={toggleChanged} onApplyPreset={applyPreset} onClear={() => setChanged([])} onOpenFile={setOpenFile} />
          </section>

          <section className="section" id="parameters">
            <SectionHead index="02" title="Configure the plugin">
              These are the settings of the <code>affectedTests {'{ }'}</code> block in build.gradle, with the plugin's real defaults read from the engine. The block below is the Gradle code for your choices. This demo starts with the e2e module declared out of scope, which is not a plugin default. Open a card to change any setting.
            </SectionHead>
            {engine ? (
              <>
                <ConfigSnippet overrides={overrides} defaults={engine.defaults} />
                <SettingsDeck defaults={engine.defaults} overrides={overrides} setOpenGroup={setOpenGroup} advanced={advanced} setAdvanced={setAdvanced} />
              </>
            ) : (
              <div className="empty">{status.phase === 'error' ? status.message : 'Loading the engine to read the default settings…'}</div>
            )}
          </section>
        </main>
        <Footer />
      </div>

      <LaunchBar files={changed.length} modified={modified} status={status} visible={pastHero && !mission} onLaunch={launch} />

      <AnimatePresence>
        {file && <FileDrawer key={file.path} file={file} changed={changed.includes(file.path)} onToggleChanged={() => toggleChanged(file.path)} onClose={closeFile} />}
      </AnimatePresence>
      <AnimatePresence>
        {group && engine && <GroupSheet key={group.id} group={group} defaults={engine.defaults} overrides={overrides} onChange={setValue} onClose={closeGroup} />}
      </AnimatePresence>
      <AnimatePresence>
        {mission && <MissionOverlay key="mission" state={mission} project={project} changed={changed} onClose={closeMission} />}
      </AnimatePresence>
    </MotionConfig>
  );
}

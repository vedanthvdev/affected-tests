import confetti from 'canvas-confetti';
import { AnimatePresence, motion } from 'motion/react';
import { useEffect, useMemo, useState } from 'react';
import type { Analysis } from '../engine/engine';
import { isIntegrationName, verdictOf } from '../engine/verdict';
import type { Project } from '../project/generate';
import { Close } from './Icons';
import { useCountUp } from './useCountUp';

export type MissionState =
  | { phase: 'countdown' }
  | { phase: 'result'; analysis: Analysis }
  | { phase: 'error'; message: string };

interface Props {
  state: MissionState;
  project: Project;
  changed: string[];
  onClose: () => void;
}

const TICKS = ['3', '2', '1', 'GO'];

function Countdown({ files }: { files: number }) {
  const [tick, setTick] = useState(0);
  useEffect(() => {
    const id = window.setInterval(() => setTick((t) => Math.min(t + 1, TICKS.length - 1)), 700);
    return () => window.clearInterval(id);
  }, []);
  return (
    <motion.div className="countdown" exit={{ opacity: 0, scale: 1.08 }} transition={{ duration: 0.5 }}>
      <motion.div className="ring" animate={{ scale: [0.7, 1.35], opacity: [0.9, 0] }} transition={{ duration: 1.4, repeat: Infinity, ease: 'easeOut' }} />
      <motion.div className="ring" animate={{ scale: [0.5, 1.2], opacity: [0.6, 0] }} transition={{ duration: 1.4, repeat: Infinity, ease: 'easeOut', delay: 0.5 }} />
      <AnimatePresence mode="wait">
        <motion.div key={tick} className="count-num" initial={{ opacity: 0, scale: 0.6, filter: 'blur(14px)' }} animate={{ opacity: 1, scale: 1, filter: 'blur(0px)' }} exit={{ opacity: 0, scale: 1.4, filter: 'blur(14px)' }} transition={{ duration: 0.4, ease: [0.22, 1, 0.36, 1] }}>
          {TICKS[tick]}
        </motion.div>
      </AnimatePresence>
      <div className="count-sub label">Running the plugin engine on {files} changed {files === 1 ? 'file' : 'files'}</div>
    </motion.div>
  );
}

function Stat({ label, value }: { label: string; value: string }) {
  return (
    <div className="stat">
      <b>{value}</b>
      <span className="label">{label}</span>
    </div>
  );
}

function Constellation({ project, selected, full }: { project: Project; selected: Set<string>; full: boolean }) {
  const [armed, setArmed] = useState(false);
  useEffect(() => {
    const id = window.setTimeout(() => setArmed(true), 500);
    return () => window.clearTimeout(id);
  }, []);

  const clusters = useMemo(() => {
    let order = 0;
    return project.modules.map((module) => {
      const tests = project.tests.filter((t) => project.moduleOf(t.path) === module);
      return {
        module,
        stars: tests.map((t) => {
          const fqn = project.fqnOf(t.path);
          const lit = full || selected.has(fqn);
          return { fqn, lit, delay: lit ? order++ * 14 : 0 };
        }),
      };
    });
  }, [project, selected, full]);

  return (
    <div>
      <p className="constellation-note">
        Each block is a Gradle module and each square is a test class. Lit squares are the tests Gradle would run.
      </p>
      <div className="constellation">
      {clusters.map((c) => (
        <div className="cluster" key={c.module}>
          <h5>
            <span>:{c.module}</span>
            <em>
              {c.stars.filter((s) => s.lit).length}/{c.stars.length}
            </em>
          </h5>
          <div className="dots">
            {c.stars.map((s) => (
              <i key={s.fqn} title={s.fqn} className={`star${armed && s.lit ? ` lit${isIntegrationName(s.fqn) ? ' it' : ''}` : ''}`} style={{ transitionDelay: armed ? `${Math.min(s.delay, 2400)}ms` : '0ms' }} />
            ))}
          </div>
        </div>
      ))}
      </div>
    </div>
  );
}

type Tab = 'tests' | 'explain' | 'json';

function Result({ analysis, project }: { analysis: Analysis; project: Project }) {
  const verdict = verdictOf(analysis, project.tests.length);
  const count = useCountUp(verdict.number, 1700, 250);
  const [tab, setTab] = useState<Tab>('tests');
  const [copied, setCopied] = useState(false);

  const selected = useMemo(() => new Set(analysis.tests), [analysis.tests]);
  const pathByFqn = useMemo(() => new Map(project.tests.map((t) => [project.fqnOf(t.path), t.path])), [project]);
  const groups = useMemo(() => {
    const byModule = new Map<string, string[]>();
    for (const fqn of analysis.tests) {
      const module = pathByFqn.has(fqn) ? project.moduleOf(pathByFqn.get(fqn)!) : '';
      byModule.set(module, [...(byModule.get(module) ?? []), fqn]);
    }
    return [...byModule.entries()].sort(([a], [b]) => a.localeCompare(b));
  }, [analysis.tests, pathByFqn, project]);

  useEffect(() => {
    const colors = ['#ffffff', '#8ec5ff', '#ffcf70', '#c3a6ff'];
    const burst = (origin: { x: number; y: number }, spread: number, angle: number) =>
      confetti({ particleCount: 90, spread, angle, origin, colors, startVelocity: 55, ticks: 220, scalar: 1.05, zIndex: 100 });
    const timers = [
      window.setTimeout(() => burst({ x: 0.5, y: 0.35 }, 100, 90), 500),
      window.setTimeout(() => burst({ x: 0.12, y: 0.7 }, 70, 60), 900),
      window.setTimeout(() => burst({ x: 0.88, y: 0.7 }, 70, 120), 900),
    ];
    return () => timers.forEach(window.clearTimeout);
  }, []);

  const copy = async () => {
    await navigator.clipboard.writeText(tab === 'json' ? analysis.explainJson : analysis.explainText);
    setCopied(true);
    window.setTimeout(() => setCopied(false), 1600);
  };

  const rise = (i: number) => ({ initial: { opacity: 0, y: 36 }, animate: { opacity: 1, y: 0 }, transition: { delay: 0.1 + i * 0.12, duration: 0.7, ease: [0.22, 1, 0.36, 1] as const } });
  const modulesRunning = verdict.kind === 'full' ? project.modules.filter((m) => project.tests.some((t) => project.moduleOf(t.path) === m)).length : groups.filter(([m]) => m !== '').length;
  const savedLabel = verdict.savedPercent === null ? '—' : `${verdict.savedPercent}%`;
  let json = analysis.explainJson;
  try {
    json = JSON.stringify(JSON.parse(analysis.explainJson), null, 2);
  } catch {
    json = analysis.explainJson;
  }

  return (
    <div className="result">
      <div className="wrap">
        <motion.div className="verdict" {...rise(0)}>
          <span className="tag">Analysis result</span>
        </motion.div>
        <motion.div className="big" {...rise(1)}>
          <div className="num" aria-label={`${verdict.number}`}>{count}</div>
          <div className="unit">
            <b>{verdict.title}</b>
            <span className="label">{verdict.unit}</span>
          </div>
        </motion.div>
        <motion.div className="result-stats" {...rise(2)}>
          <Stat label="Tests skipped" value={verdict.kind === 'full' ? '0%' : savedLabel} />
          <Stat label="Test classes run" value={`${verdict.number} / ${project.tests.length}`} />
          <Stat label="Modules running tests" value={`${modulesRunning} / ${project.moduleCount}`} />
          <Stat label="Engine time" value={`${analysis.elapsedMs} ms`} />
        </motion.div>
        <motion.p className="timing-note" {...rise(2.5)}>
          <b>About the timing.</b> This page runs the plugin as Java inside your browser (WebAssembly, a cold JVM, a single thread and no JIT warm-up), so the first run is always the slowest and later runs are quicker. In a real Gradle build the same discovery runs on a warm JVM, so expect it to be much faster.
        </motion.p>
        <motion.div {...rise(3)}>
          <Constellation project={project} selected={selected} full={verdict.kind === 'full'} />
        </motion.div>

        <motion.div className="tabs" {...rise(4)}>
          {(['tests', 'explain', 'json'] as const).map((t) => (
            <button key={t} className={`tab${tab === t ? ' on' : ''}`} onClick={() => setTab(t)}>
              {t === 'tests' ? `Selected tests · ${analysis.tests.length}` : t === 'explain' ? 'Explain' : 'JSON'}
              {tab === t && <motion.i layoutId="mission-tab" className="underline" />}
            </button>
          ))}
          {tab !== 'tests' && (
            <button className="reset" style={{ marginLeft: 'auto', paddingRight: 4 }} onClick={copy}>
              {copied ? 'Copied' : 'Copy'}
            </button>
          )}
        </motion.div>
        <AnimatePresence mode="wait">
          <motion.div key={tab} initial={{ opacity: 0, y: 14 }} animate={{ opacity: 1, y: 0 }} exit={{ opacity: 0, y: -8 }} transition={{ duration: 0.28 }}>
            {tab === 'tests' && (
              <div>
                {verdict.kind === 'full' && <p className="explain">Gradle would run the whole suite: {project.tests.length} test classes. The Explain tab says why.</p>}
                {verdict.kind === 'skipped' && <p className="explain">Gradle would run no tests for this change. The Explain tab says why.</p>}
                {verdict.kind !== 'full' &&
                  groups.map(([module, fqns]) => (
                    <div className="group" key={module}>
                      <h6>{module === '' ? ':test' : `:${module}:test`}</h6>
                      {fqns.map((fqn) => (
                        <div className="test-row" key={fqn} style={{ ['--kind' as string]: isIntegrationName(fqn) ? 'var(--kind-integration)' : 'var(--kind-test)' }}>
                          <span className="fqn">{fqn}</span>
                          <span className="kind">{isIntegrationName(fqn) ? 'Integration' : 'Unit'}</span>
                        </div>
                      ))}
                    </div>
                  ))}
                {analysis.springTriggers.length > 0 && (
                  <div className="triggers">
                    {analysis.springTriggers.map((t) => (
                      <div className="trigger" key={t.file}>
                        <span>@{t.annotation}</span>
                        <code>{t.file}</code>
                        <span style={{ marginLeft: 'auto' }} className="label">{t.effect.replace('_', ' ')}</span>
                      </div>
                    ))}
                  </div>
                )}
              </div>
            )}
            {tab === 'explain' && <pre className="explain">{analysis.explainText}</pre>}
            {tab === 'json' && <pre className="explain">{json}</pre>}
          </motion.div>
        </AnimatePresence>
      </div>
    </div>
  );
}

export function MissionOverlay({ state, project, changed, onClose }: Props) {
  useEffect(() => {
    document.body.classList.add('locked');
    const onKey = (e: KeyboardEvent) => e.key === 'Escape' && onClose();
    window.addEventListener('keydown', onKey);
    return () => {
      document.body.classList.remove('locked');
      window.removeEventListener('keydown', onKey);
    };
  }, [onClose]);

  return (
    <motion.div className="mission" role="dialog" aria-modal="true" aria-label="Analysis" initial={{ clipPath: 'circle(0% at 50% 95%)' }} animate={{ clipPath: 'circle(150% at 50% 95%)' }} exit={{ clipPath: 'circle(0% at 50% 95%)' }} transition={{ duration: 0.8, ease: [0.76, 0, 0.24, 1] }}>
      <div className="mission-close">
        <button className="btn small" onClick={onClose}>
          <Close />
          <span style={{ width: 0 }} />
          Back to project
        </button>
      </div>
      <AnimatePresence mode="wait">
        {state.phase === 'countdown' && <Countdown key="count" files={changed.length} />}
        {state.phase === 'result' && <Result key="result" analysis={state.analysis} project={project} />}
        {state.phase === 'error' && (
          <motion.div key="error" className="error-box" initial={{ opacity: 0, y: 20 }} animate={{ opacity: 1, y: 0 }}>
            <span className="label">The engine reported an error</span>
            <code>{state.message}</code>
          </motion.div>
        )}
      </AnimatePresence>
    </motion.div>
  );
}

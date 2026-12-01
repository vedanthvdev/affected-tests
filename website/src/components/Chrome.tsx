import { motion } from 'motion/react';
import type { ReactNode } from 'react';
import type { EngineStatus } from '../engine/engine';
import { Arrow } from './Icons';

export const REPO_URL = 'https://github.com/vedanthvdev/affected-tests';
export const PORTAL_URL = 'https://plugins.gradle.org/plugin/io.github.vedanthvdev.affectedtests';
export const MAVEN_URL = 'https://central.sonatype.com/artifact/io.github.vedanthvdev/affected-tests-gradle';
export const DOCS_URL = './docs/';

export function StatusPill({ status }: { status: EngineStatus }) {
  const text = status.phase === 'loading' ? status.label : status.phase === 'ready' ? 'Engine online' : 'Engine offline';
  return (
    <span className={`status ${status.phase}`} role="status" aria-live="polite">
      <i />
      {text}
    </span>
  );
}

export function Nav({ status }: { status: EngineStatus }) {
  return (
    <motion.header className="nav" initial={{ opacity: 0, y: -16 }} animate={{ opacity: 1, y: 0 }} transition={{ duration: 0.8, delay: 0.2 }}>
      <a className="wordmark" href="#top">
        Affected Tests <span>Playground</span>
      </a>
      <div className="nav-right">
        <a className="nav-link local" href="#payload">Changed files</a>
        <a className="nav-link local" href="#parameters">Settings</a>
        <a className="nav-link always" href={DOCS_URL}>Docs</a>
        <a className="nav-link" href={PORTAL_URL} target="_blank" rel="noreferrer">Gradle Plugin</a>
        <a className="nav-link" href={MAVEN_URL} target="_blank" rel="noreferrer">Maven Central</a>
        <a className="nav-link" href={REPO_URL} target="_blank" rel="noreferrer">GitHub</a>
        <StatusPill status={status} />
      </div>
    </motion.header>
  );
}

const lines = ['Run only', 'what matters.'];

export function Hero({ stats, tests }: { stats: { label: string; value: string }[]; tests: number }) {
  return (
    <section className="hero" id="top">
      <div className="horizon" />
      <svg className="orbits" viewBox="0 0 1000 1000" fill="none" aria-hidden="true">
        <motion.g style={{ originX: '500px', originY: '500px' }} animate={{ rotate: 360 }} transition={{ duration: 160, repeat: Infinity, ease: 'linear' }}>
          <ellipse cx="500" cy="500" rx="480" ry="190" stroke="rgba(255,255,255,0.22)" transform="rotate(-24 500 500)" />
          <circle cx="62" cy="360" r="5" fill="#fff" />
        </motion.g>
        <motion.g style={{ originX: '500px', originY: '500px' }} animate={{ rotate: -360 }} transition={{ duration: 240, repeat: Infinity, ease: 'linear' }}>
          <ellipse cx="500" cy="500" rx="380" ry="380" stroke="rgba(255,255,255,0.12)" strokeDasharray="2 10" />
          <ellipse cx="500" cy="500" rx="300" ry="120" stroke="rgba(142,197,255,0.35)" transform="rotate(32 500 500)" />
          <circle cx="760" cy="620" r="3.5" fill="#8ec5ff" />
        </motion.g>
        <circle cx="500" cy="500" r="3" fill="#fff" />
      </svg>

      <div className="wrap hero-inner">
        <h1>
          {lines.map((text, i) => (
            <span className="line" key={text}>
              <motion.span className={i === 1 ? 'outline' : undefined} initial={{ y: '110%' }} animate={{ y: 0 }} transition={{ duration: 1.1, delay: 0.45 + i * 0.14, ease: [0.22, 1, 0.36, 1] }}>
                {text}
              </motion.span>
            </span>
          ))}
        </h1>
        <motion.p className="lede" initial={{ opacity: 0, y: 24 }} animate={{ opacity: 1, y: 0 }} transition={{ duration: 0.9, delay: 0.95 }}>
          Change a file in a multi-module Spring Boot project with {tests} test classes and see which ones the plugin would run. This is the real engine, running in your browser with the same settings you would put in build.gradle.
        </motion.p>
        <motion.div className="hero-actions" initial={{ opacity: 0, y: 24 }} animate={{ opacity: 1, y: 0 }} transition={{ duration: 0.9, delay: 1.1 }}>
          <a className="btn solid" href="#payload">
            Try it <Arrow />
          </a>
          <a className="btn" href={REPO_URL} target="_blank" rel="noreferrer">
            View the plugin
          </a>
        </motion.div>
      </div>

      <motion.div className="stats" initial={{ opacity: 0 }} animate={{ opacity: 1 }} transition={{ duration: 1, delay: 1.3 }}>
        <div className="wrap">
          {stats.map((s) => (
            <div className="stat" key={s.label}>
              <b>{s.value}</b>
              <span className="label">{s.label}</span>
            </div>
          ))}
        </div>
      </motion.div>
    </section>
  );
}

export function SectionHead({ index, title, children }: { index: string; title: string; children: ReactNode }) {
  return (
    <div>
      <motion.div className="rule" initial={{ scaleX: 0 }} whileInView={{ scaleX: 1 }} viewport={{ once: true }} transition={{ duration: 1.1, ease: [0.22, 1, 0.36, 1] }} style={{ marginBottom: 32 }} />
      <motion.div className="section-head" initial={{ opacity: 0, y: 40 }} whileInView={{ opacity: 1, y: 0 }} viewport={{ once: true, margin: '-80px' }} transition={{ duration: 0.9, ease: [0.22, 1, 0.36, 1] }}>
        <span className="index">{index}</span>
        <div>
          <h2>{title}</h2>
          <p>{children}</p>
        </div>
      </motion.div>
    </div>
  );
}

interface LaunchBarProps {
  files: number;
  modified: number;
  status: EngineStatus;
  visible: boolean;
  onLaunch: () => void;
}

export function LaunchBar({ files, modified, status, visible, onLaunch }: LaunchBarProps) {
  const ready = status.phase === 'ready';
  return (
    <div className="launch-dock">
      <motion.div className="launch" initial={false} animate={{ y: visible ? 0 : 140, opacity: visible ? 1 : 0 }} style={{ pointerEvents: visible ? 'auto' : 'none' }} transition={{ type: 'spring', stiffness: 220, damping: 28 }}>
        <div className="meter">
          <div>
            <b>{files}</b>
            <span className="label">{files === 1 ? 'File changed' : 'Files changed'}</span>
          </div>
          <div>
            <b>{modified}</b>
            <span className="label">Settings changed</span>
          </div>
        </div>
        <button className="btn solid" disabled={!ready} onClick={onLaunch}>
          {ready ? 'Run analysis' : status.phase === 'error' ? 'Engine offline' : 'Loading engine'}
          {ready && <Arrow />}
        </button>
      </motion.div>
    </div>
  );
}

export function Footer() {
  return (
    <footer className="foot">
      <div className="wrap">
        <div>
          <span className="label" style={{ color: '#fff' }}>Affected Tests</span>
          <p>
            The analysis is performed by the plugin's real discovery engine, compiled for Java 21 and executed locally in your browser. Nothing leaves your device.
          </p>
        </div>
        <div>
          <span className="label">Links</span>
          <p>
            <a href={DOCS_URL}>Documentation</a>
          </p>
          <p>
            <a href={PORTAL_URL} target="_blank" rel="noreferrer">Gradle Plugin Portal</a>
          </p>
          <p>
            <a href={MAVEN_URL} target="_blank" rel="noreferrer">Maven Central</a>
          </p>
          <p>
            <a href={REPO_URL} target="_blank" rel="noreferrer">Source on GitHub</a>
          </p>
          <p>
            Built with <a href="https://cheerpj.com" target="_blank" rel="noreferrer">CheerpJ</a>
          </p>
        </div>
      </div>
    </footer>
  );
}

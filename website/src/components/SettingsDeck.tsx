import { AnimatePresence, motion } from 'motion/react';
import { useEffect, useState, type MouseEvent } from 'react';
import { GROUPS, dslSummary, isModified, renderDsl, type Defaults, type GroupDef, type Overrides, type SettingValue } from '../settings/catalog';
import { CodeView } from './CodeView';
import { Field } from './Controls';
import { Close } from './Icons';

interface DeckProps {
  defaults: Defaults;
  overrides: Overrides;
  setOpenGroup: (id: string | null) => void;
  advanced: boolean;
  setAdvanced: (open: boolean) => void;
}

const modifiedCount = (group: GroupDef, overrides: Overrides, defaults: Defaults) =>
  group.settings.filter((s) => isModified(s, overrides[s.key], defaults)).length;

const spotlight = (e: MouseEvent<HTMLElement>) => {
  const rect = e.currentTarget.getBoundingClientRect();
  e.currentTarget.style.setProperty('--mx', `${e.clientX - rect.left}px`);
  e.currentTarget.style.setProperty('--my', `${e.clientY - rect.top}px`);
};

function GroupCard({ group, defaults, overrides, onOpen, index }: { group: GroupDef; defaults: Defaults; overrides: Overrides; onOpen: () => void; index: number }) {
  const modified = modifiedCount(group, overrides, defaults);
  return (
    <motion.button
      layoutId={`group-${group.id}`}
      className="card"
      onClick={onOpen}
      onMouseMove={spotlight}
      initial={{ opacity: 0, y: 28 }}
      whileInView={{ opacity: 1, y: 0 }}
      viewport={{ once: true, margin: '-60px' }}
      transition={{ duration: 0.6, delay: (index % 2) * 0.08, ease: [0.22, 1, 0.36, 1] }}
    >
      <div className="top">
        <span className="label">{group.code}</span>
        {modified > 0 ? <span className="badge">{modified} changed</span> : <span className="open-hint">Edit →</span>}
      </div>
      <div>
        <h3>{group.title}</h3>
        <p className="tagline">{group.tagline}</p>
      </div>
      <div className="summary">
        {group.settings.slice(0, 3).map((s) => {
          const value = overrides[s.key] ?? defaults[s.key];
          return (
            <span key={s.key} className={`pill${isModified(s, overrides[s.key], defaults) ? ' mod' : ''}`}>
              {value === undefined ? `${s.key} · mode default` : `${s.key} = ${dslSummary(value)}`}
            </span>
          );
        })}
      </div>
    </motion.button>
  );
}

export function SettingsDeck({ defaults, overrides, setOpenGroup, advanced, setAdvanced }: DeckProps) {
  const core = GROUPS.filter((g) => g.tier === 'core');
  const extra = GROUPS.filter((g) => g.tier === 'advanced');
  const advancedModified = extra.reduce((n, g) => n + modifiedCount(g, overrides, defaults), 0);

  return (
    <div>
      <div className="deck">
        {core.map((g, i) => (
          <GroupCard key={g.id} group={g} index={i} defaults={defaults} overrides={overrides} onOpen={() => setOpenGroup(g.id)} />
        ))}
      </div>
      <button className={`advanced-toggle${advanced ? ' open' : ''}`} onClick={() => setAdvanced(!advanced)} aria-expanded={advanced}>
        <span>
          <span className="label" style={{ color: '#fff' }}>
            Advanced settings
          </span>
          <span className="label" style={{ marginLeft: 18 }}>
            {extra.reduce((n, g) => n + g.settings.length, 0)} more
            {advancedModified > 0 ? ` · ${advancedModified} modified` : ''}
          </span>
        </span>
        <span className="plus" />
      </button>
      <AnimatePresence initial={false}>
        {advanced && (
          <motion.div initial={{ height: 0, opacity: 0 }} animate={{ height: 'auto', opacity: 1 }} exit={{ height: 0, opacity: 0 }} transition={{ duration: 0.6, ease: [0.22, 1, 0.36, 1] }} style={{ overflow: 'hidden' }}>
            <div className="deck" style={{ borderTop: 0 }}>
              {extra.map((g, i) => (
                <motion.div key={g.id} initial={{ opacity: 0, y: 20 }} animate={{ opacity: 1, y: 0 }} transition={{ delay: 0.12 + i * 0.06, duration: 0.5 }} style={{ display: 'contents' }}>
                  <GroupCard group={g} index={i} defaults={defaults} overrides={overrides} onOpen={() => setOpenGroup(g.id)} />
                </motion.div>
              ))}
            </div>
          </motion.div>
        )}
      </AnimatePresence>
    </div>
  );
}

interface SheetProps {
  group: GroupDef;
  defaults: Defaults;
  overrides: Overrides;
  onChange: (key: string, value: SettingValue | undefined) => void;
  onClose: () => void;
}

export function GroupSheet({ group, defaults, overrides, onChange, onClose }: SheetProps) {
  useEffect(() => {
    const onKey = (e: KeyboardEvent) => e.key === 'Escape' && onClose();
    window.addEventListener('keydown', onKey);
    return () => window.removeEventListener('keydown', onKey);
  }, [onClose]);

  return (
    <>
      <motion.div className="backdrop" initial={{ opacity: 0 }} animate={{ opacity: 1 }} exit={{ opacity: 0 }} onClick={onClose} />
      <div className="sheet-wrap">
        <motion.div layoutId={`group-${group.id}`} className="sheet" role="dialog" aria-modal="true" aria-label={group.title} transition={{ type: 'spring', stiffness: 260, damping: 32 }}>
          <div className="sheet-head">
            <div>
              <span className="label">{group.code}</span>
              <h3>{group.title}</h3>
              <p>{group.tagline}</p>
            </div>
            <button className="icon-btn" aria-label="Close" onClick={onClose} autoFocus>
              <Close />
            </button>
          </div>
          <motion.div initial={{ opacity: 0 }} animate={{ opacity: 1 }} exit={{ opacity: 0 }} transition={{ delay: 0.15, duration: 0.3 }}>
            {group.settings.map((def) => (
              <Field key={def.key} def={def} value={overrides[def.key]} defaults={defaults} onChange={onChange} />
            ))}
          </motion.div>
        </motion.div>
      </div>
    </>
  );
}

export function ConfigSnippet({ overrides, defaults }: { overrides: Overrides; defaults: Defaults }) {
  const dsl = renderDsl(overrides, defaults);
  const [copied, setCopied] = useState(false);
  const copy = async () => {
    await navigator.clipboard.writeText(dsl);
    setCopied(true);
    window.setTimeout(() => setCopied(false), 1600);
  };
  return (
    <div className="snippet">
      <div className="pane-head">
        <span className="label">build.gradle · your configuration</span>
        <button className="reset" onClick={copy}>
          {copied ? 'Copied' : 'Copy'}
        </button>
      </div>
      <CodeView path="build.gradle" content={dsl} />
    </div>
  );
}

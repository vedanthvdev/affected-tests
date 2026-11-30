import { motion } from 'motion/react';
import { useId, useState, type KeyboardEvent } from 'react';
import { dslValue, isModified, type Defaults, type Option, type SettingDef, type SettingValue } from '../settings/catalog';
import { Close } from './Icons';

interface FieldProps {
  def: SettingDef;
  value: SettingValue | undefined;
  defaults: Defaults;
  onChange: (key: string, value: SettingValue | undefined) => void;
}

function Segmented({ options, value, onSelect }: { options: Option[]; value: string; onSelect: (v: string) => void }) {
  const id = useId();
  const active = options.find((o) => o.value === value);
  return (
    <>
      <div className="seg" role="radiogroup">
        {options.map((o) => (
          <button key={o.value} role="radio" aria-checked={o.value === value} className={o.value === value ? 'on' : ''} onClick={() => onSelect(o.value)}>
            {o.value === value && <motion.i layoutId={`thumb-${id}`} className="thumb" transition={{ type: 'spring', stiffness: 420, damping: 36 }} />}
            <span>{o.label}</span>
          </button>
        ))}
      </div>
      {active?.hint && <div className="seg-hint">{active.hint}</div>}
    </>
  );
}

function Chips({ options, value, onChange }: { options: Option[]; value: string[]; onChange: (v: string[]) => void }) {
  return (
    <div className="chips">
      {options.map((o) => {
        const on = value.includes(o.value);
        return (
          <button key={o.value} className={`chip${on ? ' on' : ''}`} aria-pressed={on} onClick={() => onChange(on ? value.filter((v) => v !== o.value) : [...value, o.value])}>
            {o.label}
          </button>
        );
      })}
    </div>
  );
}

function Stepper({ value, min, max, onChange }: { value: number; min: number; max: number; onChange: (v: number) => void }) {
  return (
    <div className="stepper">
      <button aria-label="Decrease" disabled={value <= min} onClick={() => onChange(value - 1)}>
        −
      </button>
      <output>{value}</output>
      <button aria-label="Increase" disabled={value >= max} onClick={() => onChange(value + 1)}>
        +
      </button>
    </div>
  );
}

function Switch({ on, onChange }: { on: boolean; onChange: (v: boolean) => void }) {
  return (
    <button role="switch" aria-checked={on} className={`switch${on ? ' on' : ''}`} onClick={() => onChange(!on)}>
      <i />
    </button>
  );
}

function ListEditor({ value, placeholder, onChange }: { value: string[]; placeholder: string; onChange: (v: string[]) => void }) {
  const [draft, setDraft] = useState('');
  const commit = () => {
    const item = draft.trim();
    if (item && !value.includes(item)) onChange([...value, item]);
    setDraft('');
  };
  const onKey = (e: KeyboardEvent<HTMLInputElement>) => {
    if (e.key === 'Enter') {
      e.preventDefault();
      commit();
    }
  };
  return (
    <div className="chips">
      {value.map((item) => (
        <motion.span layout key={item} className="chip tag" initial={{ opacity: 0, scale: 0.8 }} animate={{ opacity: 1, scale: 1 }}>
          {item}
          <button aria-label={`Remove ${item}`} onClick={() => onChange(value.filter((v) => v !== item))}>
            <span style={{ display: 'block', width: 10 }}>
              <Close />
            </span>
          </button>
        </motion.span>
      ))}
      <input className="add-input" value={draft} placeholder={`Add · ${placeholder}`} onChange={(e) => setDraft(e.target.value)} onKeyDown={onKey} onBlur={commit} />
    </div>
  );
}

export function Field({ def, value, defaults, onChange }: FieldProps) {
  const base = defaults[def.key];
  const current = value ?? base;
  const modified = isModified(def, value, defaults);
  const set = (v: SettingValue) => onChange(def.key, v);

  return (
    <div className="field">
      <div className="field-top">
        <div className="field-title">
          <h4>{def.label}</h4>
          <code className="dsl-key">{def.key}</code>
        </div>
        {modified && (
          <button className="reset" onClick={() => onChange(def.key, undefined)}>
            Reset
          </button>
        )}
      </div>
      <p>{def.description}</p>
      {def.kind === 'choice' && (
        <Segmented
          options={def.unsetLabel ? [{ value: '', label: def.unsetLabel }, ...def.options] : def.options}
          value={typeof current === 'string' ? current : ''}
          onSelect={(v) => onChange(def.key, v === '' ? undefined : v)}
        />
      )}
      {def.kind === 'multi' && <Chips options={def.options} value={Array.isArray(current) ? current : []} onChange={set} />}
      {def.kind === 'number' && <Stepper value={typeof current === 'number' ? current : 0} min={def.min} max={def.max} onChange={set} />}
      {def.kind === 'bool' && <Switch on={current === true} onChange={set} />}
      {def.kind === 'list' && <ListEditor value={Array.isArray(current) ? current : []} placeholder={def.placeholder} onChange={set} />}
      {modified && base !== undefined && <div className="default-hint">Default · {def.key} = {dslValue(base)}</div>}
    </div>
  );
}

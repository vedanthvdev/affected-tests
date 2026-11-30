import { AnimatePresence, motion } from 'motion/react';
import { useMemo, useState } from 'react';
import type { Preset, Project, ProjectFile } from '../project/generate';
import { Chevron, Tick } from './Icons';
import { KIND_LABEL, kindStyle } from './kinds';

interface DirNode {
  name: string;
  path: string;
  dirs: DirNode[];
  files: ProjectFile[];
}

function buildTree(files: ProjectFile[]): DirNode {
  const root: DirNode = { name: '', path: '', dirs: [], files: [] };
  for (const file of files) {
    const parts = file.path.split('/');
    let node = root;
    parts.slice(0, -1).forEach((part, i) => {
      const path = parts.slice(0, i + 1).join('/');
      let next = node.dirs.find((d) => d.path === path);
      if (!next) {
        next = { name: part, path, dirs: [], files: [] };
        node.dirs.push(next);
      }
      node = next;
    });
    node.files.push(file);
  }
  const compress = (node: DirNode): DirNode => {
    let current = node;
    while (current.path !== '' && current.files.length === 0 && current.dirs.length === 1) {
      const only = current.dirs[0];
      current = { ...only, name: `${current.name}/${only.name}` };
    }
    return { ...current, dirs: current.dirs.map(compress) };
  };
  return compress(root);
}

const basename = (path: string) => path.slice(path.lastIndexOf('/') + 1);

interface TreeProps {
  node: DirNode;
  depth: number;
  forceOpen: boolean;
  open: Set<string>;
  toggle: (path: string) => void;
  changed: Set<string>;
  onToggleChanged: (path: string) => void;
  onOpenFile: (path: string) => void;
  modules: Set<string>;
}

function Tree({ node, depth, forceOpen, open, toggle, changed, onToggleChanged, onOpenFile, modules }: TreeProps) {
  const pad = (d: number) => ({ paddingLeft: 22 + d * 18 });
  return (
    <>
      {node.dirs.map((dir) => {
        const isOpen = forceOpen || open.has(dir.path);
        return (
          <div key={dir.path}>
            <button className="row dir" style={pad(depth)} onClick={() => toggle(dir.path)} aria-expanded={isOpen}>
              <Chevron open={isOpen} />
              <span className="name">{dir.name}</span>
              {depth === 0 && modules.has(dir.path) && <span className="mod-badge">Gradle module</span>}
            </button>
            <AnimatePresence initial={false}>
              {isOpen && (
                <motion.div
                  initial={{ height: 0, opacity: 0 }}
                  animate={{ height: 'auto', opacity: 1 }}
                  exit={{ height: 0, opacity: 0 }}
                  transition={{ duration: 0.32, ease: [0.22, 1, 0.36, 1] }}
                  style={{ overflow: 'hidden' }}
                >
                  <Tree node={dir} depth={depth + 1} forceOpen={forceOpen} open={open} toggle={toggle} changed={changed} onToggleChanged={onToggleChanged} onOpenFile={onOpenFile} modules={modules} />
                </motion.div>
              )}
            </AnimatePresence>
          </div>
        );
      })}
      {node.files.map((file) => {
        const on = changed.has(file.path);
        return (
          <div key={file.path} className={`row file${on ? ' changed' : ''}`} style={{ ...pad(depth), ...kindStyle(file.kind) }}>
            <button className={`box${on ? ' on' : ''}`} role="checkbox" aria-checked={on} aria-label={`Mark ${basename(file.path)} as changed`} onClick={() => onToggleChanged(file.path)}>
              {on && <Tick />}
            </button>
            <button className="row-open name" style={{ display: 'flex', alignItems: 'center', gap: 10, textAlign: 'left', minWidth: 0, flex: 1, minHeight: 32 }} onClick={() => onOpenFile(file.path)}>
              <i className="dot" />
              <span className="name">{basename(file.path)}</span>
            </button>
          </div>
        );
      })}
    </>
  );
}

interface ExplorerProps {
  project: Project;
  changed: string[];
  onToggleChanged: (path: string) => void;
  onApplyPreset: (preset: Preset) => void;
  onClear: () => void;
  onOpenFile: (path: string) => void;
}

export function Explorer({ project, changed, onToggleChanged, onApplyPreset, onClear, onOpenFile }: ExplorerProps) {
  const [query, setQuery] = useState('');
  const [open, setOpen] = useState<Set<string>>(() => new Set());
  const moduleSet = useMemo(() => new Set(project.modules), [project.modules]);
  const changedSet = useMemo(() => new Set(changed), [changed]);
  const needle = query.trim().toLowerCase();
  const visible = useMemo(
    () => (needle ? project.files.filter((f) => f.path.toLowerCase().includes(needle)) : project.files),
    [needle, project.files],
  );
  const tree = useMemo(() => buildTree(visible), [visible]);
  const toggle = (path: string) =>
    setOpen((prev) => {
      const next = new Set(prev);
      if (!next.delete(path)) next.add(path);
      return next;
    });
  const activePreset = project.presets.find(
    (p) => p.files.length === changed.length && p.files.every((f) => changedSet.has(f)),
  );

  return (
    <div className="explorer">
      <div className="pane">
        <div className="pane-head">
          <span className="label">acme-shop · {project.moduleCount} Gradle modules</span>
          <input className="search" placeholder="Search files" value={query} onChange={(e) => setQuery(e.target.value)} aria-label="Search files" />
        </div>
        <div className="tree">
          {visible.length === 0 ? (
            <div className="empty" style={{ margin: 24 }}>No files match “{query}”.</div>
          ) : (
            <Tree node={tree} depth={0} forceOpen={needle.length > 0} open={open} toggle={toggle} changed={changedSet} onToggleChanged={onToggleChanged} onOpenFile={onOpenFile} modules={moduleSet} />
          )}
        </div>
        <div className="legend">
          {(Object.keys(KIND_LABEL) as (keyof typeof KIND_LABEL)[]).map((k) => (
            <span key={k} style={kindStyle(k)}>
              <i className="dot" />
              {KIND_LABEL[k]}
            </span>
          ))}
        </div>
      </div>
      <div className="pane">
        <div className="pane-head">
          <span className="label">Quick scenarios</span>
        </div>
        <div className="payload">
          <div className="presets">
            {project.presets.map((p) => (
              <button key={p.id} className={`preset${activePreset?.id === p.id ? ' active' : ''}`} onClick={() => onApplyPreset(p)}>
                <b>{p.title}</b>
                <span>{p.hint}</span>
              </button>
            ))}
          </div>
          <div>
            <div className="pane-head" style={{ padding: '0 0 14px', border: 0 }}>
              <span className="label">Changed files · {changed.length}</span>
              {changed.length > 0 && (
                <button className="reset" onClick={onClear}>
                  Clear
                </button>
              )}
            </div>
            <div className="changed-list">
              <AnimatePresence initial={false}>
                {changed.map((path) => (
                  <motion.div key={path} layout initial={{ opacity: 0, x: 24 }} animate={{ opacity: 1, x: 0 }} exit={{ opacity: 0, x: -24, height: 0, marginBottom: 0 }} transition={{ duration: 0.3 }} className="changed-item">
                    <span className="path" title={path}>
                      <bdo dir="ltr">{path}</bdo>
                    </span>
                    <button aria-label={`Remove ${path}`} onClick={() => onToggleChanged(path)}>
                      ×
                    </button>
                  </motion.div>
                ))}
              </AnimatePresence>
              {changed.length === 0 && <div className="empty">No files changed. That is a valid diff too, so you can run it as is or pick a file or scenario.</div>}
            </div>
          </div>
        </div>
      </div>
    </div>
  );
}

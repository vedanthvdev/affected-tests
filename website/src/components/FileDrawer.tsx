import { motion } from 'motion/react';
import { useEffect, useRef } from 'react';
import type { ProjectFile } from '../project/generate';
import { CodeView } from './CodeView';
import { Close } from './Icons';
import { KIND_LABEL, kindStyle } from './kinds';

interface Props {
  file: ProjectFile;
  changed: boolean;
  onToggleChanged: () => void;
  onClose: () => void;
}

export function FileDrawer({ file, changed, onToggleChanged, onClose }: Props) {
  const closeRef = useRef<HTMLButtonElement>(null);
  const name = file.path.slice(file.path.lastIndexOf('/') + 1);

  useEffect(() => {
    closeRef.current?.focus();
    const onKey = (e: KeyboardEvent) => e.key === 'Escape' && onClose();
    window.addEventListener('keydown', onKey);
    return () => window.removeEventListener('keydown', onKey);
  }, [onClose]);

  return (
    <>
      <motion.div className="backdrop" initial={{ opacity: 0 }} animate={{ opacity: 1 }} exit={{ opacity: 0 }} onClick={onClose} />
      <motion.aside
        className="drawer"
        role="dialog"
        aria-modal="true"
        aria-label={name}
        initial={{ x: '100%' }}
        animate={{ x: 0 }}
        exit={{ x: '100%' }}
        transition={{ type: 'spring', stiffness: 260, damping: 32 }}
      >
        <div className="drawer-head" style={kindStyle(file.kind)}>
          <div>
            <span className="kind-tag">{KIND_LABEL[file.kind]}</span>
            <h3>{name}</h3>
            <div className="crumbs">{file.path}</div>
          </div>
          <button ref={closeRef} className="icon-btn" aria-label="Close" onClick={onClose}>
            <Close />
          </button>
        </div>
        <div className="drawer-actions">
          <button className={`btn small${changed ? '' : ' solid'}`} onClick={onToggleChanged}>
            {changed ? 'Remove from diff' : 'Add to diff'}
          </button>
          <span className="note">{changed ? 'This file is part of the diff.' : 'Pretend this file was edited.'}</span>
        </div>
        <motion.div style={{ flex: 1, minHeight: 0, display: 'flex', flexDirection: 'column' }} initial={{ opacity: 0, y: 12 }} animate={{ opacity: 1, y: 0 }} transition={{ delay: 0.18, duration: 0.4 }}>
          <CodeView path={file.path} content={file.content} />
        </motion.div>
      </motion.aside>
    </>
  );
}

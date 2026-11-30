export const Chevron = ({ open }: { open: boolean }) => (
  <svg className={`chev${open ? ' open' : ''}`} viewBox="0 0 14 14" fill="none" stroke="currentColor" strokeWidth="1.5">
    <path d="M5 2l5 5-5 5" />
  </svg>
);

export const Tick = () => (
  <svg viewBox="0 0 12 12" fill="none" strokeWidth="2">
    <path d="M2 6.5l2.6 2.6L10 3.5" />
  </svg>
);

export const Close = () => (
  <svg viewBox="0 0 16 16" fill="none" strokeWidth="1.5">
    <path d="M2 2l12 12M14 2L2 14" />
  </svg>
);

export const Arrow = () => <span className="arrow">→</span>;

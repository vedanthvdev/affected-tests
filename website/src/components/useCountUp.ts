import { useEffect, useState } from 'react';

export function useCountUp(target: number, durationMs = 1600, delayMs = 0): number {
  const [value, setValue] = useState(0);

  useEffect(() => {
    if (window.matchMedia('(prefers-reduced-motion: reduce)').matches) {
      setValue(target);
      return;
    }
    let raf = 0;
    let startedAt = 0;
    const timer = window.setTimeout(() => {
      const step = (now: number) => {
        startedAt ||= now;
        const progress = Math.min(1, (now - startedAt) / durationMs);
        setValue(Math.round(target * (1 - Math.pow(1 - progress, 4))));
        if (progress < 1) raf = requestAnimationFrame(step);
      };
      raf = requestAnimationFrame(step);
    }, delayMs);
    return () => {
      window.clearTimeout(timer);
      cancelAnimationFrame(raf);
    };
  }, [target, durationMs, delayMs]);

  return value;
}

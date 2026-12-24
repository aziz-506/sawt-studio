import React, { useEffect, useRef, useState } from 'react';

export type MascotMood = 'idle' | 'listening' | 'thinking' | 'happy';

interface SawtMascotProps {
  mood?: MascotMood;
  amplitude?: number;
  size?: number | string;
  className?: string;
  trackCursor?: boolean;
  rounded?: number;
  onClick?: () => void;
}

/**
 * 60fps procedural SVG animation of the official Sawt Flow Vermilion (#FF421C) soundwave mascot.
 * Matches the Gemini character animation: independent 3-peak wave motion, natural horizontal-line
 * blinking (— —), curious left/right gaze, excited voice-reactive peaks, and happy squint eyes.
 */
export const SawtMascot: React.FC<SawtMascotProps> = ({
  mood = 'idle',
  amplitude = 0.25,
  size = 160,
  className = '',
  trackCursor = false,
  rounded = 28,
  onClick,
}) => {
  const svgRef = useRef<SVGSVGElement | null>(null);
  const cursorRef = useRef({ x: 0, y: 0 });
  const [frameState, setFrameState] = useState({
    pL: 32,
    pC: 16,
    pR: 31,
    vL: 55,
    vR: 54,
    eyeScaleY: 1,
    eyeScaleX: 1,
    eyeOx: 0,
    eyeOy: 0,
    happy: false,
  });

  useEffect(() => {
    if (!trackCursor) return;
    const onMove = (e: MouseEvent) => {
      const el = svgRef.current;
      if (!el) return;
      const r = el.getBoundingClientRect();
      const cx = r.left + r.width / 2;
      const cy = r.top + r.height / 2;
      const nx = Math.max(-1, Math.min(1, (e.clientX - cx) / 360));
      const ny = Math.max(-1, Math.min(1, (e.clientY - cy) / 360));
      cursorRef.current = { x: nx * 4.5, y: ny * 2.5 };
    };
    window.addEventListener('mousemove', onMove, { passive: true });
    return () => window.removeEventListener('mousemove', onMove);
  }, [trackCursor]);

  useEffect(() => {
    let raf = 0;
    const t0 = performance.now();
    const tick = (now: number) => {
      const t = (now - t0) / 1000;
      const cycle = t % 3.45;
      let blink = 0;
      if (cycle >= 3.18 && cycle < 3.25) blink = (cycle - 3.18) / 0.07;
      else if (cycle >= 3.25 && cycle < 3.33) blink = 1 - (cycle - 3.25) / 0.08;

      const cur = trackCursor ? cursorRef.current : { x: 0, y: 0 };
      let pL = 32,
        pC = 16,
        pR = 31,
        vL = 55,
        vR = 54,
        eyeScaleY = 1 - blink * 0.92,
        eyeScaleX = 1 + blink * 0.12,
        eyeOx = cur.x,
        eyeOy = cur.y,
        happy = false;

      if (mood === 'idle') {
        const w1 = Math.sin(t * 2.1) * 3.0;
        const w2 = Math.sin(t * 1.7 + 1.1) * 4.0;
        const w3 = Math.sin(t * 2.3 + 2.2) * 3.0;
        pL = 32 + w1;
        pC = 16 + w2;
        pR = 31 + w3;
        vL = 55 + (w1 + w2) * 0.35;
        vR = 54 + (w2 + w3) * 0.35;
        eyeOx = cur.x + Math.sin(t * 0.85) * 1.8;
        eyeOy = cur.y + w2 * 0.3;
      } else if (mood === 'listening') {
        const a = Math.max(0.2, Math.min(1, amplitude));
        pL = Math.max(13, 40 - a * 23 * (0.65 + 0.35 * Math.sin(t * 9.5)));
        pC = Math.max(5, 28 - a * 24 * (0.72 + 0.28 * Math.sin(t * 11.2 + 0.9)));
        pR = Math.max(13, 39 - a * 22 * (0.65 + 0.35 * Math.sin(t * 8.8 + 2.1)));
        vL = 56 - a * 7;
        vR = 55 - a * 7;
        eyeScaleY = (0.95 + a * 0.16) * (1 - blink * 0.88);
        eyeScaleX = 0.98 + a * 0.15;
        eyeOx = cur.x * 0.5 + Math.sin(t * 3.8) * 1.4;
        eyeOy = -a * 3.0;
      } else if (mood === 'thinking') {
        const wL = Math.sin(t * 5.2);
        const wC = Math.sin(t * 5.2 - 1.15);
        const wR = Math.sin(t * 5.2 - 2.3);
        pL = 34 - wL * 11;
        pC = 26 - wC * 13;
        pR = 33 - wR * 11;
        vL = 54 - (wL + wC) * 4;
        vR = 53 - (wC + wR) * 4;
        eyeScaleX = 0.72;
        eyeScaleY = 0.92 * (1 - blink * 0.9);
        eyeOx = Math.sin(t * 3.4) * 4.5;
        eyeOy = Math.cos(t * 5.2) * 1.5;
      } else if (mood === 'happy') {
        const b = Math.abs(Math.sin(t * 6.5)) * 5.0;
        pL = 30 - b;
        pC = 14 - b * 1.2;
        pR = 29 - b;
        vL = 52 - b * 0.4;
        vR = 51 - b * 0.4;
        eyeOy = -b * 0.5;
        happy = true;
      }

      setFrameState({ pL, pC, pR, vL, vR, eyeScaleY, eyeScaleX, eyeOx, eyeOy, happy });
      raf = requestAnimationFrame(tick);
    };
    raf = requestAnimationFrame(tick);
    return () => cancelAnimationFrame(raf);
  }, [mood, amplitude, trackCursor]);

  const { pL, pC, pR, vL, vR, eyeScaleY, eyeScaleX, eyeOx, eyeOy, happy } = frameState;
  const d = `M 0 100 L 0 78 C 3 ${pL + 12}, 11 ${pL}, 18.5 ${pL} C 24.5 ${pL}, 25.5 ${vL}, 30.5 ${vL} C 36.5 ${vL}, 40.5 ${pC}, 50 ${pC} C 59.5 ${pC}, 63.5 ${vR}, 69.5 ${vR} C 74.5 ${vR}, 75.5 ${pR}, 81.5 ${pR} C 89 ${pR}, 97 ${pR + 12}, 100 78 L 100 100 Z`;

  const eyeCy = 77.5 + eyeOy;
  const rx = 6.2 * eyeScaleX;
  const ry = Math.max(1.3, 12.2 * eyeScaleY);
  const lx = 40.5 + eyeOx;
  const rxPos = 59.5 + eyeOx;

  return (
    <svg
      ref={svgRef}
      viewBox="0 0 100 100"
      width={size}
      height={size}
      onClick={onClick}
      className={className}
      style={{
        borderRadius: rounded,
        display: 'block',
        userSelect: 'none',
        cursor: onClick ? 'pointer' : 'default',
      }}
      aria-label="Sawt Flow Mascot"
    >
      <rect x="0" y="0" width="100" height="100" fill="#FF421C" />
      <path d={d} fill="#FFFFFF" />
      {happy ? (
        <>
          <path
            d={`M ${lx - 5.5} ${eyeCy + 2} Q ${lx} ${eyeCy - 6} ${lx + 5.5} ${eyeCy + 2}`}
            fill="none"
            stroke="#FF421C"
            strokeWidth="4.6"
            strokeLinecap="round"
          />
          <path
            d={`M ${rxPos - 5.5} ${eyeCy + 2} Q ${rxPos} ${eyeCy - 6} ${rxPos + 5.5} ${eyeCy + 2}`}
            fill="none"
            stroke="#FF421C"
            strokeWidth="4.6"
            strokeLinecap="round"
          />
        </>
      ) : (
        <>
          <ellipse cx={lx} cy={eyeCy} rx={rx} ry={ry} fill="#FF421C" />
          <ellipse cx={rxPos} cy={eyeCy} rx={rx} ry={ry} fill="#FF421C" />
        </>
      )}
    </svg>
  );
};

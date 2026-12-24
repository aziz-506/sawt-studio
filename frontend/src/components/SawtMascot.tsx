import React, { useEffect, useRef } from 'react';

export type MascotMood = 'idle' | 'listening' | 'thinking' | 'happy';

export interface SawtMascotProps {
  mood?: MascotMood;
  amplitude?: number;
  size?: number | string;
  className?: string;
  trackCursor?: boolean;
  rounded?: number;
  /** When false, omits the solid #FF421C square so the white 3-peak soundwave + #FF421C eyes float cleanly over translucent Liquid Glass. Default: true. */
  drawVermilionBg?: boolean;
  onClick?: () => void;
}

const DEFAULT_PATH =
  'M 0 100 L 0 78 C 3 44, 11 32, 18.5 32 C 24.5 32, 25.5 55, 30.5 55 C 36.5 55, 40.5 16, 50 16 C 59.5 16, 63.5 54, 69.5 54 C 74.5 54, 75.5 31, 81.5 31 C 89 31, 97 43, 100 78 L 100 100 Z';

/**
 * 60fps procedural SVG animation of the official Sawt Flow Vermilion (#FF421C) soundwave mascot.
 * Uses direct SVG DOM ref mutations inside a single long-lived requestAnimationFrame loop
 * (zero per-frame React state updates or re-renders) and honors prefers-reduced-motion.
 */
export const SawtMascot: React.FC<SawtMascotProps> = ({
  mood = 'idle',
  amplitude = 0.25,
  size = 160,
  className = '',
  trackCursor = false,
  rounded = 28,
  drawVermilionBg = true,
  onClick,
}) => {
  const svgRef = useRef<SVGSVGElement | null>(null);
  const wavePathRef = useRef<SVGPathElement | null>(null);
  const normalEyesGroupRef = useRef<SVGGElement | null>(null);
  const happyEyesGroupRef = useRef<SVGGElement | null>(null);
  const leftEyeRef = useRef<SVGEllipseElement | null>(null);
  const rightEyeRef = useRef<SVGEllipseElement | null>(null);
  const leftHappyRef = useRef<SVGPathElement | null>(null);
  const rightHappyRef = useRef<SVGPathElement | null>(null);

  const cursorRef = useRef({ x: 0, y: 0 });
  const propsRef = useRef({ mood, amplitude, trackCursor });
  propsRef.current = { mood, amplitude, trackCursor };

  const applyStaticRef = useRef<(() => void) | null>(null);

  useEffect(() => {
    if (!trackCursor) {
      cursorRef.current = { x: 0, y: 0 };
      return;
    }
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
    let disposed = false;
    let lastHappy: boolean | null = null;
    const t0 = performance.now();

    const applyPose = (t: number) => {
      const { mood: curMood, amplitude: curAmp, trackCursor: curTrack } = propsRef.current;
      const cycle = t % 3.45;
      let blink = 0;
      if (cycle >= 3.18 && cycle < 3.25) blink = (cycle - 3.18) / 0.07;
      else if (cycle >= 3.25 && cycle < 3.33) blink = 1 - (cycle - 3.25) / 0.08;

      const cur = curTrack ? cursorRef.current : { x: 0, y: 0 };
      let pL = 32;
      let pC = 16;
      let pR = 31;
      let vL = 55;
      let vR = 54;
      let eyeScaleY = 1 - blink * 0.92;
      let eyeScaleX = 1 + blink * 0.12;
      let eyeOx = cur.x;
      let eyeOy = cur.y;
      let happy = false;

      if (curMood === 'idle') {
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
      } else if (curMood === 'listening') {
        const a = Math.max(0.2, Math.min(1, curAmp));
        pL = Math.max(13, 40 - a * 23 * (0.65 + 0.35 * Math.sin(t * 9.5)));
        pC = Math.max(5, 28 - a * 24 * (0.72 + 0.28 * Math.sin(t * 11.2 + 0.9)));
        pR = Math.max(13, 39 - a * 22 * (0.65 + 0.35 * Math.sin(t * 8.8 + 2.1)));
        vL = 56 - a * 7;
        vR = 55 - a * 7;
        eyeScaleY = (0.95 + a * 0.16) * (1 - blink * 0.88);
        eyeScaleX = 0.98 + a * 0.15;
        eyeOx = cur.x * 0.5 + Math.sin(t * 3.8) * 1.4;
        eyeOy = -a * 3.0;
      } else if (curMood === 'thinking') {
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
      } else if (curMood === 'happy') {
        const b = Math.abs(Math.sin(t * 6.5)) * 5.0;
        pL = 30 - b;
        pC = 14 - b * 1.2;
        pR = 29 - b;
        vL = 52 - b * 0.4;
        vR = 51 - b * 0.4;
        eyeOy = -b * 0.5;
        happy = true;
      }

      const d = `M 0 100 L 0 78 C 3 ${(pL + 12).toFixed(2)}, 11 ${pL.toFixed(2)}, 18.5 ${pL.toFixed(2)} C 24.5 ${pL.toFixed(2)}, 25.5 ${vL.toFixed(2)}, 30.5 ${vL.toFixed(2)} C 36.5 ${vL.toFixed(2)}, 40.5 ${pC.toFixed(2)}, 50 ${pC.toFixed(2)} C 59.5 ${pC.toFixed(2)}, 63.5 ${vR.toFixed(2)}, 69.5 ${vR.toFixed(2)} C 74.5 ${vR.toFixed(2)}, 75.5 ${pR.toFixed(2)}, 81.5 ${pR.toFixed(2)} C 89 ${pR.toFixed(2)}, 97 ${(pR + 12).toFixed(2)}, 100 78 L 100 100 Z`;
      wavePathRef.current?.setAttribute('d', d);

      const eyeCy = 77.5 + eyeOy;
      const rx = 6.2 * eyeScaleX;
      const ry = Math.max(1.3, 12.2 * eyeScaleY);
      const lx = 40.5 + eyeOx;
      const rxPos = 59.5 + eyeOx;

      if (happy !== lastHappy) {
        lastHappy = happy;
        if (normalEyesGroupRef.current) {
          normalEyesGroupRef.current.style.display = happy ? 'none' : '';
        }
        if (happyEyesGroupRef.current) {
          happyEyesGroupRef.current.style.display = happy ? '' : 'none';
        }
      }

      if (happy) {
        leftHappyRef.current?.setAttribute(
          'd',
          `M ${(lx - 5.5).toFixed(2)} ${(eyeCy + 2).toFixed(2)} Q ${lx.toFixed(2)} ${(eyeCy - 6).toFixed(2)} ${(lx + 5.5).toFixed(2)} ${(eyeCy + 2).toFixed(2)}`,
        );
        rightHappyRef.current?.setAttribute(
          'd',
          `M ${(rxPos - 5.5).toFixed(2)} ${(eyeCy + 2).toFixed(2)} Q ${rxPos.toFixed(2)} ${(eyeCy - 6).toFixed(2)} ${(rxPos + 5.5).toFixed(2)} ${(eyeCy + 2).toFixed(2)}`,
        );
      } else {
        const cyStr = eyeCy.toFixed(2);
        const rxStr = rx.toFixed(2);
        const ryStr = ry.toFixed(2);
        if (leftEyeRef.current) {
          leftEyeRef.current.setAttribute('cx', lx.toFixed(2));
          leftEyeRef.current.setAttribute('cy', cyStr);
          leftEyeRef.current.setAttribute('rx', rxStr);
          leftEyeRef.current.setAttribute('ry', ryStr);
        }
        if (rightEyeRef.current) {
          rightEyeRef.current.setAttribute('cx', rxPos.toFixed(2));
          rightEyeRef.current.setAttribute('cy', cyStr);
          rightEyeRef.current.setAttribute('rx', rxStr);
          rightEyeRef.current.setAttribute('ry', ryStr);
        }
      }
    };

    const applyStaticPose = () => applyPose(0.4);
    applyStaticRef.current = applyStaticPose;

    const tick = (now: number) => {
      if (disposed) return;
      applyPose((now - t0) / 1000);
      raf = requestAnimationFrame(tick);
    };

    const mq =
      typeof window !== 'undefined' && typeof window.matchMedia === 'function'
        ? window.matchMedia('(prefers-reduced-motion: reduce)')
        : null;

    const startOrStop = (reduced: boolean) => {
      if (raf) {
        cancelAnimationFrame(raf);
        raf = 0;
      }
      if (reduced) {
        applyStaticPose();
      } else if (!disposed) {
        raf = requestAnimationFrame(tick);
      }
    };

    startOrStop(Boolean(mq?.matches));

    const onMotionChange = (e: MediaQueryListEvent) => startOrStop(e.matches);
    mq?.addEventListener('change', onMotionChange);

    return () => {
      disposed = true;
      if (raf) cancelAnimationFrame(raf);
      mq?.removeEventListener('change', onMotionChange);
      applyStaticRef.current = null;
    };
  }, []);

  useEffect(() => {
    if (
      typeof window !== 'undefined' &&
      typeof window.matchMedia === 'function' &&
      window.matchMedia('(prefers-reduced-motion: reduce)').matches
    ) {
      applyStaticRef.current?.();
    }
  }, [mood, amplitude]);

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
        cursor: onClick ? 'pointer' : 'inherit',
        filter: !drawVermilionBg ? 'drop-shadow(0 1px 2px rgba(14,11,10,0.34))' : undefined,
      }}
      aria-label="Sawt Flow Mascot"
    >
      {drawVermilionBg && <rect x="0" y="0" width="100" height="100" fill="#FF421C" />}
      <path ref={wavePathRef} d={DEFAULT_PATH} fill="#FFFFFF" />
      <g ref={normalEyesGroupRef} style={{ display: mood === 'happy' ? 'none' : '' }}>
        <ellipse ref={leftEyeRef} cx={40.5} cy={77.5} rx={6.2} ry={12.2} fill="#FF421C" />
        <ellipse ref={rightEyeRef} cx={59.5} cy={77.5} rx={6.2} ry={12.2} fill="#FF421C" />
      </g>
      <g ref={happyEyesGroupRef} style={{ display: mood === 'happy' ? '' : 'none' }}>
        <path
          ref={leftHappyRef}
          d="M 35 79.5 Q 40.5 71.5 46 79.5"
          fill="none"
          stroke="#FF421C"
          strokeWidth="4.6"
          strokeLinecap="round"
        />
        <path
          ref={rightHappyRef}
          d="M 54 79.5 Q 59.5 71.5 65 79.5"
          fill="none"
          stroke="#FF421C"
          strokeWidth="4.6"
          strokeLinecap="round"
        />
      </g>
    </svg>
  );
};

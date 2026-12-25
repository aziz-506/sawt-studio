import React, { useCallback, useEffect, useLayoutEffect, useMemo, useRef, useState } from 'react';
import { HugeiconsIcon } from '@hugeicons/react';
import {
  Cancel01Icon,
  Mic01Icon,
  Moon02Icon,
  MoveIcon,
  RotateLeft01Icon,
  SlidersHorizontalIcon,
  SparklesIcon,
  Sun02Icon,
  Tick02Icon,
} from '@hugeicons/core-free-icons';
import {
  GlassButton,
  GlassButtonGroup,
  GlassButtonGroupItem,
  GlassLayer,
  GlassTabs,
  followGlass,
  type GlassOptics,
} from '@/components/liquid-glass';
import { RangeSlider } from '@/components/liquid-glass/controls/RangeSlider';
import { Switch } from '@/components/liquid-glass/controls/Switch';
import { toast } from '@/components/liquid-glass/glass-toast';
import { SawtMascot } from '@/components/SawtMascot';

export type PillState = 'idle' | 'recording' | 'transcribing' | 'undo' | 'snoozed';
type GlassPreset = 'auto' | 'clear' | 'obsidian' | 'vermilion';
type DockEdge = 'left' | 'right';

export interface FloatingPillPlaygroundProps {
  isAr: boolean;
  pageTheme: 'dark' | 'light';
}

const DEFAULT_BLUR = 55;
const DEFAULT_OPACITY = 62;
const DEFAULT_REFRACTION = 65;
const EDGE_PAD = 14;

const EQ_DOT_DELAYS_MS = [0, 110, 240, 70, 310, 150, 280, 90, 210];
const EQ_DOT_HEIGHTS_PX = [8, 12, 17, 13, 21, 16, 18, 11, 8];
const SHIMMER_DELAYS_MS = [0, 140, 280, 420, 560];

const DICTATED_SAMPLES = [
  {
    ar: 'أبشر طال عمرك، جهزت نسخة Sawt Flow بالزجاج السائل وبأرسلها لك الحين.',
    en: 'Got it — Sawt Flow with real Liquid Glass is ready, sending it over now.',
  },
  {
    ar: 'الموعد بكرة الساعة 10 الصباح في الرياض، والإملاء شغال 100% أوفلاين.',
    en: 'Meeting is tomorrow at 10 AM in Riyadh — 100% offline Saudi & English dictation.',
  },
  {
    ar: 'تم إخفاء الفقاعة 15 دقيقة وقت القراءة، وبرجعها بهزة خفيفة وقت ما أحتاج أكتب.',
    en: 'Snoozed the bubble for 15 min while reading — double-shake brings it right back.',
  },
];

let sharedAudioCtx: AudioContext | null = null;
const preloadedSfx: Partial<Record<'start' | 'confirm' | 'cancel', HTMLAudioElement>> = {};

function playFeltAcousticCue(kind: 'start' | 'confirm' | 'cancel') {
  if (typeof window === 'undefined') return;
  try {
    let el = preloadedSfx[kind];
    if (!el) {
      el = new Audio(`./sfx/${kind}.mp3`);
      el.preload = 'auto';
      el.volume = kind === 'cancel' ? 0.55 : 0.65;
      preloadedSfx[kind] = el;
    }
    el.currentTime = 0;
    const p = el.play();
    if (p && typeof p.catch === 'function') {
      p.catch(() => playSynthFallback(kind));
    }
    return;
  } catch {
    playSynthFallback(kind);
  }
}

function playSynthFallback(kind: 'start' | 'confirm' | 'cancel') {
  try {
    const AudioCtx =
      window.AudioContext ||
      (window as unknown as { webkitAudioContext?: typeof AudioContext }).webkitAudioContext;
    if (!AudioCtx) return;
    if (!sharedAudioCtx) sharedAudioCtx = new AudioCtx();
    if (sharedAudioCtx.state === 'suspended') void sharedAudioCtx.resume();
    const ctx = sharedAudioCtx;
    const now = ctx.currentTime;

    const lpf = ctx.createBiquadFilter();
    lpf.type = 'lowpass';
    lpf.Q.value = 0.707;
    lpf.frequency.value = kind === 'cancel' ? 900 : kind === 'confirm' ? 1600 : 1750;
    lpf.connect(ctx.destination);

    const strike = (freq: number, delaySec: number, decaySec: number, gainPeak: number) => {
      const osc = ctx.createOscillator();
      const gain = ctx.createGain();
      osc.type = 'sine';
      osc.frequency.setValueAtTime(freq, now + delaySec);
      gain.gain.setValueAtTime(0.0001, now + delaySec);
      gain.gain.linearRampToValueAtTime(gainPeak, now + delaySec + 0.0045);
      gain.gain.exponentialRampToValueAtTime(0.0001, now + delaySec + decaySec);
      osc.connect(gain);
      gain.connect(lpf);
      osc.start(now + delaySec);
      osc.stop(now + delaySec + decaySec + 0.02);
    };

    if (kind === 'start') {
      strike(587.33, 0, 0.09, 0.065);
      strike(880.0, 0.036, 0.13, 0.075);
    } else if (kind === 'confirm') {
      strike(783.99, 0, 0.075, 0.055);
      strike(587.33, 0.026, 0.11, 0.065);
    } else {
      strike(220.0, 0, 0.065, 0.06);
    }
  } catch {
    // Audio playback optional when blocked by browser autoplay policy
  }
}

function formatCountdown(totalSeconds: number): string {
  const safe = Math.max(0, Math.floor(totalSeconds));
  const mins = Math.floor(safe / 60);
  const secs = safe % 60;
  return `${String(mins).padStart(2, '0')}:${String(secs).padStart(2, '0')}`;
}

export const FloatingPillPlayground: React.FC<FloatingPillPlaygroundProps> = ({
  isAr,
  pageTheme,
}) => {
  const [pillState, setPillState] = useState<PillState>('idle');
  const [blurPct, setBlurPct] = useState<number>(DEFAULT_BLUR);
  const [opacityPct, setOpacityPct] = useState<number>(DEFAULT_OPACITY);
  const [refractionPct, setRefractionPct] = useState<number>(DEFAULT_REFRACTION);
  const [glassPreset, setGlassPreset] = useState<GlassPreset>('auto');
  const [lightStage, setLightStage] = useState<boolean>(false);
  const [autoShrink, setAutoShrink] = useState<boolean>(false);
  const [isIdleShrunk, setIsIdleShrunk] = useState<boolean>(false);

  const [snoozeSecondsLeft, setSnoozeSecondsLeft] = useState<number>(0);
  const [dictationIndex, setDictationIndex] = useState<number>(0);
  const [prevDictationIndex, setPrevDictationIndex] = useState<number>(0);
  const [hasNewDictation, setHasNewDictation] = useState<boolean>(false);

  // Logical edge dock + vertical position (survives stage resize & pill width morphs cleanly)
  const [dockEdge, setDockEdge] = useState<DockEdge>('right');
  const [yPx, setYPx] = useState<number>(214);
  const [isDragging, setIsDragging] = useState<boolean>(false);
  const [showSnoozeTarget, setShowSnoozeTarget] = useState<boolean>(false);
  const [overSnoozeTarget, setOverSnoozeTarget] = useState<boolean>(false);

  const stageRef = useRef<HTMLDivElement | null>(null);
  const handleRef = useRef<HTMLDivElement | null>(null);
  const posRef = useRef<{ x: number; y: number }>({ x: 340, y: 214 });
  const snapRafRef = useRef<number>(0);
  const confirmTimerRef = useRef<number | null>(null);
  const undoTimerRef = useRef<number | null>(null);

  const dragRef = useRef<{
    active: boolean;
    pointerId: number;
    startClientX: number;
    startClientY: number;
    startX: number;
    startY: number;
    moved: boolean;
    overTarget: boolean;
  }>({
    active: false,
    pointerId: -1,
    startClientX: 0,
    startClientY: 0,
    startX: 0,
    startY: 0,
    moved: false,
    overTarget: false,
  });

  const clearTimers = useCallback(() => {
    if (confirmTimerRef.current !== null) {
      window.clearTimeout(confirmTimerRef.current);
      confirmTimerRef.current = null;
    }
    if (undoTimerRef.current !== null) {
      window.clearTimeout(undoTimerRef.current);
      undoTimerRef.current = null;
    }
  }, []);

  const cancelSnapSpring = useCallback(() => {
    if (snapRafRef.current) {
      cancelAnimationFrame(snapRafRef.current);
      snapRafRef.current = 0;
    }
  }, []);

  const enterSnooze = useCallback(
    (minutes = 15) => {
      clearTimers();
      cancelSnapSpring();
      setIsDragging(false);
      setShowSnoozeTarget(false);
      setOverSnoozeTarget(false);
      setSnoozeSecondsLeft(minutes * 60);
      setPillState('snoozed');
      playFeltAcousticCue('cancel');
      toast.info(
        isAr ? `تم إخفاء الفقاعة لمدة ${minutes} دقيقة` : `Pill snoozed for ${minutes} min`,
        {
          description: isAr
            ? 'اضغط استيقاظ الآن لإرجاعها فوراً.'
            : 'Tap Wake Now anytime to restore it immediately.',
        },
      );
    },
    [cancelSnapSpring, clearTimers, isAr],
  );

  const wakeFromSnooze = useCallback(() => {
    clearTimers();
    setSnoozeSecondsLeft(0);
    setPillState('idle');
    setIsIdleShrunk(false);
    playFeltAcousticCue('start');
    toast.success(isAr ? 'عادت فقاعة Sawt Flow للعمل' : 'Sawt Flow pill is back');
  }, [clearTimers, isAr]);

  const selectState = useCallback(
    (next: PillState) => {
      clearTimers();
      setIsIdleShrunk(false);
      if (next === 'snoozed') {
        enterSnooze(15);
        return;
      }
      if (next === 'recording') {
        playFeltAcousticCue('start');
      }
      setSnoozeSecondsLeft(0);
      setPillState(next);
    },
    [clearTimers, enterSnooze],
  );

  const handleConfirmRecording = useCallback(() => {
    clearTimers();
    playFeltAcousticCue('confirm');
    setPillState('transcribing');
    confirmTimerRef.current = window.setTimeout(() => {
      confirmTimerRef.current = null;
      setDictationIndex((prev) => {
        setPrevDictationIndex(prev);
        return (prev + 1) % DICTATED_SAMPLES.length;
      });
      setHasNewDictation(true);
      setPillState('undo');
      undoTimerRef.current = window.setTimeout(() => {
        undoTimerRef.current = null;
        setPillState('idle');
      }, 3800);
    }, 950);
  }, [clearTimers]);

  const handleUndoInsertion = useCallback(() => {
    clearTimers();
    playFeltAcousticCue('cancel');
    setDictationIndex(prevDictationIndex);
    setHasNewDictation(false);
    setPillState('idle');
    toast.info(isAr ? 'تم التراجع عن آخر إدراج' : 'Reverted last dictation');
  }, [clearTimers, isAr, prevDictationIndex]);

  const handleCancelRecording = useCallback(() => {
    clearTimers();
    playFeltAcousticCue('cancel');
    setPillState('idle');
  }, [clearTimers]);

  const resetDefaults = useCallback(() => {
    setBlurPct(DEFAULT_BLUR);
    setOpacityPct(DEFAULT_OPACITY);
    setRefractionPct(DEFAULT_REFRACTION);
    setGlassPreset('auto');
    setLightStage(false);
    setAutoShrink(false);
    setIsIdleShrunk(false);
    toast.info(isAr ? 'تمت استعادة إعدادات الزجاج الافتراضية' : 'Liquid Glass defaults restored');
  }, [isAr]);

  // Live 1-second snooze countdown timer (15:00 -> 14:59 -> ... -> auto-wake at 00:00)
  useEffect(() => {
    if (pillState !== 'snoozed') return;
    const id = window.setInterval(() => {
      setSnoozeSecondsLeft((prev) => {
        if (prev <= 1) {
          window.clearInterval(id);
          setPillState('idle');
          return 0;
        }
        return prev - 1;
      });
    }, 1000);
    return () => window.clearInterval(id);
  }, [pillState]);

  // Auto-shrink preview timer when Switch is toggled ON during idle
  useEffect(() => {
    if (!autoShrink || pillState !== 'idle' || isDragging) {
      setIsIdleShrunk(false);
      return;
    }
    const id = window.setTimeout(() => setIsIdleShrunk(true), 1800);
    return () => window.clearTimeout(id);
  }, [autoShrink, pillState, isDragging]);

  useEffect(() => {
    return () => {
      clearTimers();
      cancelSnapSpring();
    };
  }, [clearTimers, cancelSnapSpring]);

  // Clamp and place handle from logical (dockEdge, yPx) on mount, resize, or pill width morph
  const syncHandlePosition = useCallback(() => {
    const stage = stageRef.current;
    const handle = handleRef.current;
    if (!stage || !handle || dragRef.current.active || snapRafRef.current) return;

    const stageW = stage.clientWidth;
    const stageH = stage.clientHeight;
    const handleW = handle.offsetWidth || (pillState === 'recording' ? 174 : pillState === 'undo' ? 106 : 44);
    const handleH = handle.offsetHeight || 44;

    const maxX = Math.max(EDGE_PAD, stageW - handleW - EDGE_PAD);
    const maxY = Math.max(EDGE_PAD, stageH - handleH - EDGE_PAD);
    const clampedX = dockEdge === 'left' ? EDGE_PAD : maxX;
    const clampedY = Math.max(EDGE_PAD, Math.min(maxY, yPx));

    posRef.current = { x: clampedX, y: clampedY };
    handle.style.left = `${clampedX}px`;
    handle.style.top = `${clampedY}px`;
    followGlass(handle);
  }, [dockEdge, yPx, pillState]);

  useLayoutEffect(() => {
    if (pillState === 'snoozed') return;
    syncHandlePosition();
    const rafId = requestAnimationFrame(() => syncHandlePosition());
    return () => cancelAnimationFrame(rafId);
  }, [pillState, isIdleShrunk, syncHandlePosition]);

  useEffect(() => {
    const stage = stageRef.current;
    if (!stage || typeof ResizeObserver === 'undefined') return;
    const ro = new ResizeObserver(() => syncHandlePosition());
    ro.observe(stage);
    return () => ro.disconnect();
  }, [syncHandlePosition]);

  // Pointer drag + damped harmonic spring edge-snapping + bottom-center snooze capture
  const onHandlePointerDown = (e: React.PointerEvent<HTMLDivElement>) => {
    if (e.button !== 0) return;
    // Allow direct clicks on Confirm / Cancel / Undo buttons without hijacking their click event
    if ((e.target as HTMLElement).closest('[data-pill-action]')) return;

    const handle = handleRef.current;
    if (!handle) return;

    cancelSnapSpring();
    setIsIdleShrunk(false);
    e.currentTarget.setPointerCapture(e.pointerId);

    dragRef.current = {
      active: true,
      pointerId: e.pointerId,
      startClientX: e.clientX,
      startClientY: e.clientY,
      startX: posRef.current.x,
      startY: posRef.current.y,
      moved: false,
      overTarget: false,
    };
  };

  const onHandlePointerMove = (e: React.PointerEvent<HTMLDivElement>) => {
    const d = dragRef.current;
    if (!d.active || e.pointerId !== d.pointerId) return;

    const stage = stageRef.current;
    const handle = handleRef.current;
    if (!stage || !handle) return;

    const dx = e.clientX - d.startClientX;
    const dy = e.clientY - d.startClientY;

    if (!d.moved && Math.hypot(dx, dy) > 6) {
      d.moved = true;
      setIsDragging(true);
    }
    if (!d.moved) return;

    const stageW = stage.clientWidth;
    const stageH = stage.clientHeight;
    const handleW = handle.offsetWidth || 44;
    const handleH = handle.offsetHeight || 44;

    const nextX = Math.max(EDGE_PAD, Math.min(stageW - handleW - EDGE_PAD, d.startX + dx));
    const nextY = Math.max(EDGE_PAD, Math.min(stageH - handleH - EDGE_PAD, d.startY + dy));

    posRef.current = { x: nextX, y: nextY };
    handle.style.left = `${nextX}px`;
    handle.style.top = `${nextY}px`;
    followGlass(handle);

    const centerX = nextX + handleW / 2;
    const centerY = nextY + handleH / 2;
    const nearBottom = centerY > stageH * 0.56;
    const targetX = stageW / 2;
    const targetY = stageH - 42;
    const overTarget = nearBottom && Math.hypot(centerX - targetX, centerY - targetY) < 92;

    d.overTarget = overTarget;
    setShowSnoozeTarget((prev) => (prev === nearBottom ? prev : nearBottom));
    setOverSnoozeTarget((prev) => (prev === overTarget ? prev : overTarget));
  };

  const finishDrag = (e: React.PointerEvent<HTMLDivElement>) => {
    const d = dragRef.current;
    if (!d.active || e.pointerId !== d.pointerId) return;

    d.active = false;
    try {
      e.currentTarget.releasePointerCapture(e.pointerId);
    } catch {
      // Ignore if capture already released
    }

    const wasMoved = d.moved;
    const droppedOnSnooze = d.overTarget;

    setIsDragging(false);
    setShowSnoozeTarget(false);
    setOverSnoozeTarget(false);

    if (!wasMoved) {
      if (pillState === 'idle') {
        selectState('recording');
      }
      return;
    }

    if (droppedOnSnooze) {
      enterSnooze(15);
      return;
    }

    const stage = stageRef.current;
    const handle = handleRef.current;
    if (!stage || !handle) return;

    const stageW = stage.clientWidth;
    const handleW = handle.offsetWidth || 44;
    const curX = posRef.current.x;
    const curY = posRef.current.y;
    const nextEdge: DockEdge = curX + handleW / 2 < stageW / 2 ? 'left' : 'right';
    const snapX = nextEdge === 'left' ? EDGE_PAD : Math.max(EDGE_PAD, stageW - handleW - EDGE_PAD);

    const reducedMotion =
      typeof window !== 'undefined' &&
      typeof window.matchMedia === 'function' &&
      window.matchMedia('(prefers-reduced-motion: reduce)').matches;

    setDockEdge(nextEdge);
    setYPx(curY);

    if (reducedMotion || Math.abs(curX - snapX) < 1) {
      posRef.current = { x: snapX, y: curY };
      handle.style.left = `${snapX}px`;
      handle.style.top = `${curY}px`;
      followGlass(handle);
      return;
    }

    let x = curX;
    let vx = 0;
    let prevTime = performance.now();
    const stiffness = 480;
    const damping = 36;

    const stepSpring = (now: number) => {
      let rem = Math.min(0.12, Math.max(0.004, (now - prevTime) / 1000));
      prevTime = now;

      while (rem > 0) {
        const dt = Math.min(0.016, rem);
        const ax = -stiffness * (x - snapX) - damping * vx;
        vx += ax * dt;
        x += vx * dt;
        rem -= dt;
      }

      if (Math.abs(x - snapX) < 1.2 && Math.abs(vx) < 12) {
        x = snapX;
        posRef.current = { x, y: curY };
        if (handleRef.current) {
          handleRef.current.style.left = `${x}px`;
          followGlass(handleRef.current);
        }
        snapRafRef.current = 0;
        return;
      }

      posRef.current = { x, y: curY };
      if (handleRef.current) {
        handleRef.current.style.left = `${x.toFixed(1)}px`;
        followGlass(handleRef.current);
      }
      snapRafRef.current = requestAnimationFrame(stepSpring);
    };

    snapRafRef.current = requestAnimationFrame(stepSpring);
  };

  // Real live WebGL2 slider -> shader uniform mappings (60fps, zero canvas teardown)
  const blurPx = Number(((blurPct / 100) * 18).toFixed(1));
  const tintVal = Number((0.08 + ((opacityPct - 15) / 80) * 0.76).toFixed(3));
  const refNorm = refractionPct / 100;

  const resolvedTintHex = useMemo(() => {
    if (glassPreset === 'obsidian') return '#1C1716';
    if (glassPreset === 'vermilion') return '#FF421C';
    if (glassPreset === 'clear') return '#FFFFFF';
    return lightStage ? '#FFFFFF' : '#F4EFEA';
  }, [glassPreset, lightStage]);

  const resolvedBorderHex = glassPreset === 'vermilion' ? '#FFD6CC' : '#FFFFFF';

  const pillOptics = useMemo<GlassOptics>(
    () => ({
      bendMode: 'bezel',
      bendDepth: 0.44,
      refraction: Number((refNorm * 2.5).toFixed(2)),
      dispersion: Number((refNorm * 0.85).toFixed(2)),
      zoom: Number((1 + refNorm * 0.08).toFixed(3)),
      rimShine: Number((0.3 + refNorm * 0.5).toFixed(2)),
      saturation: 1.35,
      tintColor: resolvedTintHex,
      borderColor: resolvedBorderHex,
      borderAlpha: 0.44,
      borderWidth: 1,
      outlineColor: '#000000',
      outlineAlpha: 0.16,
      outlineWidth: 0.8,
      light: 1.08,
      rim: 1.15,
      fresnel: 1.05,
      caustic: 0.9,
      cursorLight: true,
      mirror: 1.0,
      dark: {
        tintColor: resolvedTintHex,
        borderColor: resolvedBorderHex,
        borderAlpha: 0.44,
        outlineColor: '#000000',
        outlineAlpha: 0.22,
      },
    }),
    [refNorm, resolvedTintHex, resolvedBorderHex],
  );

  const pieceToneClass =
    glassPreset === 'vermilion' || glassPreset === 'obsidian'
      ? 'text-white'
      : 'text-[#161210] data-[glass-tone=dark]:text-white data-[glass-tone=light]:text-[#161210]';

  const activeDictation = DICTATED_SAMPLES[dictationIndex];
  const isShrunkBubble = pillState === 'idle' && autoShrink && isIdleShrunk;

  return (
    <section
      id="playground"
      data-testid="pill-playground"
      className="mx-auto max-w-6xl scroll-mt-20 px-5 py-10 sm:px-8"
    >
      {/* Editorial Section Header */}
      <div className="mb-6 flex flex-wrap items-end justify-between gap-4">
        <div className="max-w-2xl space-y-2">
          <div className="inline-flex items-center gap-2 rounded-full border border-[var(--sawt-border)] bg-[var(--sawt-surface)] px-3 py-1 text-xs font-semibold text-[#FF421C]">
            <HugeiconsIcon icon={SlidersHorizontalIcon} size={14} />
            <span>
              {isAr
                ? 'مختبر الزجاج السائل التفاعلي · مطابق لـ Android 1.9.0-beta'
                : 'Interactive Liquid Glass Lab · Matches Android 1.9.0-beta'}
            </span>
          </div>
          <h2 className="text-2xl font-extrabold tracking-tight text-[var(--sawt-text)] sm:text-3xl">
            {isAr
              ? 'جرّب فقاعة Sawt Flow — اسحب، سجّل، تراجع، وعدّل الزجاج لحظياً'
              : 'Try Sawt Flow Live — Drag, Dictate, Undo & Tune Glass'}
          </h2>
          <p className="text-sm leading-relaxed text-[var(--sawt-muted)] sm:text-[15px]">
            {isAr
              ? 'اسحب الفقاعة بحرية لأي طرف، اسحبها للأسفل لنوم 15 دقيقة، أو اضغطها لتجرّب ترتيب Wispr الدقيق (× إلغاء يسار · موجة صافية · ✓ تأكيد يمين) مع كبسولة التراجع الزجاجية في نفس المكان.'
              : 'Drag freely to either edge, drop at bottom-center for 15-min snooze, or tap to test the exact Wispr layout (× Cancel left · pure 9-bar wave · ✓ Done right) and in-place frosted glass Undo pill.'}
          </p>
        </div>

        <div className="flex items-center gap-2 rounded-full border border-[var(--sawt-border)] bg-[var(--sawt-surface)] px-3.5 py-2 text-xs text-[var(--sawt-muted)]">
          <HugeiconsIcon icon={MoveIcon} size={14} className="text-[#FF421C]" />
          <span>
            {isAr ? 'اسحب داخل المحادثة · اضغط للتسجيل' : 'Drag inside chat · Tap to dictate'}
          </span>
        </div>
      </div>

      {/* Main 2-Column Playground Layout */}
      <div className="grid grid-cols-1 gap-5 lg:grid-cols-[1.24fr_0.96fr]">
        {/* Left: Warm Brand-Aligned Simulated App Stage (Zero Purple, Zero Grid Cliché) */}
        <div
          ref={stageRef}
          data-testid="floating-pill-stage"
          data-pill-state={pillState}
          className={`relative min-h-[456px] overflow-hidden rounded-[28px] border sm:min-h-[488px] ${
            lightStage
              ? 'border-[#E3DAD5] bg-[#F5F1EE] text-[#161210]'
              : 'border-white/12 bg-[#120F0E] text-white'
          }`}
        >
          {/* Warm Multi-Tone Editorial Depth Lights for Authentic Liquid Glass Refraction */}
          <div
            aria-hidden="true"
            className="pointer-events-none absolute -top-20 -left-14 h-72 w-72 rounded-full"
            style={{
              background: lightStage
                ? 'radial-gradient(circle, rgba(255,66,28,0.34) 0%, rgba(255,122,69,0.14) 52%, transparent 74%)'
                : 'radial-gradient(circle, rgba(255,66,28,0.52) 0%, rgba(255,122,69,0.16) 52%, transparent 74%)',
            }}
          />
          <div
            aria-hidden="true"
            className="pointer-events-none absolute -top-12 -right-12 h-72 w-72 rounded-full"
            style={{
              background: lightStage
                ? 'radial-gradient(circle, rgba(217,119,6,0.26) 0%, rgba(245,158,11,0.10) 54%, transparent 74%)'
                : 'radial-gradient(circle, rgba(217,119,6,0.36) 0%, rgba(245,158,11,0.12) 54%, transparent 74%)',
            }}
          />
          <div
            aria-hidden="true"
            className="pointer-events-none absolute top-1/2 -left-16 h-64 w-64 -translate-y-1/2 rounded-full"
            style={{
              background: lightStage
                ? 'radial-gradient(circle, rgba(16,185,129,0.24) 0%, rgba(52,211,153,0.10) 52%, transparent 74%)'
                : 'radial-gradient(circle, rgba(16,185,129,0.34) 0%, rgba(52,211,153,0.12) 52%, transparent 74%)',
            }}
          />
          <div
            aria-hidden="true"
            className="pointer-events-none absolute -right-10 -bottom-16 h-72 w-72 rounded-full"
            style={{
              background: lightStage
                ? 'radial-gradient(circle, rgba(245,158,11,0.28) 0%, rgba(255,66,28,0.12) 54%, transparent 74%)'
                : 'radial-gradient(circle, rgba(245,158,11,0.40) 0%, rgba(255,66,28,0.18) 52%, transparent 74%)',
            }}
          />

          {/* Subtle Acoustic Contour Curves (no grid lines!) */}
          <svg
            aria-hidden="true"
            className="pointer-events-none absolute inset-0 h-full w-full"
            viewBox="0 0 640 488"
            preserveAspectRatio="none"
          >
            <path
              d="M 0 320 Q 160 250 320 305 T 640 275"
              fill="none"
              stroke={lightStage ? 'rgba(255,66,28,0.20)' : 'rgba(255,130,96,0.24)'}
              strokeWidth="1.8"
            />
            <path
              d="M 0 185 Q 190 230 360 168 T 640 198"
              fill="none"
              stroke={lightStage ? 'rgba(217,119,6,0.18)' : 'rgba(245,158,11,0.20)'}
              strokeWidth="1.4"
            />
          </svg>

          {/* Realistic Bilingual Saudi Chat Mock App Content (sits under the z-20 floating pill) */}
          <div className="pointer-events-none relative z-10 flex h-full min-h-[456px] flex-col justify-between p-4 select-none sm:min-h-[488px] sm:p-5">
            {/* Mock Phone Top Header */}
            <div
              className={`flex items-center justify-between rounded-2xl border px-3.5 py-2.5 ${
                lightStage
                  ? 'border-black/8 bg-white/90 text-[#161210]'
                  : 'border-white/10 bg-[#1B1716]/90 text-white'
              }`}
            >
              <div className="flex items-center gap-2.5">
                <div
                  className="flex size-9 items-center justify-center rounded-full text-xs font-extrabold text-white"
                  style={{
                    background: 'linear-gradient(135deg, #FF421C 0%, #B8240A 100%)',
                  }}
                >
                  {isAr ? 'يج' : 'YJ'}
                </div>
                <div>
                  <div className="text-sm font-bold leading-tight">
                    {isAr ? 'ياسر الجاسر' : 'Yasser Al-Jasser'}
                  </div>
                  <div className="flex items-center gap-1.5 text-[11px] opacity-75">
                    <span className="inline-block size-1.5 rounded-full bg-emerald-400" />
                    <span>{isAr ? 'متصل الآن · رسائل مباشرة' : 'Online · Direct Messages'}</span>
                  </div>
                </div>
              </div>

              <div className="flex items-center gap-2">
                <span
                  className={`rounded-full px-2.5 py-1 font-mono-code text-[11px] font-semibold ${
                    lightStage ? 'bg-black/6 text-[#161210]' : 'bg-white/10 text-white/90'
                  }`}
                >
                  9:41
                </span>
                <span className="rounded-full bg-[#FF421C] px-2.5 py-1 text-[11px] font-bold text-white">
                  {pillState === 'recording'
                    ? isAr
                      ? 'يستمع…'
                      : 'Listening'
                    : pillState === 'transcribing'
                      ? isAr
                        ? 'يحوّل…'
                        : 'Transcribing'
                      : pillState === 'undo'
                        ? isAr
                          ? 'تم الإدراج'
                          : 'Inserted'
                        : pillState === 'snoozed'
                          ? isAr
                            ? 'نائم'
                            : 'Snoozed'
                          : isAr
                            ? 'جاهز'
                            : 'Ready'}
                </span>
              </div>
            </div>

            {/* Mock Chat Bubbles right across the pill's travel path */}
            <div className="my-4 flex flex-1 flex-col justify-center gap-3">
              {/* Incoming message */}
              <div
                className={`max-w-[82%] self-start rounded-2xl border px-4 py-3 text-sm leading-relaxed ${
                  lightStage
                    ? 'border-black/8 bg-white/92 text-[#161210]'
                    : 'border-white/10 bg-[#211C1B]/92 text-white'
                }`}
              >
                <div className="mb-1 flex items-center gap-2 text-[11px] font-bold text-[#FF421C]">
                  <span>{isAr ? 'ياسر' : 'Yasser'}</span>
                  <span className="opacity-60">• 09:38</span>
                </div>
                <p>
                  {isAr
                    ? 'أبشر يا غالي، ارسل لي ملخص تحديث Sawt Flow بصوتك قبل نعتمد النسخة 👌'
                    : 'Hey! Send me the Sawt Flow update summary by voice before we ship 👌'}
                </p>
              </div>

              {/* Outgoing warm vermilion message (rich brand color refraction under the pill) */}
              <div
                className="max-w-[82%] self-end rounded-2xl px-4 py-3 text-sm leading-relaxed text-white"
                style={{
                  background: 'linear-gradient(135deg, #FF421C 0%, #D93010 58%, #9A1E08 100%)',
                }}
              >
                <p className="font-medium">
                  {isAr
                    ? 'تمام، الحين أتكلم بالعربي السعودي والإنجليزي وتنكتب مباشرة أوفلاين بدقة 10ms.'
                    : 'On it — dictating Saudi Arabic & English 100% offline with 10ms alignment.'}
                </p>
                <div className="mt-1.5 flex items-center justify-end gap-1.5 font-mono-code text-[10px] text-white/85">
                  <span>09:39</span>
                  <span>✓✓</span>
                </div>
              </div>

              {/* Third message showing live dictated output & revertible via in-place Undo */}
              <div
                className={`max-w-[86%] self-end rounded-2xl border px-4 py-3 text-sm leading-relaxed transition-colors ${
                  hasNewDictation
                    ? 'border-[#FF421C]/50 bg-[#FF421C]/18'
                    : lightStage
                      ? 'border-emerald-700/18 bg-emerald-500/14 text-[#161210]'
                      : 'border-emerald-400/22 bg-emerald-950/65 text-white'
                }`}
              >
                <div className="mb-1 flex items-center gap-1.5 text-[11px] font-bold">
                  <HugeiconsIcon icon={SparklesIcon} size={13} className="text-[#FF421C]" />
                  <span className={lightStage ? 'text-[#161210]' : 'text-emerald-300'}>
                    {hasNewDictation
                      ? isAr
                        ? 'تم الإدراج الآن عبر Sawt Flow · اضغط ↩ تراجع لإلغائه'
                        : 'Inserted via Sawt Flow · tap ↩ Undo to revert'
                      : isAr
                        ? 'معاينة الإدراج الفوري · أوفلاين'
                        : 'Instant offline dictation preview'}
                  </span>
                </div>
                <p className={lightStage ? 'text-[#161210]' : 'text-white/95'}>
                  {isAr ? activeDictation.ar : activeDictation.en}
                </p>
              </div>
            </div>

            {/* Bottom Mock Composer Bar */}
            <div
              className={`flex items-center justify-between gap-3 rounded-2xl border px-4 py-3 ${
                lightStage
                  ? 'border-black/10 bg-white/92 text-[#6E635E]'
                  : 'border-white/12 bg-[#1B1716]/92 text-white/65'
              }`}
            >
              <span className="truncate text-xs sm:text-sm">
                {pillState === 'recording'
                  ? isAr
                    ? 'جاري الاستماع لصوتك مباشرة…'
                    : 'Listening to your voice live…'
                  : pillState === 'transcribing'
                    ? isAr
                      ? 'جاري التحويل أوفلاين (Cohere 2.0)…'
                      : 'Transcribing offline (Cohere 2.0)…'
                    : pillState === 'undo'
                      ? isAr
                        ? 'تم الإدراج — كبسولة التراجع ظاهرة على الحافة'
                        : 'Inserted — in-place Undo pill active on edge'
                      : isAr
                        ? 'اكتب رسالة أو اضغط فقاعة Sawt Flow…'
                        : 'Type a message or tap the Sawt Flow bubble…'}
              </span>
              <span className="inline-flex size-8 shrink-0 items-center justify-center rounded-full bg-[#FF421C] text-white">
                <HugeiconsIcon icon={Mic01Icon} size={15} />
              </span>
            </div>
          </div>

          {/* Single Minimal Translucent Bottom-Center Drag-to-Snooze Target */}
          {showSnoozeTarget && (
            <div
              data-glass-skip=""
              data-testid="pill-snooze-dropzone"
              className={`pointer-events-none absolute bottom-4 left-1/2 z-15 flex -translate-x-1/2 items-center gap-2 rounded-full border px-4 py-2 text-xs font-bold transition-transform duration-150 ${
                overSnoozeTarget
                  ? 'scale-105 border-[#FF421C] bg-[#FF421C] text-white'
                  : 'border-white/25 bg-[#161210]/88 text-white'
              }`}
            >
              <HugeiconsIcon icon={Moon02Icon} size={15} />
              <span>{isAr ? 'إخفاء لمدة 15 دقيقة' : 'Sleep 15 min'}</span>
            </div>
          )}

          {/* Snoozed State Banner */}
          {pillState === 'snoozed' && (
            <div
              data-testid="pill-snooze-banner"
              className="absolute inset-x-4 bottom-[74px] z-20 mx-auto flex max-w-md flex-wrap items-center justify-between gap-3 rounded-2xl border border-white/18 bg-[#161210]/96 px-4 py-3 text-white shadow-[0_14px_34px_rgba(0,0,0,0.45)]"
            >
              <div className="flex items-center gap-3">
                <span className="inline-flex size-9 shrink-0 items-center justify-center rounded-xl bg-[#FF421C]/20 text-[#FF421C]">
                  <HugeiconsIcon icon={Moon02Icon} size={18} />
                </span>
                <div>
                  <div className="text-xs font-extrabold sm:text-sm">
                    {isAr ? 'Sawt Flow في وضع النوم' : 'Sawt Flow is sleeping'}
                  </div>
                  <div className="text-[11px] text-white/70">
                    {isAr
                      ? 'هز الجوال مرتين أو اضغط للاستيقاظ'
                      : 'Double-shake phone or tap to wake'}
                  </div>
                </div>
              </div>

              <div className="flex items-center gap-2.5">
                <span
                  dir="ltr"
                  data-testid="pill-snooze-countdown"
                  className="rounded-lg border border-[#FF421C]/35 bg-[#FF421C]/15 px-2.5 py-1 font-mono-code text-sm font-bold tabular-nums text-[#FF8A70]"
                >
                  {formatCountdown(snoozeSecondsLeft)}
                </span>
                <button
                  type="button"
                  onClick={wakeFromSnooze}
                  className="cursor-pointer rounded-full bg-[#FF421C] px-3 py-1.5 text-xs font-bold text-white transition-colors hover:bg-[#E63612]"
                >
                  {isAr ? 'استيقاظ' : 'Wake'}
                </button>
              </div>
            </div>
          )}

          {/* Draggable Floating Pill Handle — PLAIN non-glass container (ZERO glass-on-glass nesting!) */}
          {pillState !== 'snoozed' && (
            <div
              ref={handleRef}
              data-testid="floating-pill-handle"
              data-edge={dockEdge}
              data-state={pillState}
              onPointerDown={onHandlePointerDown}
              onPointerMove={onHandlePointerMove}
              onPointerUp={finishDrag}
              onPointerCancel={finishDrag}
              className={`absolute top-0 left-0 z-20 touch-none select-none ${
                isDragging ? 'cursor-grabbing' : 'cursor-grab'
              }`}
            >
              {/* STATE 1: IDLE — Compact Translucent Wispr-Style Resting Squircle */}
              {pillState === 'idle' && (
                <div
                  role="button"
                  tabIndex={0}
                  aria-label={
                    isAr
                      ? 'فقاعة Sawt Flow العائمة — اضغط للتسجيل أو اسحب للتحريك'
                      : 'Sawt Flow floating bubble — tap to record or drag to move'
                  }
                  onKeyDown={(e) => {
                    if (e.key === 'Enter' || e.key === ' ') {
                      e.preventDefault();
                      selectState('recording');
                    }
                  }}
                  data-glass-host=""
                  data-pill-piece=""
                  className={`relative flex items-center justify-center rounded-[14px] outline-none transition-[width,height,opacity] duration-200 focus-visible:ring-2 focus-visible:ring-[#FF421C] ${
                    isShrunkBubble ? 'size-8 opacity-80' : 'size-11 opacity-100'
                  }`}
                >
                  <GlassLayer
                    surface="liquid"
                    material="clear"
                    live
                    swell={true}
                    pull={false}
                    backdrop="[data-testid='floating-pill-stage']"
                    except="[data-pill-piece], [data-glass-skip]"
                    blur={blurPx}
                    tint={tintVal}
                    optics={pillOptics}
                  />
                  <SawtMascot
                    mood="idle"
                    drawVermilionBg={false}
                    size={isShrunkBubble ? 21 : 30}
                    rounded={10}
                  />
                </div>
              )}

              {/* STATE 2: RECORDING — Exact Wispr Flow Android Order: ( × )  [ · ı | ı | ı · ]  ( ✓ ) */}
              {pillState === 'recording' && (
                <div dir="ltr" className="flex items-center gap-1.5">
                  {/* Piece 1 (LEFT): Cancel × Frosted Glass Circle (40×40) */}
                  <button
                    type="button"
                    data-glass-host=""
                    data-pill-piece=""
                    data-pill-action="cancel"
                    aria-label={isAr ? 'إلغاء التسجيل' : 'Cancel recording'}
                    onClick={handleCancelRecording}
                    className={`relative inline-flex size-10 shrink-0 cursor-pointer items-center justify-center rounded-full outline-none focus-visible:ring-2 focus-visible:ring-[#FF421C] ${pieceToneClass}`}
                  >
                    <GlassLayer
                      surface="liquid"
                      material="clear"
                      live
                      swell={true}
                      pull={false}
                      backdrop="[data-testid='floating-pill-stage']"
                      except="[data-pill-piece], [data-glass-skip]"
                      blur={blurPx}
                      tint={tintVal}
                      optics={pillOptics}
                    />
                    <HugeiconsIcon icon={Cancel01Icon} size={16} strokeWidth={2.2} />
                  </button>

                  {/* Piece 2 (CENTER): Pure 9-Bar Monochrome Acoustic Waveform Capsule (82×40) */}
                  <div
                    data-glass-host=""
                    data-pill-piece=""
                    className={`relative inline-flex h-10 w-[82px] items-center justify-center rounded-full px-3 ${pieceToneClass}`}
                  >
                    <GlassLayer
                      surface="liquid"
                      material="clear"
                      live
                      swell={false}
                      pull={false}
                      backdrop="[data-testid='floating-pill-stage']"
                      except="[data-pill-piece], [data-glass-skip]"
                      blur={blurPx}
                      tint={tintVal}
                      optics={pillOptics}
                    />
                    <div
                      aria-hidden="true"
                      className="flex h-5 items-center gap-[3.5px]"
                    >
                      {EQ_DOT_HEIGHTS_PX.map((h, i) => (
                        <span
                          key={i}
                          className="sawt-eq-dot w-[2.8px] rounded-full bg-current"
                          style={{
                            height: `${h}px`,
                            animationDelay: `${EQ_DOT_DELAYS_MS[i]}ms`,
                          }}
                        />
                      ))}
                    </div>
                  </div>

                  {/* Piece 3 (RIGHT under thumb): Confirm ✓ Vermilion Glass Circle (40×40) */}
                  <button
                    type="button"
                    data-glass-host=""
                    data-pill-piece=""
                    data-pill-action="confirm"
                    aria-label={isAr ? 'تأكيد الإملاء' : 'Confirm dictation'}
                    onClick={handleConfirmRecording}
                    className="relative inline-flex size-10 shrink-0 cursor-pointer items-center justify-center rounded-full bg-[#FF421C] text-white outline-none focus-visible:ring-2 focus-visible:ring-white"
                  >
                    <GlassLayer surface="liquid" material="tinted" swell={true} pull={false} />
                    <HugeiconsIcon icon={Tick02Icon} size={18} strokeWidth={2.4} />
                  </button>
                </div>
              )}

              {/* STATE 3: TRANSCRIBING — Pure Monochrome Shimmer Capsule (82×40) */}
              {pillState === 'transcribing' && (
                <div
                  dir="ltr"
                  data-glass-host=""
                  data-pill-piece=""
                  className={`relative inline-flex h-10 w-[82px] items-center justify-center rounded-full px-3 ${pieceToneClass}`}
                >
                  <GlassLayer
                    surface="liquid"
                    material="clear"
                    live
                    swell={false}
                    pull={false}
                    backdrop="[data-testid='floating-pill-stage']"
                    except="[data-pill-piece], [data-glass-skip]"
                    blur={blurPx}
                    tint={tintVal}
                    optics={pillOptics}
                  />
                  <div aria-hidden="true" className="flex items-center gap-1.5">
                    {SHIMMER_DELAYS_MS.map((delay, i) => (
                      <span
                        key={i}
                        className="sawt-shimmer-dot size-1.5 rounded-full bg-current"
                        style={{ animationDelay: `${delay}ms` }}
                      />
                    ))}
                  </div>
                </div>
              )}

              {/* STATE 4: IN-PLACE UNDO — Minimal Frosted Glass Capsule (106×38, zero red bar!) */}
              {pillState === 'undo' && (
                <button
                  type="button"
                  data-glass-host=""
                  data-pill-piece=""
                  data-pill-action="undo"
                  data-testid="pill-undo-btn"
                  onClick={handleUndoInsertion}
                  className={`relative inline-flex h-[38px] min-w-[106px] cursor-pointer items-center justify-center gap-1.5 rounded-full px-3.5 text-[13px] font-bold outline-none focus-visible:ring-2 focus-visible:ring-[#FF421C] ${pieceToneClass}`}
                >
                  <GlassLayer
                    surface="liquid"
                    material="clear"
                    live
                    swell={true}
                    pull={false}
                    backdrop="[data-testid='floating-pill-stage']"
                    except="[data-pill-piece], [data-glass-skip]"
                    blur={blurPx}
                    tint={tintVal}
                    optics={pillOptics}
                  />
                  <span>{isAr ? '↩ تراجع' : '↩ Undo'}</span>
                </button>
              )}
            </div>
          )}
        </div>

        {/* Right: Plain Matte Optics Inspector Panel */}
        <aside className="flex flex-col justify-between gap-5 rounded-[28px] border border-[var(--sawt-border)] bg-[var(--sawt-surface)] p-5 sm:p-6">
          <div className="space-y-5">
            {/* Inspector Header + Reset Defaults */}
            <div className="flex items-center justify-between gap-3">
              <div>
                <h3 className="text-base font-extrabold text-[var(--sawt-text)]">
                  {isAr ? 'تخصيص الزجاج والفقاعة' : 'Optics & Pill Controls'}
                </h3>
                <p className="text-xs text-[var(--sawt-muted)]">
                  {isAr
                    ? 'التعديل ينعكس مباشرة على شادر WebGL2'
                    : 'Live uniforms applied directly to WebGL2'}
                </p>
              </div>
              <GlassButton
                size="md"
                material="tinted"
                pull={false}
                tempo="quick"
                className="w-10 !px-0 bg-[#EAE4E1] text-[#161210] dark:bg-[#27201E] dark:text-white"
                aria-label={isAr ? 'استعادة الافتراضي' : 'Reset defaults'}
                onClick={resetDefaults}
                icon={<HugeiconsIcon icon={RotateLeft01Icon} />}
              />
            </div>

            {/* 5-State Switcher including In-Place Undo */}
            <div className="space-y-2">
              <div className="flex items-center justify-between text-xs font-semibold text-[var(--sawt-muted)]">
                <span>{isAr ? 'حالة الفقاعة' : 'Pill State'}</span>
                <span className="font-mono-code text-[11px] uppercase text-[#FF421C]">
                  {pillState}
                </span>
              </div>
              <GlassButtonGroup
                aria-label={isAr ? 'حالات الفقاعة' : 'Pill States'}
                size="md"
                material="tinted"
                className="w-full bg-[#EFEAE7] text-[#161210] dark:bg-[#231D1B] dark:text-white"
              >
                {(
                  [
                    {
                      id: 'idle' as const,
                      testId: 'pill-state-idle',
                      ar: 'هادئ',
                      en: 'Idle',
                    },
                    {
                      id: 'recording' as const,
                      testId: 'pill-state-recording',
                      ar: 'تسجيل',
                      en: 'Record',
                    },
                    {
                      id: 'transcribing' as const,
                      testId: 'pill-state-transcribing',
                      ar: 'تحويل',
                      en: 'Think',
                    },
                    {
                      id: 'undo' as const,
                      testId: 'pill-state-undo',
                      ar: 'تراجع',
                      en: 'Undo',
                    },
                    {
                      id: 'snoozed' as const,
                      testId: 'pill-state-snoozed',
                      ar: 'نوم',
                      en: 'Snooze',
                    },
                  ] as const
                ).map((item) => {
                  const active = pillState === item.id;
                  return (
                    <GlassButtonGroupItem
                      key={item.id}
                      data-testid={item.testId}
                      data-active={active ? 'true' : 'false'}
                      aria-pressed={active}
                      onClick={() => selectState(item.id)}
                      className={`flex-1 px-2 text-xs sm:text-[13px] ${
                        active
                          ? 'font-extrabold text-[#FF421C]'
                          : 'text-[#5C534E] dark:text-white/75'
                      }`}
                    >
                      {isAr ? item.ar : item.en}
                    </GlassButtonGroupItem>
                  );
                })}
              </GlassButtonGroup>
            </div>

            {/* 3 Real WebGL2 RangeSliders (wrapped in dir="ltr" to prevent RTL GlassCounter digit reversal!) */}
            <div className="space-y-4 rounded-2xl border border-[var(--sawt-border)] bg-[var(--sawt-bg)] p-4">
              <div data-testid="slider-blur" data-value={blurPct} dir="ltr" className="w-full">
                <RangeSlider
                  value={blurPct}
                  onChange={setBlurPct}
                  min={0}
                  max={100}
                  step={1}
                  label={isAr ? 'الضبابية · Blur %' : 'Glass Blur %'}
                  name="pill-blur"
                  theme={pageTheme}
                  color="#FF421C"
                  size="md"
                />
              </div>

              <div data-testid="slider-opacity" data-value={opacityPct} dir="ltr" className="w-full">
                <RangeSlider
                  value={opacityPct}
                  onChange={setOpacityPct}
                  min={15}
                  max={95}
                  step={1}
                  label={isAr ? 'الشفافية · Opacity %' : 'Glass Opacity %'}
                  name="pill-opacity"
                  theme={pageTheme}
                  color="#FF421C"
                  size="md"
                />
              </div>

              <div
                data-testid="slider-refraction"
                data-value={refractionPct}
                dir="ltr"
                className="w-full"
              >
                <RangeSlider
                  value={refractionPct}
                  onChange={setRefractionPct}
                  min={0}
                  max={100}
                  step={1}
                  label={isAr ? 'قوة الانكسار · Refraction %' : 'Refraction %'}
                  name="pill-refraction"
                  theme={pageTheme}
                  color="#FF421C"
                  size="md"
                />
              </div>
            </div>

            {/* Glass Surface Preset (40px GlassTabs with travelling refractive lens) */}
            <div className="space-y-2">
              <div className="text-xs font-semibold text-[var(--sawt-muted)]">
                {isAr ? 'نمط الزجاج' : 'Glass Style'}
              </div>
              <GlassTabs
                key={isAr ? 'ar' : 'en'}
                aria-label={isAr ? 'نمط الزجاج' : 'Glass Style'}
                size="md"
                value={glassPreset}
                onValueChange={(v) => setGlassPreset(v as GlassPreset)}
                className="w-full [&>button]:flex-1"
                options={[
                  { value: 'auto', label: isAr ? 'تلقائي' : 'Auto' },
                  { value: 'clear', label: isAr ? 'فاتح' : 'Clear' },
                  { value: 'obsidian', label: isAr ? 'داكن' : 'Obsidian' },
                  { value: 'vermilion', label: isAr ? 'قرمزي' : 'Vermilion' },
                ]}
              />
            </div>

            {/* 2 Real WebGL2 Switches */}
            <div className="space-y-3 rounded-2xl border border-[var(--sawt-border)] bg-[var(--sawt-bg)] px-4 py-3.5">
              <Switch
                checked={lightStage}
                onChange={setLightStage}
                label={isAr ? 'خلفية تطبيق فاتحة' : 'Light App Backdrop'}
                theme={pageTheme}
                color="#FF421C"
                size="md"
                name="light-stage"
              />
              <Switch
                checked={autoShrink}
                onChange={setAutoShrink}
                label={
                  isAr
                    ? 'تصغير وتعتيم تلقائي عند الخمول'
                    : 'Auto-Shrink & Dim When Idle'
                }
                theme={pageTheme}
                color="#FF421C"
                size="md"
                name="auto-shrink"
              />
            </div>
          </div>

          {/* 15-Minute Snooze / Wake Quick Actions */}
          <div className="flex items-center gap-2 pt-1">
            <GlassButton
              data-testid="pill-snooze-trigger"
              size="md"
              material="tinted"
              pull={false}
              tempo="quick"
              className="flex-1 bg-[#EAE4E1] text-[#161210] dark:bg-[#27201E] dark:text-white"
              icon={<HugeiconsIcon icon={Moon02Icon} />}
              onClick={() => enterSnooze(15)}
            >
              {isAr ? 'نوم 15 دقيقة' : 'Sleep 15 min'}
            </GlassButton>

            <GlassButton
              data-testid="pill-wake-trigger"
              size="md"
              material="tinted"
              pull={false}
              tempo="quick"
              className={
                pillState === 'snoozed'
                  ? 'flex-1 bg-[#FF421C] text-white'
                  : 'flex-1 bg-[#EAE4E1] text-[#161210] dark:bg-[#27201E] dark:text-white'
              }
              disabled={pillState !== 'snoozed'}
              icon={<HugeiconsIcon icon={Sun02Icon} />}
              onClick={wakeFromSnooze}
            >
              {isAr ? 'استيقاظ الآن' : 'Wake Now'}
            </GlassButton>
          </div>
        </aside>
      </div>
    </section>
  );
};

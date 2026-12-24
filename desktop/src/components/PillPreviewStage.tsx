import { useCallback, useEffect, useMemo, useRef, useState } from 'react'
import type { PointerEvent as ReactPointerEvent } from 'react'
import { HugeiconsIcon } from '@hugeicons/react'
import {
  Cancel01Icon,
  Copy01Icon,
  Moon02Icon,
  Tick01Icon,
  Undo02Icon,
} from '@hugeicons/core-free-icons'
import { GlassLayer } from '@/components/liquid-glass'
import { computePillGlass, getPillScaleMetrics } from '@/pillOptics'
import { SawtMascot } from '@/SawtMascot'
import type { AppConfig, PillStatus } from '@/types'

interface PillPreviewStageProps {
  cfg: AppConfig
  resolvedDark: boolean
  previewState: PillStatus
  isAr: boolean
  onPreviewStateChange: (next: PillStatus) => void
}

const PREVIEW_BARS = [0.28, 0.54, 0.82, 0.44, 0.92, 0.68, 0.36, 0.78, 0.52, 0.34, 0.62]

/**
 * Interactive Liquid Glass Flow Bar preview stage inside Appearance & Settings.
 * Uses the exact same `computePillGlass` optics and `<GlassLayer surface="liquid">` as OverlayPill.tsx
 * over a rich colorful mock desktop/chat scene, with borderless drag (zero blue guides!) and zero glass nesting.
 */
export function PillPreviewStage({
  cfg,
  resolvedDark,
  previewState,
  isAr,
  onPreviewStateChange,
}: PillPreviewStageProps) {
  const [hoverIdle, setHoverIdle] = useState(false)
  const [offset, setOffset] = useState({ x: 0, y: 0 })
  const [waveTick, setWaveTick] = useState(0)
  const hostRef = useRef<HTMLDivElement | null>(null)
  const dragRef = useRef({ active: false, moved: false, sx: 0, sy: 0, ox: 0, oy: 0 })

  const metrics = getPillScaleMetrics(cfg.pillScale)
  const glass = useMemo(
    () =>
      computePillGlass(
        {
          pillBlur: cfg.pillBlur,
          pillOpacity: cfg.pillOpacity,
          pillRefraction: cfg.pillRefraction,
          pillStyle: cfg.pillStyle,
        },
        resolvedDark,
        false,
      ),
    [cfg.pillBlur, cfg.pillOpacity, cfg.pillRefraction, cfg.pillStyle, resolvedDark],
  )

  useEffect(() => {
    if (previewState !== 'recording') return
    const id = window.setInterval(() => setWaveTick((t) => (t + 1) % 60), 120)
    return () => window.clearInterval(id)
  }, [previewState])

  const measureGlass = useCallback(() => {
    const el = hostRef.current
    if (!el) return
    el.dispatchEvent(new Event('glass-measure'))
    window.setTimeout(() => {
      hostRef.current?.dispatchEvent(new Event('glass-measure'))
    }, 180)
  }, [])

  useEffect(() => {
    measureGlass()
  }, [previewState, hoverIdle, cfg.pillScale, measureGlass])

  const onPointerDown = (e: ReactPointerEvent<HTMLDivElement>) => {
    if (e.button !== 0) return
    if ((e.target as HTMLElement | null)?.closest('button')) return
    dragRef.current = {
      active: true,
      moved: false,
      sx: e.clientX,
      sy: e.clientY,
      ox: offset.x,
      oy: offset.y,
    }
    e.currentTarget.setPointerCapture(e.pointerId)
  }

  const onPointerMove = (e: ReactPointerEvent<HTMLDivElement>) => {
    const d = dragRef.current
    if (!d.active) return
    const dx = e.clientX - d.sx
    const dy = e.clientY - d.sy
    if (!d.moved && Math.hypot(dx, dy) < 4) return
    d.moved = true
    setOffset({
      x: Math.max(-150, Math.min(150, d.ox + dx)),
      y: Math.max(-52, Math.min(52, d.oy + dy)),
    })
  }

  const onPointerUp = (e: ReactPointerEvent<HTMLDivElement>) => {
    const d = dragRef.current
    if (!d.active) return
    d.active = false
    if (e.currentTarget.hasPointerCapture(e.pointerId)) {
      e.currentTarget.releasePointerCapture(e.pointerId)
    }
    if (!d.moved && previewState === 'idle') {
      onPreviewStateChange('recording')
    }
  }

  const expandedIdle = previewState === 'idle' && hoverIdle
  const pillW =
    previewState === 'idle'
      ? expandedIdle
        ? metrics.hoverW
        : metrics.restW
      : previewState === 'recording'
        ? metrics.recW
        : previewState === 'transcribing'
          ? metrics.transW
          : previewState === 'done'
            ? metrics.doneW
            : 192

  const pillH =
    previewState === 'idle'
      ? expandedIdle
        ? metrics.hoverH
        : metrics.restH
      : previewState === 'recording'
        ? metrics.recH
        : previewState === 'transcribing'
          ? metrics.transH
          : previewState === 'done'
            ? metrics.doneH
            : 40

  return (
    <div
      data-testid="desktop-pill-preview"
      className="relative flex h-[228px] w-full flex-col items-center justify-center overflow-hidden rounded-2xl border border-black/10 dark:border-white/12"
      style={{
        background: resolvedDark
          ? 'radial-gradient(54% 72% at 18% 18%, rgba(255,66,28,0.52) 0%, rgba(14,11,10,0) 68%), radial-gradient(48% 68% at 84% 82%, rgba(255,140,86,0.34) 0%, rgba(14,11,10,0) 68%), linear-gradient(135deg, #171110 0%, #241815 48%, #100D0C 100%)'
          : 'radial-gradient(54% 72% at 18% 18%, rgba(255,66,28,0.34) 0%, rgba(250,248,247,0) 68%), radial-gradient(48% 68% at 84% 82%, rgba(255,152,102,0.34) 0%, rgba(250,248,247,0) 68%), linear-gradient(135deg, #FBF7F5 0%, #F2E7E3 50%, #F9F4F2 100%)',
      }}
    >
      {/* Mock Desktop Chat / Document Scene underneath so WebGL2 refracts authentic colour, text & edges */}
      <div aria-hidden="true" className="pointer-events-none absolute inset-0 p-5 select-none">
        <div className="mx-auto flex max-w-lg flex-col gap-2.5">
          <div className="flex items-center justify-between">
            <div className="flex items-center gap-1.5">
              <span className="h-2.5 w-2.5 rounded-full bg-[#FF421C]" />
              <span className="h-2.5 w-2.5 rounded-full bg-amber-400/90" />
              <span className="h-2.5 w-2.5 rounded-full bg-emerald-400/80" />
            </div>
            <span
              dir="ltr"
              className="sawt-mono text-[10px] font-medium opacity-55"
              style={{ color: resolvedDark ? '#FFFFFF' : '#14100E' }}
            >
              Notes · Slack · Cursor
            </span>
          </div>

          <div
            className="w-[74%] rounded-2xl px-3.5 py-2.5 text-xs font-medium leading-relaxed"
            style={{
              backgroundColor: resolvedDark ? 'rgba(255,255,255,0.09)' : 'rgba(255,255,255,0.85)',
              color: resolvedDark ? 'rgba(255,255,255,0.86)' : 'rgba(20,16,14,0.82)',
            }}
          >
            {isAr
              ? 'جهّزنا عرض صَوت فلو الجديد مع دعم اللهجة السعودية والإنجليزية بدون إنترنت.'
              : 'Ready to ship the new Sawt Flow update with local Saudi Arabic & English dictation.'}
          </div>

          <div
            className="ms-auto w-[68%] rounded-2xl px-3.5 py-2.5 text-xs font-semibold text-white"
            style={{
              background: 'linear-gradient(135deg, #FF421C 0%, #E03512 100%)',
            }}
          >
            {isAr
              ? 'ممتاز! اسحب الشريط الزجاجي وجرّب الضبابية والانكسار مباشرة.'
              : 'Drag the Liquid Glass Flow Bar freely & tune blur, opacity, and refraction live.'}
          </div>
        </div>
      </div>

      {/* Live Interactive Liquid Glass Flow Bar (ZERO nested [data-glass-host]!) */}
      <div
        className="relative z-10 flex items-center justify-center"
        style={{ transform: `translate3d(${offset.x}px, ${offset.y}px, 0)` }}
      >
        <div
          ref={hostRef}
          data-glass-host=""
          onPointerEnter={() => setHoverIdle(true)}
          onPointerLeave={() => setHoverIdle(false)}
          onMouseEnter={() => setHoverIdle(true)}
          onMouseLeave={() => setHoverIdle(false)}
          onPointerDown={onPointerDown}
          onPointerMove={onPointerMove}
          onPointerUp={onPointerUp}
          style={{
            width: `${pillW}px`,
            height: `${pillH}px`,
            color: glass.textColor,
          }}
          className="relative flex cursor-grab items-center justify-center overflow-visible rounded-full transition-[width,height] duration-200 ease-out active:cursor-grabbing"
        >
          <GlassLayer
            surface={glass.surface}
            material="clear"
            live
            swell={false}
            pull={false}
            blur={glass.blur}
            tint={glass.tint}
            optics={glass.optics}
          />

          {previewState === 'idle' && (
            <div className="relative z-10 flex h-full w-full items-center justify-center gap-1.5 px-2">
              {expandedIdle ? (
                <>
                  <SawtMascot
                    mood="idle"
                    size={metrics.mascotHover}
                    rounded={5}
                    drawVermilionBg={glass.mascotDrawBg}
                    waveColor={glass.mascotWaveColor}
                    eyeColor={glass.mascotEyeColor}
                  />
                  <span dir="ltr" className="sawt-mono truncate text-[10px] font-semibold">
                    {cfg.hotkey}
                  </span>
                </>
              ) : (
                <span className="sawt-dot-pulse inline-block h-[5px] w-[5px] rounded-full bg-[#FF421C]" />
              )}
            </div>
          )}

          {previewState === 'recording' && (
            <div
              dir="ltr"
              className="relative z-10 flex h-full w-full items-center justify-between gap-2 px-2"
            >
              <button
                type="button"
                aria-label={isAr ? 'إلغاء المعاينة' : 'Cancel preview'}
                onPointerDown={(e) => e.stopPropagation()}
                onClick={() => onPreviewStateChange('idle')}
                style={{ width: `${metrics.btnSize}px`, height: `${metrics.btnSize}px` }}
                className="flex shrink-0 cursor-pointer items-center justify-center rounded-full bg-current/12 transition-colors hover:bg-current/22"
              >
                <HugeiconsIcon icon={Cancel01Icon} size={13} />
              </button>

              <div className="flex min-w-0 flex-1 items-center justify-center gap-2">
                <SawtMascot
                  mood="listening"
                  audioLevel={0.68}
                  size={metrics.mascotRec}
                  rounded={7}
                  drawVermilionBg={glass.mascotDrawBg}
                  waveColor={glass.mascotWaveColor}
                  eyeColor={glass.mascotEyeColor}
                  className="shrink-0"
                />
                <div className="flex h-6 items-center gap-[3px]" aria-hidden="true">
                  {PREVIEW_BARS.map((base, idx) => {
                    const modulated = Math.max(
                      0.18,
                      Math.min(1, base + Math.sin((waveTick + idx * 2) * 0.6) * 0.22),
                    )
                    return (
                      <span
                        key={idx}
                        className="w-[2.5px] rounded-full transition-[height] duration-100"
                        style={{
                          height: `${Math.round(4 + modulated * 16)}px`,
                          backgroundColor: modulated > 0.58 ? '#FF421C' : glass.dotBaseColor,
                        }}
                      />
                    )
                  })}
                </div>
              </div>

              <button
                type="button"
                aria-label={isAr ? 'إنهاء المعاينة' : 'Confirm preview'}
                onPointerDown={(e) => e.stopPropagation()}
                onClick={() => onPreviewStateChange('done')}
                style={{ width: `${metrics.btnSize}px`, height: `${metrics.btnSize}px` }}
                className="flex shrink-0 cursor-pointer items-center justify-center rounded-full bg-[#FF421C] text-white shadow-sm hover:brightness-110"
              >
                <HugeiconsIcon icon={Tick01Icon} size={14} />
              </button>
            </div>
          )}

          {previewState === 'transcribing' && (
            <div dir="ltr" className="relative z-10 flex h-full w-full items-center justify-center gap-2.5 px-3">
              <SawtMascot
                mood="thinking"
                size={metrics.mascotRec}
                rounded={7}
                drawVermilionBg={glass.mascotDrawBg}
                waveColor={glass.mascotWaveColor}
                eyeColor={glass.mascotEyeColor}
                className="shrink-0"
              />
              <div className="flex items-center gap-1">
                {[0, 1, 2, 3, 4].map((idx) => (
                  <span
                    key={idx}
                    className="sawt-dot-shimmer h-[5px] w-[5px] rounded-full"
                    style={{
                      backgroundColor: idx % 2 === 0 ? '#FF421C' : glass.dotBaseColor,
                      animationDelay: `${idx * 120}ms`,
                    }}
                  />
                ))}
              </div>
            </div>
          )}

          {previewState === 'done' && (
            <div className="relative z-10 flex h-full w-full items-center justify-between gap-2 px-2.5">
              <div className="flex min-w-0 items-center gap-2">
                <SawtMascot
                  mood="happy"
                  size={Math.max(20, metrics.mascotRec - 2)}
                  rounded={7}
                  drawVermilionBg={glass.mascotDrawBg}
                  waveColor={glass.mascotWaveColor}
                  eyeColor={glass.mascotEyeColor}
                  className="shrink-0"
                />
                <span className="truncate text-[11px] font-bold">
                  {isAr ? 'تم الإدراج' : 'Inserted'}
                </span>
              </div>
              <div className="flex shrink-0 items-center gap-1">
                <button
                  type="button"
                  aria-label={isAr ? 'تراجع' : 'Undo'}
                  onPointerDown={(e) => e.stopPropagation()}
                  onClick={() => onPreviewStateChange('idle')}
                  className="flex h-6 w-6 cursor-pointer items-center justify-center rounded-full bg-current/10 hover:bg-current/20"
                >
                  <HugeiconsIcon icon={Undo02Icon} size={12} />
                </button>
                <button
                  type="button"
                  aria-label={isAr ? 'نسخ' : 'Copy'}
                  onPointerDown={(e) => e.stopPropagation()}
                  onClick={() => onPreviewStateChange('idle')}
                  className="flex h-6 w-6 cursor-pointer items-center justify-center rounded-full bg-current/10 hover:bg-current/20"
                >
                  <HugeiconsIcon icon={Copy01Icon} size={12} />
                </button>
              </div>
            </div>
          )}

          {previewState === 'snoozed' && (
            <div className="relative z-10 flex h-full w-full items-center justify-between gap-2 px-3">
              <div className="flex items-center gap-1.5">
                <HugeiconsIcon icon={Moon02Icon} size={14} className="shrink-0 text-[#FF421C]" />
                <span dir="ltr" className="sawt-mono text-[11px] font-semibold">
                  {String(cfg.snoozeDurationMin || 15).padStart(2, '0')}:00
                </span>
              </div>
              <button
                type="button"
                onPointerDown={(e) => e.stopPropagation()}
                onClick={() => onPreviewStateChange('idle')}
                className="cursor-pointer rounded-full bg-[#FF421C] px-2.5 py-1 text-[10px] font-bold text-white hover:brightness-110"
              >
                {isAr ? 'استيقاظ' : 'Wake'}
              </button>
            </div>
          )}
        </div>
      </div>

      {/* Subtle Bottom Drag Hint (zero boxy blue guides!) */}
      <div className="pointer-events-none absolute inset-x-0 bottom-2.5 flex justify-center">
        <span
          className="rounded-full px-2.5 py-0.5 text-[10px] font-medium"
          style={{
            backgroundColor: resolvedDark ? 'rgba(14,11,10,0.55)' : 'rgba(255,255,255,0.72)',
            color: resolvedDark ? 'rgba(255,255,255,0.75)' : 'rgba(20,16,14,0.68)',
          }}
        >
          {isAr
            ? 'اسحب الشريط بحرية · مرّر على الشريط المصغّر للتوسيع'
            : 'Drag freely anywhere · Hover micro-bar to expand'}
        </span>
      </div>
    </div>
  )
}

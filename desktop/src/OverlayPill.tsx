import { useCallback, useEffect, useMemo, useRef, useState } from 'react'
import type { CSSProperties, MouseEvent as ReactMouseEvent, PointerEvent as ReactPointerEvent } from 'react'
import { getCurrentWindow } from '@tauri-apps/api/window'
import { HugeiconsIcon } from '@hugeicons/react'
import {
  Cancel01Icon,
  Copy01Icon,
  Home01Icon,
  Moon02Icon,
  RotateClockwiseIcon,
  Settings01Icon,
  Tick01Icon,
  Timer01Icon,
  Undo02Icon,
} from '@hugeicons/core-free-icons'
import {
  GlassCard,
  GlassLayer,
  GlassStyles,
  GlassSurfaceProvider,
} from '@/components/liquid-glass'
import { computePillGlass, getPillScaleMetrics, resolveIsDark } from '@/pillOptics'
import { SawtMascot } from '@/SawtMascot'
import { playChime } from '@/soundChimes'
import { DEFAULT_CONFIG, desktopApi, isTauriEnv, pillFromConfig } from '@/tauriBridge'
import type { PillPayload, PillStatus, ThemeMode } from '@/types'

const DOT_COUNT = 11

function parseQueryOverrides(): {
  state?: PillStatus
  lang?: 'ar' | 'en'
  theme?: ThemeMode
} {
  if (typeof window === 'undefined' || isTauriEnv()) return {}
  const params = new URLSearchParams(window.location.search)
  const rawState = params.get('state')
  const rawLang = params.get('lang')
  const rawTheme = params.get('theme')
  const validStates: PillStatus[] = ['idle', 'recording', 'transcribing', 'done', 'error', 'snoozed']
  return {
    state: rawState && validStates.includes(rawState as PillStatus) ? (rawState as PillStatus) : undefined,
    lang: rawLang === 'ar' || rawLang === 'en' ? rawLang : undefined,
    theme: rawTheme === 'dark' || rawTheme === 'light' || rawTheme === 'system' ? rawTheme : undefined,
  }
}

function formatCountdown(untilMs: number, nowMs: number): string {
  const remSec = Math.max(0, Math.ceil((untilMs - nowMs) / 1000))
  const m = Math.floor(remSec / 60)
  const s = remSec % 60
  return `${String(m).padStart(2, '0')}:${String(s).padStart(2, '0')}`
}

export default function OverlayPill() {
  const inTauri = isTauriEnv()
  const queryOverrides = useMemo(() => parseQueryOverrides(), [])

  const [pill, setPill] = useState<PillPayload>(() => {
    const base = pillFromConfig(DEFAULT_CONFIG, queryOverrides.state ?? 'idle', {
      level: queryOverrides.state === 'recording' ? 0.62 : 0,
      elapsedSec: queryOverrides.state === 'recording' ? 3.4 : queryOverrides.state === 'transcribing' ? 4.2 : 1.17,
      text:
        queryOverrides.state === 'done'
          ? 'كان في الصالات اللي موجودة وجايبين معاهم أعتقد United States Sports Academy'
          : '',
      snoozeUntilMs:
        queryOverrides.state === 'snoozed' ? Date.now() + 15 * 60_000 : 0,
    })
    if (queryOverrides.lang) base.uiLang = queryOverrides.lang
    if (queryOverrides.theme) base.theme = queryOverrides.theme
    return base
  })

  const [bars, setBars] = useState<number[]>(() =>
    Array.from({ length: DOT_COUNT }, (_, i) => 0.28 + Math.sin(i * 0.72) * 0.24),
  )
  const [hovering, setHovering] = useState(false)
  const [menuOpen, setMenuOpen] = useState(false)
  const [nowMs, setNowMs] = useState(() => Date.now())
  const [browserOffset, setBrowserOffset] = useState({ x: 0, y: 0 })

  const pillHostRef = useRef<HTMLDivElement | null>(null)
  const hideTimerRef = useRef<number>(0)
  const prevStatusRef = useRef<PillStatus>(pill.status)
  const dragStateRef = useRef<{
    active: boolean
    moved: boolean
    startX: number
    startY: number
    originX: number
    originY: number
  }>({ active: false, moved: false, startX: 0, startY: 0, originX: 0, originY: 0 })

  const [resolvedDark, setResolvedDark] = useState<boolean>(() => resolveIsDark(pill.theme))

  // Synchronize Tailwind v4 dark class, data-theme, colorScheme, dir & lang across all 3 glass engines
  useEffect(() => {
    document.body.classList.add('overlay-body')
    document.documentElement.lang = pill.uiLang
    document.documentElement.dir = pill.uiLang === 'ar' ? 'rtl' : 'ltr'
  }, [pill.uiLang])

  useEffect(() => {
    const mq = window.matchMedia('(prefers-color-scheme: dark)')
    const apply = () => {
      const dark = pill.theme === 'dark' || (pill.theme === 'system' && mq.matches)
      setResolvedDark(dark)
      const root = document.documentElement
      root.classList.toggle('dark', dark)
      root.dataset.theme = dark ? 'dark' : 'light'
      root.style.colorScheme = dark ? 'dark' : 'light'
    }
    apply()
    if (pill.theme !== 'system') return
    mq.addEventListener('change', apply)
    return () => mq.removeEventListener('change', apply)
  }, [pill.theme])

  // Load initial config snapshot and subscribe to live sawt://pill & sawt://state events
  useEffect(() => {
    let active = true
    void desktopApi.getState().then((snap) => {
      if (!active) return
      setPill((prev) => {
        const snoozed = snap.config.snoozeUntilMs > Date.now()
        const initialStatus: PillStatus = queryOverrides.state
          ? prev.status
          : snoozed
            ? 'snoozed'
            : snap.isRecording
              ? 'recording'
              : snap.isTranscribing
                ? 'transcribing'
                : prev.status
        return pillFromConfig(snap.config, initialStatus, {
          level: prev.level,
          elapsedSec: prev.elapsedSec,
          text: prev.text || snap.history[0]?.text || '',
          error: prev.error,
          entryId: prev.entryId,
          uiLang: queryOverrides.lang ?? snap.config.uiLang,
          theme: queryOverrides.theme ?? snap.config.theme,
          snoozeUntilMs:
            queryOverrides.state === 'snoozed' && snap.config.snoozeUntilMs <= Date.now()
              ? prev.snoozeUntilMs
              : snap.config.snoozeUntilMs,
        })
      })
    })

    let unPill: (() => void) | undefined
    let unState: (() => void) | undefined

    void desktopApi.onPill((next) => {
      setPill((prev) => ({
        ...next,
        uiLang: queryOverrides.lang ?? next.uiLang,
        theme: queryOverrides.theme ?? next.theme,
        text: next.text || (next.status === 'done' ? prev.text : ''),
      }))
      if (next.status === 'recording') {
        setBars((prev) => {
          const shifted = prev.slice(1)
          const shaped = Math.min(1, Math.max(0.16, next.level * (0.72 + Math.random() * 0.48)))
          return [...shifted, shaped]
        })
      }
      if (next.status === 'snoozed') {
        setMenuOpen(false)
      }
    }).then((fn) => {
      unPill = fn
    })

    void desktopApi.onState((snap) => {
      setPill((prev) => ({
        ...prev,
        uiLang: queryOverrides.lang ?? snap.config.uiLang,
        theme: queryOverrides.theme ?? snap.config.theme,
        hotkey: snap.config.hotkey,
        pillBlur: snap.config.pillBlur,
        pillOpacity: snap.config.pillOpacity,
        pillRefraction: snap.config.pillRefraction,
        pillScale: snap.config.pillScale,
        pillStyle: snap.config.pillStyle,
        soundEnabled: snap.config.soundEnabled,
        showFlowBarAlways: snap.config.showFlowBarAlways,
        snoozeUntilMs: snap.config.snoozeUntilMs,
      }))
    }).then((fn) => {
      unState = fn
    })

    return () => {
      active = false
      unPill?.()
      unState?.()
    }
  }, [queryOverrides])

  // Subtle Web Audio chimes on status transitions (recording start / done insert)
  useEffect(() => {
    const prev = prevStatusRef.current
    if (prev !== pill.status) {
      if (pill.status === 'recording') {
        playChime('start', pill.soundEnabled)
      } else if (pill.status === 'done' && prev === 'transcribing') {
        playChime('confirm', pill.soundEnabled)
      } else if (pill.status === 'snoozed') {
        playChime('snooze', pill.soundEnabled)
      } else if (prev === 'snoozed' && pill.status === 'idle') {
        playChime('wake', pill.soundEnabled)
      }
      prevStatusRef.current = pill.status
    }
  }, [pill.status, pill.soundEnabled])

  // Smooth simulated wave animation when ?state=recording is opened in standalone preview
  useEffect(() => {
    if (inTauri || pill.status !== 'recording') return
    const id = window.setInterval(() => {
      const t = performance.now() / 1000
      setBars((prev) => {
        const shifted = prev.slice(1)
        const nextVal = Math.max(
          0.18,
          Math.min(0.95, 0.48 + Math.sin(t * 7.8) * 0.25 + Math.cos(t * 13.3) * 0.16),
        )
        return [...shifted, nextVal]
      })
    }, 110)
    return () => window.clearInterval(id)
  }, [inTauri, pill.status])

  // Countdown tick while snoozed in standalone preview
  useEffect(() => {
    if (pill.status !== 'snoozed') return
    const id = window.setInterval(() => setNowMs(Date.now()), 1000)
    return () => window.clearInterval(id)
  }, [pill.status])

  // Auto-return from done / error chip back to compact resting micro-bar (hover pauses timer)
  useEffect(() => {
    window.clearTimeout(hideTimerRef.current)
    if (
      (pill.status === 'done' || pill.status === 'error') &&
      !hovering &&
      !menuOpen &&
      !queryOverrides.state
    ) {
      hideTimerRef.current = window.setTimeout(() => {
        void desktopApi.hideOverlay()
      }, 3800)
    }
    return () => window.clearTimeout(hideTimerRef.current)
  }, [pill.status, pill.text, hovering, menuOpen, queryOverrides.state])

  // Close context menu on Escape or outside click
  useEffect(() => {
    if (!menuOpen) return
    const onKey = (e: KeyboardEvent) => {
      if (e.key === 'Escape') {
        setMenuOpen(false)
        if (inTauri) {
          void desktopApi.resizeOverlayMode(pill.status === 'idle' ? 'resting' : pill.status)
        }
      }
    }
    window.addEventListener('keydown', onKey)
    return () => window.removeEventListener('keydown', onKey)
  }, [menuOpen, inTauri, pill.status])

  // Notify WebGL2 GlassLayer whenever micro-bar morphs dimensions (52x12 <-> 118x32)
  const triggerGlassMeasure = useCallback(() => {
    const host = pillHostRef.current
    if (!host) return
    host.dispatchEvent(new Event('glass-measure'))
    window.setTimeout(() => {
      pillHostRef.current?.dispatchEvent(new Event('glass-measure'))
    }, 180)
  }, [])

  useEffect(() => {
    triggerGlassMeasure()
  }, [hovering, pill.status, pill.pillScale, triggerGlassMeasure])

  const handleHoverEnter = () => {
    setHovering(true)
    if (inTauri && pill.status === 'idle' && !menuOpen) {
      void desktopApi.resizeOverlayMode('hover')
    }
  }

  const handleHoverLeave = () => {
    setHovering(false)
    if (inTauri && pill.status === 'idle' && !menuOpen) {
      void desktopApi.resizeOverlayMode('resting')
    }
  }

  const handleOpenContextMenu = (e: ReactMouseEvent) => {
    e.preventDefault()
    e.stopPropagation()
    setMenuOpen(true)
    if (inTauri) {
      void desktopApi.resizeOverlayMode('menu')
    }
  }

  const closeMenu = useCallback(() => {
    setMenuOpen(false)
    if (inTauri) {
      void desktopApi.resizeOverlayMode(
        pill.status === 'idle' ? (hovering ? 'hover' : 'resting') : pill.status,
      )
    }
  }, [inTauri, pill.status, hovering])

  // Borderless drag: native OS startDragging in Tauri; smooth pointer offset in browser (ZERO blue guides!)
  const handlePillPointerDown = (e: ReactPointerEvent<HTMLDivElement>) => {
    if (e.button !== 0) return
    const target = e.target as HTMLElement | null
    if (target?.closest('button')) return

    dragStateRef.current = {
      active: true,
      moved: false,
      startX: e.clientX,
      startY: e.clientY,
      originX: browserOffset.x,
      originY: browserOffset.y,
    }
    e.currentTarget.setPointerCapture(e.pointerId)
  }

  const handlePillPointerMove = (e: ReactPointerEvent<HTMLDivElement>) => {
    const drag = dragStateRef.current
    if (!drag.active) return
    const dx = e.clientX - drag.startX
    const dy = e.clientY - drag.startY
    if (!drag.moved && Math.hypot(dx, dy) < 5) return

    drag.moved = true
    if (inTauri) {
      drag.active = false
      if (e.currentTarget.hasPointerCapture(e.pointerId)) {
        e.currentTarget.releasePointerCapture(e.pointerId)
      }
      void (async () => {
        try {
          const win = getCurrentWindow()
          await win.startDragging()
          const pos = await win.outerPosition()
          await desktopApi.savePillPosition(pos.x, pos.y)
        } catch {
          // Ignore cancelled drag
        }
      })()
      return
    }

    setBrowserOffset({
      x: Math.max(-240, Math.min(240, drag.originX + dx)),
      y: Math.max(-180, Math.min(180, drag.originY + dy)),
    })
  }

  const handlePillPointerUp = (e: ReactPointerEvent<HTMLDivElement>) => {
    const drag = dragStateRef.current
    if (!drag.active) return
    drag.active = false
    if (e.currentTarget.hasPointerCapture(e.pointerId)) {
      e.currentTarget.releasePointerCapture(e.pointerId)
    }

    if (drag.moved) {
      if (!inTauri) {
        void desktopApi.savePillPosition(browserOffset.x, browserOffset.y)
      }
      return
    }

    // Short click on resting micro-bar starts dictation immediately
    if (pill.status === 'idle') {
      playChime('start', pill.soundEnabled)
      void desktopApi.startManualDictation()
    }
  }

  const metrics = getPillScaleMetrics(pill.pillScale)
  const glass = useMemo(
    () =>
      computePillGlass(
        {
          pillBlur: pill.pillBlur,
          pillOpacity: pill.pillOpacity,
          pillRefraction: pill.pillRefraction,
          pillStyle: pill.pillStyle,
        },
        resolvedDark,
        inTauri,
      ),
    [pill.pillBlur, pill.pillOpacity, pill.pillRefraction, pill.pillStyle, resolvedDark, inTauri],
  )

  const isAr = pill.uiLang === 'ar'
  const showExpandedIdle = pill.status === 'idle' && hovering

  // In real Tauri window, snoozed window stays hidden; in standalone Chromium preview we render a wake chip
  if (pill.status === 'snoozed' && inTauri) return null

  const pillWidth =
    pill.status === 'idle'
      ? showExpandedIdle
        ? metrics.hoverW
        : metrics.restW
      : pill.status === 'recording'
        ? metrics.recW
        : pill.status === 'transcribing'
          ? metrics.transW
          : pill.status === 'done' || pill.status === 'error'
            ? metrics.doneW
            : 196

  const pillHeight =
    pill.status === 'idle'
      ? showExpandedIdle
        ? metrics.hoverH
        : metrics.restH
      : pill.status === 'recording'
        ? metrics.recH
        : pill.status === 'transcribing'
          ? metrics.transH
          : pill.status === 'done' || pill.status === 'error'
            ? metrics.doneH
            : 40

  const shellStyle = {
    width: `${pillWidth}px`,
    height: `${pillHeight}px`,
    color: glass.textColor,
    '--sawt-pill-canvas-alpha': String(glass.canvasAlpha),
  } as CSSProperties

  return (
    <GlassSurfaceProvider surface="hybrid">
      <GlassStyles />
      <div
        onClick={() => {
          if (menuOpen) closeMenu()
        }}
        className="relative flex h-screen w-screen select-none items-center justify-center overflow-hidden"
        style={
          inTauri
            ? undefined
            : {
                background: resolvedDark
                  ? 'radial-gradient(58% 55% at 22% 24%, rgba(255,66,28,0.44) 0%, rgba(14,11,10,0) 70%), radial-gradient(50% 48% at 80% 72%, rgba(255,140,90,0.28) 0%, rgba(14,11,10,0) 68%), linear-gradient(140deg, #120D0C 0%, #1C1412 52%, #0E0B0A 100%)'
                  : 'radial-gradient(58% 55% at 22% 24%, rgba(255,66,28,0.28) 0%, rgba(250,248,247,0) 70%), radial-gradient(50% 48% at 80% 72%, rgba(255,148,104,0.24) 0%, rgba(250,248,247,0) 68%), linear-gradient(140deg, #FAF8F7 0%, #F1EAE7 52%, #FAF8F7 100%)',
              }
        }
      >
        {/* Subtle desktop window stripes in standalone browser preview so WebGL2 bends rich shapes */}
        {!inTauri && (
          <div aria-hidden="true" className="pointer-events-none absolute inset-0 overflow-hidden">
            <div
              className="absolute top-[18%] left-[12%] h-28 w-72 rounded-3xl border"
              style={{
                background: resolvedDark
                  ? 'linear-gradient(125deg, rgba(255,66,28,0.22), rgba(255,255,255,0.06))'
                  : 'linear-gradient(125deg, rgba(255,66,28,0.18), rgba(255,255,255,0.8))',
                borderColor: resolvedDark ? 'rgba(255,255,255,0.12)' : 'rgba(14,11,10,0.08)',
              }}
            />
            <div
              className="absolute right-[14%] bottom-[22%] h-32 w-80 rounded-3xl border"
              style={{
                background: resolvedDark
                  ? 'linear-gradient(135deg, rgba(255,255,255,0.08), rgba(255,66,28,0.24))'
                  : 'linear-gradient(135deg, rgba(255,255,255,0.85), rgba(255,96,54,0.18))',
                borderColor: resolvedDark ? 'rgba(255,255,255,0.12)' : 'rgba(14,11,10,0.08)',
              }}
            />
          </div>
        )}

        <div
          className="relative z-10 flex flex-col items-center gap-2.5"
          style={
            inTauri
              ? undefined
              : { transform: `translate3d(${browserOffset.x}px, ${browserOffset.y}px, 0)` }
          }
        >
          {/* Sibling Right-Click Snooze & Navigation Menu — NEVER nested inside pill [data-glass-host]! */}
          {menuOpen && (
            <GlassCard
              surface="liquid"
              material="clear"
              live
              blur={Math.max(8, glass.blur)}
              tint={Math.max(0.45, glass.tint)}
              optics={glass.optics}
              role="menu"
              data-testid="overlay-snooze-menu"
              onClick={(e) => e.stopPropagation()}
              className="w-[220px] rounded-2xl p-1.5 shadow-xl"
              style={{ color: glass.textColor }}
            >
              <button
                type="button"
                role="menuitem"
                onClick={() => {
                  playChime('snooze', pill.soundEnabled)
                  closeMenu()
                  void desktopApi.snoozeOverlay(15)
                }}
                className="flex w-full cursor-pointer items-center gap-2.5 rounded-xl px-2.5 py-2 text-start text-xs font-semibold transition-colors hover:bg-black/10 dark:hover:bg-white/12"
              >
                <HugeiconsIcon icon={Moon02Icon} size={15} className="shrink-0 text-[#FF421C]" />
                <span>{isAr ? 'إخفاء لمدة 15 دقيقة' : 'Sleep 15 min'}</span>
              </button>
              <button
                type="button"
                role="menuitem"
                onClick={() => {
                  playChime('snooze', pill.soundEnabled)
                  closeMenu()
                  void desktopApi.snoozeOverlay(60)
                }}
                className="flex w-full cursor-pointer items-center gap-2.5 rounded-xl px-2.5 py-2 text-start text-xs font-semibold transition-colors hover:bg-black/10 dark:hover:bg-white/12"
              >
                <HugeiconsIcon icon={Timer01Icon} size={15} className="shrink-0 opacity-80" />
                <span>{isAr ? 'إخفاء لمدة ساعة' : 'Hide 1 hour'}</span>
              </button>
              <div className="my-1 h-px bg-current opacity-12" />
              <button
                type="button"
                role="menuitem"
                onClick={() => {
                  setBrowserOffset({ x: 0, y: 0 })
                  closeMenu()
                  void desktopApi.resetPillPosition()
                }}
                className="flex w-full cursor-pointer items-center gap-2.5 rounded-xl px-2.5 py-2 text-start text-xs font-semibold transition-colors hover:bg-black/10 dark:hover:bg-white/12"
              >
                <HugeiconsIcon icon={RotateClockwiseIcon} size={15} className="shrink-0 opacity-80" />
                <span>{isAr ? 'إعادة التوسيط' : 'Reset Position'}</span>
              </button>
              <button
                type="button"
                role="menuitem"
                onClick={() => {
                  closeMenu()
                  void desktopApi.openMainTab('appearance')
                }}
                className="flex w-full cursor-pointer items-center gap-2.5 rounded-xl px-2.5 py-2 text-start text-xs font-semibold transition-colors hover:bg-black/10 dark:hover:bg-white/12"
              >
                <HugeiconsIcon icon={Settings01Icon} size={15} className="shrink-0 opacity-80" />
                <span>{isAr ? 'تخصيص المظهر' : 'Appearance Settings'}</span>
              </button>
              <button
                type="button"
                role="menuitem"
                onClick={() => {
                  closeMenu()
                  void desktopApi.openMainTab('home')
                }}
                className="flex w-full cursor-pointer items-center gap-2.5 rounded-xl px-2.5 py-2 text-start text-xs font-semibold transition-colors hover:bg-black/10 dark:hover:bg-white/12"
              >
                <HugeiconsIcon icon={Home01Icon} size={15} className="shrink-0 opacity-80" />
                <span>{isAr ? 'فتح صَوت فلو' : 'Open Sawt Flow'}</span>
              </button>
            </GlassCard>
          )}

          {/* Pill Shell Wrapper: sibling clipped luminous substrate (Tauri only) + single WebGL2 [data-glass-host] */}
          <div className="relative flex items-center justify-center">
            {inTauri && (
              <div
                aria-hidden="true"
                className="pointer-events-none absolute inset-[1px] z-0 rounded-full transition-all duration-200"
                style={glass.substrateStyle}
              />
            )}

            <div
              ref={pillHostRef}
              data-glass-host=""
              data-testid={
                pill.status === 'idle'
                  ? 'overlay-micro-bar'
                  : pill.status === 'recording'
                    ? 'overlay-recording-pill'
                    : undefined
              }
              onPointerEnter={handleHoverEnter}
              onPointerLeave={handleHoverLeave}
              onMouseEnter={handleHoverEnter}
              onMouseLeave={handleHoverLeave}
              onContextMenu={handleOpenContextMenu}
              onPointerDown={handlePillPointerDown}
              onPointerMove={handlePillPointerMove}
              onPointerUp={handlePillPointerUp}
              style={shellStyle}
              className="sawt-overlay-glass-shell relative z-10 flex cursor-grab items-center justify-center overflow-visible rounded-full transition-[width,height] duration-200 ease-out active:cursor-grabbing"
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

              {/* 1. RESTING MICRO-BAR (52x12px resting -> 118x32px hover) */}
              {pill.status === 'idle' && (
                <div className="relative z-10 flex h-full w-full items-center justify-center gap-1.5 px-2">
                  {showExpandedIdle ? (
                    <>
                      <SawtMascot
                        mood="idle"
                        size={metrics.mascotHover}
                        rounded={5}
                        drawVermilionBg={glass.mascotDrawBg}
                        waveColor={glass.mascotWaveColor}
                        eyeColor={glass.mascotEyeColor}
                      />
                      <span
                        dir="ltr"
                        className="sawt-mono truncate text-[10px] font-semibold tracking-tight"
                        style={{ color: glass.textColor }}
                      >
                        {pill.hotkey}
                      </span>
                    </>
                  ) : (
                    <span
                      className="sawt-dot-pulse inline-block h-[5px] w-[5px] rounded-full bg-[#FF421C]"
                      aria-label={isAr ? 'شريط صوت فلو جاهز' : 'Sawt Flow ready'}
                    />
                  )}
                </div>
              )}

              {/* 2. COMPACT ACTIVE RECORDING PILL (208x44px normal) */}
              {pill.status === 'recording' && (
                <div
                  dir="ltr"
                  className="relative z-10 flex h-full w-full items-center justify-between gap-2 px-2"
                >
                  <button
                    type="button"
                    data-testid="overlay-cancel-btn"
                    aria-label={isAr ? 'إلغاء التسجيل' : 'Cancel dictation'}
                    onPointerDown={(e) => e.stopPropagation()}
                    onClick={(e) => {
                      e.stopPropagation()
                      playChime('cancel', pill.soundEnabled)
                      void desktopApi.cancelDictation()
                    }}
                    style={{
                      width: `${metrics.btnSize}px`,
                      height: `${metrics.btnSize}px`,
                      color: glass.textColor,
                    }}
                    className="flex shrink-0 cursor-pointer items-center justify-center rounded-full bg-current/12 transition-transform hover:bg-current/22 active:scale-92"
                  >
                    <HugeiconsIcon icon={Cancel01Icon} size={13} />
                  </button>

                  <div className="flex min-w-0 flex-1 items-center justify-center gap-2">
                    <SawtMascot
                      mood="listening"
                      audioLevel={Math.max(0.28, pill.level)}
                      size={metrics.mascotRec}
                      rounded={7}
                      drawVermilionBg={glass.mascotDrawBg}
                      waveColor={glass.mascotWaveColor}
                      eyeColor={glass.mascotEyeColor}
                      className="shrink-0"
                    />
                    <div className="flex h-6 items-center gap-[3px]" aria-hidden="true">
                      {bars.map((v, idx) => (
                        <span
                          key={idx}
                          className="w-[2.5px] rounded-full transition-[height] duration-75"
                          style={{
                            height: `${Math.round(4 + v * 16)}px`,
                            backgroundColor: v > 0.58 ? '#FF421C' : glass.dotBaseColor,
                          }}
                        />
                      ))}
                    </div>
                  </div>

                  <button
                    type="button"
                    data-testid="overlay-confirm-btn"
                    aria-label={isAr ? 'إنهاء وإدراج النص' : 'Confirm and insert'}
                    onPointerDown={(e) => e.stopPropagation()}
                    onClick={(e) => {
                      e.stopPropagation()
                      playChime('confirm', pill.soundEnabled)
                      void desktopApi.stopManualDictation()
                    }}
                    style={{
                      width: `${metrics.btnSize}px`,
                      height: `${metrics.btnSize}px`,
                    }}
                    className="flex shrink-0 cursor-pointer items-center justify-center rounded-full bg-[#FF421C] text-white shadow-sm transition-transform hover:brightness-110 active:scale-92"
                  >
                    <HugeiconsIcon icon={Tick01Icon} size={14} />
                  </button>
                </div>
              )}

              {/* 3. TRANSCRIBING SHIMMER PILL */}
              {pill.status === 'transcribing' && (
                <div
                  dir="ltr"
                  className="relative z-10 flex h-full w-full items-center justify-center gap-2.5 px-3"
                >
                  <SawtMascot
                    mood="thinking"
                    size={metrics.mascotRec}
                    rounded={7}
                    drawVermilionBg={glass.mascotDrawBg}
                    waveColor={glass.mascotWaveColor}
                    eyeColor={glass.mascotEyeColor}
                    className="shrink-0"
                  />
                  <div className="flex items-center gap-1" aria-label={isAr ? 'جاري التفريغ' : 'Transcribing'}>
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

              {/* 4. DONE COMPACT CHIP */}
              {pill.status === 'done' && (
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
                    <span className="truncate text-[11px] font-bold" style={{ color: glass.textColor }}>
                      {isAr ? 'تم الإدراج' : 'Inserted'}
                    </span>
                  </div>

                  <div className="flex shrink-0 items-center gap-1">
                    <button
                      type="button"
                      aria-label={isAr ? 'تراجع' : 'Undo'}
                      onPointerDown={(e) => e.stopPropagation()}
                      onClick={(e) => {
                        e.stopPropagation()
                        void desktopApi.undoLastPaste()
                      }}
                      className="flex h-6 w-6 cursor-pointer items-center justify-center rounded-full bg-current/10 transition-colors hover:bg-current/20"
                    >
                      <HugeiconsIcon icon={Undo02Icon} size={12} />
                    </button>
                    <button
                      type="button"
                      aria-label={isAr ? 'نسخ' : 'Copy'}
                      onPointerDown={(e) => e.stopPropagation()}
                      onClick={(e) => {
                        e.stopPropagation()
                        void desktopApi.copyText(pill.text)
                      }}
                      className="flex h-6 w-6 cursor-pointer items-center justify-center rounded-full bg-current/10 transition-colors hover:bg-current/20"
                    >
                      <HugeiconsIcon icon={Copy01Icon} size={12} />
                    </button>
                    <button
                      type="button"
                      aria-label={isAr ? 'إغلاق' : 'Close'}
                      onPointerDown={(e) => e.stopPropagation()}
                      onClick={(e) => {
                        e.stopPropagation()
                        void desktopApi.hideOverlay()
                      }}
                      className="flex h-6 w-6 cursor-pointer items-center justify-center rounded-full bg-current/10 transition-colors hover:bg-current/20"
                    >
                      <HugeiconsIcon icon={Cancel01Icon} size={12} />
                    </button>
                  </div>
                </div>
              )}

              {/* 5. ERROR CHIP */}
              {pill.status === 'error' && (
                <div className="relative z-10 flex h-full w-full items-center justify-between gap-2 px-3">
                  <span className="truncate text-[11px] font-semibold text-[#FF7A5C]">
                    {pill.error || (isAr ? 'حدث خطأ' : 'Error')}
                  </span>
                  <button
                    type="button"
                    aria-label={isAr ? 'إغلاق' : 'Close'}
                    onPointerDown={(e) => e.stopPropagation()}
                    onClick={(e) => {
                      e.stopPropagation()
                      void desktopApi.hideOverlay()
                    }}
                    className="flex h-6 w-6 shrink-0 cursor-pointer items-center justify-center rounded-full bg-current/12 hover:bg-current/22"
                  >
                    <HugeiconsIcon icon={Cancel01Icon} size={12} />
                  </button>
                </div>
              )}

              {/* 6. SNOOZED PREVIEW CHIP (Standalone browser preview only) */}
              {pill.status === 'snoozed' && !inTauri && (
                <div className="relative z-10 flex h-full w-full items-center justify-between gap-2 px-3">
                  <div className="flex items-center gap-1.5">
                    <HugeiconsIcon icon={Moon02Icon} size={14} className="shrink-0 text-[#FF421C]" />
                    <span dir="ltr" className="sawt-mono text-[11px] font-semibold">
                      {formatCountdown(pill.snoozeUntilMs || nowMs + 15 * 60_000, nowMs)}
                    </span>
                  </div>
                  <button
                    type="button"
                    onPointerDown={(e) => e.stopPropagation()}
                    onClick={(e) => {
                      e.stopPropagation()
                      playChime('wake', pill.soundEnabled)
                      void desktopApi.wakeOverlay()
                    }}
                    className="cursor-pointer rounded-full bg-[#FF421C] px-2.5 py-1 text-[10px] font-bold text-white hover:brightness-110"
                  >
                    {isAr ? 'استيقاظ' : 'Wake'}
                  </button>
                </div>
              )}
            </div>
          </div>
        </div>
      </div>
    </GlassSurfaceProvider>
  )
}

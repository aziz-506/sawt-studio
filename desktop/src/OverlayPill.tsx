import { useEffect, useRef, useState } from 'react'
import { HugeiconsIcon } from '@hugeicons/react'
import {
  Cancel01Icon,
  CheckmarkCircle02Icon,
  Copy01Icon,
  Mic01Icon,
  StopIcon,
  Undo02Icon,
} from '@hugeicons/core-free-icons'
import { GlassButton, GlassCard, GlassSurfaceProvider } from '@/components/liquid-glass'
import { desktopApi, isTauriEnv } from '@/tauriBridge'
import type { PillPayload } from '@/types'

const BAR_COUNT = 18

function formatTimer(sec: number): string {
  const s = Math.max(0, Math.floor(sec))
  const m = Math.floor(s / 60)
  const r = s % 60
  return `${String(m).padStart(2, '0')}:${String(r).padStart(2, '0')}`
}

export default function OverlayPill() {
  const [pill, setPill] = useState<PillPayload>(() => ({
    status: isTauriEnv() ? 'idle' : 'recording',
    level: 0.42,
    elapsedSec: 3.4,
    text: 'كان في الصالات اللي موجودة وجايبين معاهم أعتقد United States Sports Academy',
    error: null,
    entryId: null,
    uiLang: 'ar',
    theme: 'dark',
    hotkey: 'Ctrl+Win',
  }))
  const [bars, setBars] = useState<number[]>(() =>
    Array.from({ length: BAR_COUNT }, (_, i) => 0.25 + Math.sin(i * 0.6) * 0.2),
  )
  const [hovering, setHovering] = useState(false)
  const hideTimerRef = useRef<number>(0)

  useEffect(() => {
    document.documentElement.lang = pill.uiLang
    document.documentElement.dir = pill.uiLang === 'ar' ? 'rtl' : 'ltr'
    document.documentElement.classList.toggle('dark', pill.theme === 'dark')
  }, [pill.uiLang, pill.theme])

  useEffect(() => {
    let unlisten: (() => void) | undefined
    void desktopApi.onPill((next) => {
      setPill(next)
      if (next.status === 'recording') {
        setBars((prev) => {
          const shifted = prev.slice(1)
          const shaped = Math.min(1, Math.max(0.14, next.level * (0.75 + Math.random() * 0.45)))
          return [...shifted, shaped]
        })
      }
    }).then((fn) => {
      unlisten = fn
    })
    return () => unlisten?.()
  }, [])

  // Auto-hide the safety bar after 6s when done/error unless hovering
  useEffect(() => {
    window.clearTimeout(hideTimerRef.current)
    if ((pill.status === 'done' || pill.status === 'error') && !hovering && isTauriEnv()) {
      hideTimerRef.current = window.setTimeout(() => {
        void desktopApi.hideOverlay()
      }, 6000)
    }
    return () => window.clearTimeout(hideTimerRef.current)
  }, [pill.status, pill.text, hovering])

  const isAr = pill.uiLang === 'ar'
  if (pill.status === 'idle') return null

  return (
    <GlassSurfaceProvider surface="liquid">
      <div
        onMouseEnter={() => setHovering(true)}
        onMouseLeave={() => setHovering(false)}
        className="flex h-screen w-screen items-center justify-center p-2.5"
      >
        <div className="sawt-hero-field relative w-full max-w-[456px] overflow-hidden rounded-[30px] border border-white/20 p-1.5 shadow-2xl">
          <GlassCard
            live={pill.status === 'recording' || pill.status === 'transcribing'}
            surface="liquid"
            blur={6}
            className="relative flex w-full items-center justify-between gap-2.5 rounded-[24px] px-3.5 py-2.5"
          >
            {pill.status === 'recording' && (
              <>
                <div className="flex items-center gap-2.5">
                  <span className="relative flex h-8 w-8 shrink-0 items-center justify-center rounded-full bg-[#C44D23] text-white">
                    <HugeiconsIcon icon={Mic01Icon} size={16} />
                  </span>
                  <div className="flex flex-col leading-tight">
                    <span className="text-xs font-bold">
                      {isAr ? 'جاري الاستماع…' : 'Listening…'}
                    </span>
                    <span dir="ltr" className="sawt-mono text-[11px] opacity-75">
                      {formatTimer(pill.elapsedSec)} · {pill.hotkey}
                    </span>
                  </div>
                </div>

                {/* Live reactive audio level bars */}
                <div dir="ltr" className="flex h-8 flex-1 items-center justify-center gap-[3px] px-1">
                  {bars.map((v, idx) => (
                    <span
                      key={idx}
                      className="w-[3px] rounded-full bg-[#C44D23] transition-[height] duration-75 dark:bg-[#F0825A]"
                      style={{ height: `${Math.round(6 + v * 22)}px` }}
                    />
                  ))}
                </div>

                <div className="flex items-center gap-2">
                  <GlassButton
                    size="sm"
                    aria-label={isAr ? 'إلغاء' : 'Cancel'}
                    icon={<HugeiconsIcon icon={Cancel01Icon} />}
                    className="w-8 !px-0"
                    onClick={() => void desktopApi.cancelDictation()}
                  />
                  <GlassButton
                    size="sm"
                    material="tinted"
                    className="bg-[#C44D23] text-white"
                    icon={<HugeiconsIcon icon={StopIcon} />}
                    iconPosition="start"
                    onClick={() => void desktopApi.toggleDictation()}
                  >
                    {isAr ? 'إدراج' : 'Insert'}
                  </GlassButton>
                </div>
              </>
            )}

            {pill.status === 'transcribing' && (
              <div className="flex w-full items-center justify-between gap-3 py-1">
                <div className="flex items-center gap-2.5">
                  <span className="h-3 w-3 animate-pulse rounded-full bg-[#16795A]" />
                  <span className="text-xs font-semibold">
                    {isAr ? 'جاري التحويل محلياً بـ Cohere 2.0…' : 'Transcribing locally…'}
                  </span>
                </div>
                <span dir="ltr" className="sawt-mono text-[11px] opacity-70">
                  {pill.elapsedSec.toFixed(1)}s
                </span>
              </div>
            )}

            {pill.status === 'done' && (
              <div className="flex w-full flex-col gap-2">
                <div className="flex items-center justify-between gap-2">
                  <div className="flex min-w-0 items-center gap-1.5">
                    <HugeiconsIcon
                      icon={CheckmarkCircle02Icon}
                      size={16}
                      className="shrink-0 text-[#16795A] dark:text-[#4AD1A3]"
                    />
                    <p dir="auto" className="truncate text-xs font-semibold">
                      {pill.text}
                    </p>
                  </div>
                  <button
                    type="button"
                    aria-label="Close"
                    onClick={() => void desktopApi.hideOverlay()}
                    className="flex h-6 w-6 shrink-0 cursor-pointer items-center justify-center rounded-full opacity-60 hover:bg-black/10 hover:opacity-100"
                  >
                    <HugeiconsIcon icon={Cancel01Icon} size={13} />
                  </button>
                </div>

                {/* Safety Net Recovery Row: Undo · Re-Paste · Copy (all 32px sm, 8px apart) */}
                <div className="flex items-center justify-end gap-2">
                  <GlassButton
                    size="sm"
                    icon={<HugeiconsIcon icon={Undo02Icon} />}
                    iconPosition="start"
                    onClick={() => void desktopApi.undoLastPaste()}
                  >
                    {isAr ? 'تراجع Undo' : 'Undo'}
                  </GlassButton>
                  <GlassButton
                    size="sm"
                    icon={<HugeiconsIcon icon={Copy01Icon} />}
                    iconPosition="start"
                    onClick={() => void desktopApi.copyText(pill.text)}
                  >
                    {isAr ? 'نسخ' : 'Copy'}
                  </GlassButton>
                  <GlassButton
                    size="sm"
                    material="tinted"
                    className="bg-[#16795A] text-white"
                    onClick={() => void desktopApi.repasteText(pill.text)}
                  >
                    {isAr ? 'إعادة لصق' : 'Re-Paste'}
                  </GlassButton>
                </div>
              </div>
            )}

            {pill.status === 'error' && (
              <div className="flex w-full items-center justify-between gap-2 py-0.5">
                <span className="truncate text-xs font-semibold text-red-700 dark:text-red-300">
                  {pill.error || (isAr ? 'حدث خطأ أثناء التسجيل' : 'Dictation error')}
                </span>
                <GlassButton size="sm" onClick={() => void desktopApi.hideOverlay()}>
                  {isAr ? 'إغلاق' : 'Dismiss'}
                </GlassButton>
              </div>
            )}
          </GlassCard>
        </div>
      </div>
    </GlassSurfaceProvider>
  )
}

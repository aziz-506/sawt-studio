import { useEffect, useRef, useState } from 'react'
import { HugeiconsIcon } from '@hugeicons/react'
import {
  Cancel01Icon,
  CheckmarkCircle02Icon,
  Copy01Icon,
  Undo02Icon,
} from '@hugeicons/core-free-icons'
import {
  GlassButton,
  GlassButtonGroup,
  GlassButtonGroupItem,
  GlassCard,
  GlassStyles,
  GlassSurfaceProvider,
} from '@/components/liquid-glass'
import { SawtMascot } from '@/SawtMascot'
import { desktopApi, isTauriEnv } from '@/tauriBridge'
import type { PillPayload } from '@/types'

const BAR_COUNT = 14

function formatTimer(sec: number): string {
  const s = Math.max(0, Math.floor(sec))
  const m = Math.floor(s / 60)
  const r = s % 60
  return `${String(m).padStart(2, '0')}:${String(r).padStart(2, '0')}`
}

export default function OverlayPill() {
  const [pill, setPill] = useState<PillPayload>(() => ({
    status: isTauriEnv() ? 'idle' : 'recording',
    level: 0.56,
    elapsedSec: 3.4,
    text: 'كان في الصالات اللي موجودة وجايبين معاهم أعتقد United States Sports Academy',
    error: null,
    entryId: null,
    uiLang: 'ar',
    theme: 'dark',
    hotkey: 'Ctrl+Win',
  }))
  const [bars, setBars] = useState<number[]>(() =>
    Array.from({ length: BAR_COUNT }, (_, i) => 0.25 + Math.sin(i * 0.65) * 0.22),
  )
  const [hovering, setHovering] = useState(false)
  const hideTimerRef = useRef<number>(0)

  useEffect(() => {
    document.body.classList.add('overlay-body')
    document.documentElement.lang = pill.uiLang
    document.documentElement.dir = pill.uiLang === 'ar' ? 'rtl' : 'ltr'
    document.documentElement.classList.add('dark')
  }, [pill.uiLang])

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
      <GlassStyles />
      <div
        onMouseEnter={() => setHovering(true)}
        onMouseLeave={() => setHovering(false)}
        className="flex h-screen w-screen items-center justify-center p-2.5"
      >
        <GlassCard
          live
          material="tinted"
          className="flex w-full max-w-[462px] items-center justify-between gap-3 rounded-[28px] bg-[#140E0D]/88 px-3.5 py-2.5 text-white ring-1 ring-white/20 shadow-[0_20px_50px_rgba(0,0,0,0.55)]"
        >
          {pill.status === 'recording' && (
            <>
              <div className="flex items-center gap-2.5">
                <SawtMascot mood="listening" amplitude={Math.max(0.3, pill.level)} size={40} rounded={12} />
                <div className="flex flex-col leading-tight">
                  <span className="text-xs font-bold text-white">
                    {isAr ? 'جاري الاستماع…' : 'Listening…'}
                  </span>
                  <span dir="ltr" className="sawt-mono text-[11px] text-[#C2B6B1]">
                    {formatTimer(pill.elapsedSec)} · {pill.hotkey}
                  </span>
                </div>
              </div>

              <div dir="ltr" className="flex h-8 flex-1 items-center justify-center gap-[3px] px-1">
                {bars.map((v, idx) => (
                  <span
                    key={idx}
                    className="w-[3px] rounded-full transition-[height] duration-75"
                    style={{
                      height: `${Math.round(6 + v * 22)}px`,
                      backgroundColor: v > 0.55 ? '#FF421C' : '#FFFFFF',
                    }}
                  />
                ))}
              </div>

              <div className="flex items-center gap-2">
                <GlassButton
                  size="sm"
                  material="tinted"
                  className="w-8 !px-0 bg-[#251C1A] text-white"
                  aria-label={isAr ? 'إلغاء' : 'Cancel'}
                  onClick={() => void desktopApi.cancelDictation()}
                  icon={<HugeiconsIcon icon={Cancel01Icon} />}
                />
                <GlassButton
                  size="sm"
                  material="tinted"
                  className="bg-[#FF421C] text-white"
                  onClick={() => void desktopApi.toggleDictation()}
                >
                  {isAr ? '✓ إدراج' : '✓ Insert'}
                </GlassButton>
              </div>
            </>
          )}

          {pill.status === 'transcribing' && (
            <div className="flex w-full items-center justify-between gap-3 py-0.5">
              <div className="flex items-center gap-2.5">
                <SawtMascot mood="thinking" size={36} rounded={11} />
                <span className="text-xs font-bold text-white">
                  {isAr ? 'جاري التحويل محلياً…' : 'Transcribing locally…'}
                </span>
              </div>
              <span dir="ltr" className="sawt-mono text-[11px] font-semibold text-[#FF8C72]">
                {pill.elapsedSec.toFixed(1)}s
              </span>
            </div>
          )}

          {pill.status === 'done' && (
            <div className="flex w-full flex-col gap-2">
              <div className="flex items-center justify-between gap-2">
                <div className="flex min-w-0 items-center gap-2">
                  <SawtMascot mood="happy" size={28} rounded={8} />
                  <p dir="auto" className="truncate text-xs font-semibold text-white">
                    {pill.text}
                  </p>
                </div>
                <button
                  type="button"
                  aria-label="Close"
                  onClick={() => void desktopApi.hideOverlay()}
                  className="flex h-6 w-6 shrink-0 cursor-pointer items-center justify-center rounded-full text-[#A69C98] hover:bg-white/10 hover:text-white"
                >
                  <HugeiconsIcon icon={Cancel01Icon} size={13} />
                </button>
              </div>

              <div className="flex items-center justify-end gap-2">
                <GlassButtonGroup aria-label="Result tools" size="sm" material="tinted" className="bg-[#251C1A] text-white">
                  <GlassButtonGroupItem aria-label={isAr ? 'تراجع' : 'Undo'} onClick={() => void desktopApi.undoLastPaste()}>
                    <HugeiconsIcon icon={Undo02Icon} size={13} />
                  </GlassButtonGroupItem>
                  <GlassButtonGroupItem aria-label={isAr ? 'نسخ' : 'Copy'} onClick={() => void desktopApi.copyText(pill.text)}>
                    <HugeiconsIcon icon={Copy01Icon} size={13} />
                  </GlassButtonGroupItem>
                </GlassButtonGroup>
                <GlassButton
                  size="sm"
                  material="tinted"
                  className="bg-[#FF421C] text-white"
                  icon={<HugeiconsIcon icon={CheckmarkCircle02Icon} />}
                  onClick={() => void desktopApi.repasteText(pill.text)}
                >
                  {isAr ? 'إعادة لصق' : 'Re-Paste'}
                </GlassButton>
              </div>
            </div>
          )}

          {pill.status === 'error' && (
            <div className="flex w-full items-center justify-between gap-2 text-xs text-[#FF8C73]">
              <span className="truncate font-semibold">{pill.error || (isAr ? 'حدث خطأ' : 'Error')}</span>
              <GlassButton size="sm" material="tinted" className="w-8 !px-0 bg-[#251C1A] text-white" onClick={() => void desktopApi.hideOverlay()}>
                ×
              </GlassButton>
            </div>
          )}
        </GlassCard>
      </div>
    </GlassSurfaceProvider>
  )
}

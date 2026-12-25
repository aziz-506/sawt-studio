export type ChimeKind = 'start' | 'confirm' | 'cancel' | 'snooze' | 'wake'

type SfxKey = 'start' | 'confirm' | 'cancel'

let sharedCtx: AudioContext | null = null
const preloadedSfx: Partial<Record<SfxKey, HTMLAudioElement>> = {}

function mapToSfxKey(kind: ChimeKind): SfxKey {
  if (kind === 'start' || kind === 'wake') return 'start'
  if (kind === 'confirm') return 'confirm'
  return 'cancel'
}

function playSynthFallback(key: SfxKey): void {
  try {
    const Ctor =
      window.AudioContext ||
      (window as unknown as { webkitAudioContext?: typeof AudioContext }).webkitAudioContext
    if (!Ctor) return
    if (!sharedCtx) sharedCtx = new Ctor()
    if (sharedCtx.state === 'suspended') {
      void sharedCtx.resume().catch(() => {})
    }
    const ctx = sharedCtx
    const now = ctx.currentTime

    const lpf = ctx.createBiquadFilter()
    lpf.type = 'lowpass'
    lpf.Q.value = 0.707
    lpf.frequency.value = key === 'cancel' ? 920 : key === 'confirm' ? 1600 : 1750
    lpf.connect(ctx.destination)

    const strike = (freq: number, delaySec: number, decaySec: number, gainPeak: number) => {
      const osc = ctx.createOscillator()
      const gain = ctx.createGain()
      osc.type = 'sine'
      osc.frequency.setValueAtTime(freq, now + delaySec)
      gain.gain.setValueAtTime(0.0001, now + delaySec)
      gain.gain.linearRampToValueAtTime(gainPeak, now + delaySec + 0.0045)
      gain.gain.exponentialRampToValueAtTime(0.0001, now + delaySec + decaySec)
      osc.connect(gain)
      gain.connect(lpf)
      osc.start(now + delaySec)
      osc.stop(now + delaySec + decaySec + 0.02)
    }

    if (key === 'start') {
      strike(587.33, 0, 0.085, 0.06)
      strike(880.0, 0.036, 0.125, 0.07)
    } else if (key === 'confirm') {
      strike(783.99, 0, 0.075, 0.055)
      strike(587.33, 0.026, 0.11, 0.06)
    } else {
      strike(220.0, 0, 0.065, 0.055)
    }
  } catch {
    // Ignore autoplay / headless audio restrictions cleanly
  }
}

/**
 * Play mastered studio UI sound effects (start / confirm / cancel) for dictation feedback,
 * with a soft lowpass-damped Web Audio fallback when audio files cannot play.
 */
export function playChime(kind: ChimeKind, enabled: boolean): void {
  if (!enabled || typeof window === 'undefined') return
  const key = mapToSfxKey(kind)
  try {
    let el = preloadedSfx[key]
    if (!el) {
      el = new Audio(`./sfx/${key}.mp3`)
      el.preload = 'auto'
      el.volume = key === 'cancel' ? 0.52 : 0.65
      preloadedSfx[key] = el
    }
    el.currentTime = 0
    const p = el.play()
    if (p && typeof p.catch === 'function') {
      p.catch(() => playSynthFallback(key))
    }
  } catch {
    playSynthFallback(key)
  }
}

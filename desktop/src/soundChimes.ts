export type ChimeKind = 'start' | 'confirm' | 'cancel' | 'snooze' | 'wake'

let sharedCtx: AudioContext | null = null

function getAudioContext(): AudioContext | null {
  if (typeof window === 'undefined') return null
  const Ctor =
    window.AudioContext ||
    (window as unknown as { webkitAudioContext?: typeof AudioContext }).webkitAudioContext
  if (!Ctor) return null
  if (!sharedCtx) {
    sharedCtx = new Ctor()
  }
  if (sharedCtx.state === 'suspended') {
    void sharedCtx.resume().catch(() => {})
  }
  return sharedCtx
}

/**
 * Play subtle, warm Web Audio chimes for dictation feedback.
 * Strictly guarded by `soundEnabled` and try/catch so headless browsers never log errors.
 */
export function playChime(kind: ChimeKind, enabled: boolean): void {
  if (!enabled) return
  try {
    const ctx = getAudioContext()
    if (!ctx) return
    const now = ctx.currentTime
    const osc = ctx.createOscillator()
    const gain = ctx.createGain()

    osc.connect(gain)
    gain.connect(ctx.destination)

    if (kind === 'start') {
      osc.type = 'sine'
      osc.frequency.setValueAtTime(520, now)
      osc.frequency.exponentialRampToValueAtTime(680, now + 0.065)
      gain.gain.setValueAtTime(0.0001, now)
      gain.gain.exponentialRampToValueAtTime(0.055, now + 0.014)
      gain.gain.exponentialRampToValueAtTime(0.0001, now + 0.085)
      osc.start(now)
      osc.stop(now + 0.09)
    } else if (kind === 'confirm') {
      osc.type = 'triangle'
      osc.frequency.setValueAtTime(660, now)
      osc.frequency.exponentialRampToValueAtTime(880, now + 0.075)
      gain.gain.setValueAtTime(0.0001, now)
      gain.gain.exponentialRampToValueAtTime(0.05, now + 0.012)
      gain.gain.exponentialRampToValueAtTime(0.0001, now + 0.1)
      osc.start(now)
      osc.stop(now + 0.11)
    } else if (kind === 'cancel') {
      osc.type = 'sine'
      osc.frequency.setValueAtTime(420, now)
      osc.frequency.exponentialRampToValueAtTime(300, now + 0.06)
      gain.gain.setValueAtTime(0.0001, now)
      gain.gain.exponentialRampToValueAtTime(0.045, now + 0.01)
      gain.gain.exponentialRampToValueAtTime(0.0001, now + 0.075)
      osc.start(now)
      osc.stop(now + 0.08)
    } else if (kind === 'snooze') {
      osc.type = 'sine'
      osc.frequency.setValueAtTime(460, now)
      osc.frequency.exponentialRampToValueAtTime(310, now + 0.11)
      gain.gain.setValueAtTime(0.0001, now)
      gain.gain.exponentialRampToValueAtTime(0.045, now + 0.016)
      gain.gain.exponentialRampToValueAtTime(0.0001, now + 0.13)
      osc.start(now)
      osc.stop(now + 0.14)
    } else {
      // wake
      osc.type = 'sine'
      osc.frequency.setValueAtTime(440, now)
      osc.frequency.exponentialRampToValueAtTime(660, now + 0.09)
      gain.gain.setValueAtTime(0.0001, now)
      gain.gain.exponentialRampToValueAtTime(0.045, now + 0.014)
      gain.gain.exponentialRampToValueAtTime(0.0001, now + 0.11)
      osc.start(now)
      osc.stop(now + 0.12)
    }
  } catch {
    // Ignore autoplay / headless audio restrictions cleanly
  }
}

import React, { useEffect, useRef } from 'react'

export type MascotMood = 'idle' | 'listening' | 'thinking' | 'happy'

export interface SawtMascotProps {
  mood?: MascotMood
  /** Backward-compatible voice amplitude alias (0..1) */
  amplitude?: number
  /** Preferred live voice level (0..1) */
  audioLevel?: number
  size?: number | string
  className?: string
  trackCursor?: boolean
  rounded?: number
  /** Draw opaque Electric Vermilion (#FF421C) square behind the mascot. Set false inside translucent Liquid Glass. */
  drawVermilionBg?: boolean
  /** 3-peak soundwave silhouette color (default pure white #FFFFFF) */
  waveColor?: string
  /** Expressive mascot eye color (default Electric Vermilion #FF421C) */
  eyeColor?: string
  onClick?: () => void
}

interface MascotPose {
  pL: number
  pC: number
  pR: number
  vL: number
  vR: number
  eyeScaleY: number
  eyeScaleX: number
  eyeOx: number
  eyeOy: number
  happy: boolean
}

function computePose(
  t: number,
  mood: MascotMood,
  smoothedAmp: number,
  cur: { x: number; y: number },
  staticOnly: boolean,
): MascotPose {
  const cycle = staticOnly ? 0 : t % 3.45
  let blink = 0
  if (cycle >= 3.18 && cycle < 3.25) blink = (cycle - 3.18) / 0.07
  else if (cycle >= 3.25 && cycle < 3.33) blink = 1 - (cycle - 3.25) / 0.08

  let pL = 32
  let pC = 16
  let pR = 31
  let vL = 55
  let vR = 54
  let eyeScaleY = 1 - blink * 0.92
  let eyeScaleX = 1 + blink * 0.12
  let eyeOx = cur.x
  let eyeOy = cur.y
  let happy = false

  if (mood === 'idle') {
    const w1 = staticOnly ? 0 : Math.sin(t * 2.1) * 3.0
    const w2 = staticOnly ? 0 : Math.sin(t * 1.7 + 1.1) * 4.0
    const w3 = staticOnly ? 0 : Math.sin(t * 2.3 + 2.2) * 3.0
    pL = 32 + w1
    pC = 16 + w2
    pR = 31 + w3
    vL = 55 + (w1 + w2) * 0.35
    vR = 54 + (w2 + w3) * 0.35
    eyeOx = cur.x + (staticOnly ? 0 : Math.sin(t * 0.85) * 1.8)
    eyeOy = cur.y + w2 * 0.3
  } else if (mood === 'listening') {
    const a = Math.max(0.2, Math.min(1, smoothedAmp))
    const s1 = staticOnly ? 0.5 : Math.sin(t * 9.5)
    const s2 = staticOnly ? 0.8 : Math.sin(t * 11.2 + 0.9)
    const s3 = staticOnly ? 0.4 : Math.sin(t * 8.8 + 2.1)
    pL = Math.max(13, 40 - a * 23 * (0.65 + 0.35 * s1))
    pC = Math.max(5, 28 - a * 24 * (0.72 + 0.28 * s2))
    pR = Math.max(13, 39 - a * 22 * (0.65 + 0.35 * s3))
    vL = 56 - a * 7
    vR = 55 - a * 7
    eyeScaleY = (0.95 + a * 0.16) * (1 - blink * 0.88)
    eyeScaleX = 0.98 + a * 0.15
    eyeOx = cur.x * 0.5 + (staticOnly ? 0 : Math.sin(t * 3.8) * 1.4)
    eyeOy = -a * 3.0
  } else if (mood === 'thinking') {
    const wL = staticOnly ? 0.6 : Math.sin(t * 5.2)
    const wC = staticOnly ? -0.2 : Math.sin(t * 5.2 - 1.15)
    const wR = staticOnly ? -0.7 : Math.sin(t * 5.2 - 2.3)
    pL = 34 - wL * 11
    pC = 26 - wC * 13
    pR = 33 - wR * 11
    vL = 54 - (wL + wC) * 4
    vR = 53 - (wC + wR) * 4
    eyeScaleX = 0.72
    eyeScaleY = 0.92 * (1 - blink * 0.9)
    eyeOx = staticOnly ? 2.5 : Math.sin(t * 3.4) * 4.5
    eyeOy = staticOnly ? 0 : Math.cos(t * 5.2) * 1.5
  } else if (mood === 'happy') {
    const b = staticOnly ? 3.0 : Math.abs(Math.sin(t * 6.5)) * 5.0
    pL = 30 - b
    pC = 14 - b * 1.2
    pR = 29 - b
    vL = 52 - b * 0.4
    vR = 51 - b * 0.4
    eyeOy = -b * 0.5
    happy = true
  }

  return { pL, pC, pR, vL, vR, eyeScaleY, eyeScaleX, eyeOx, eyeOy, happy }
}

function buildWavePath(p: MascotPose): string {
  return `M 0 100 L 0 78 C 3 ${p.pL + 12}, 11 ${p.pL}, 18.5 ${p.pL} C 24.5 ${p.pL}, 25.5 ${p.vL}, 30.5 ${p.vL} C 36.5 ${p.vL}, 40.5 ${p.pC}, 50 ${p.pC} C 59.5 ${p.pC}, 63.5 ${p.vR}, 69.5 ${p.vR} C 74.5 ${p.vR}, 75.5 ${p.pR}, 81.5 ${p.pR} C 89 ${p.pR}, 97 ${p.pR + 12}, 100 78 L 100 100 Z`
}

/**
 * Zero-rerender 60fps procedural SVG animation of the official Sawt Flow (#FF421C) 3-peak soundwave mascot.
 * Mutates SVG DOM attributes directly inside a single mount-lifetime requestAnimationFrame loop
 * (0 React setState calls/sec, 0 rAF teardowns when live audioLevel streams).
 */
export const SawtMascot: React.FC<SawtMascotProps> = ({
  mood = 'idle',
  amplitude,
  audioLevel,
  size = 160,
  className = '',
  trackCursor = false,
  rounded = 28,
  drawVermilionBg = true,
  waveColor = '#FFFFFF',
  eyeColor = '#FF421C',
  onClick,
}) => {
  const svgRef = useRef<SVGSVGElement | null>(null)
  const wavePathRef = useRef<SVGPathElement | null>(null)
  const leftEyeRef = useRef<SVGEllipseElement | null>(null)
  const rightEyeRef = useRef<SVGEllipseElement | null>(null)
  const leftHappyRef = useRef<SVGPathElement | null>(null)
  const rightHappyRef = useRef<SVGPathElement | null>(null)

  const cursorRef = useRef({ x: 0, y: 0 })
  const moodRef = useRef<MascotMood>(mood)
  const ampRef = useRef<number>(audioLevel ?? amplitude ?? 0.25)
  const smoothedAmpRef = useRef<number>(audioLevel ?? amplitude ?? 0.25)
  const trackCursorRef = useRef<boolean>(trackCursor)
  const reducedMotionRef = useRef<boolean>(false)

  // Keep latest prop values in refs without ever restarting the rAF loop
  moodRef.current = mood
  ampRef.current = audioLevel ?? amplitude ?? 0.25
  trackCursorRef.current = trackCursor

  const applyPoseToDom = (pose: MascotPose) => {
    const wave = wavePathRef.current
    if (wave) {
      wave.setAttribute('d', buildWavePath(pose))
    }

    const eyeCy = 77.5 + pose.eyeOy
    const rx = 6.2 * pose.eyeScaleX
    const ry = Math.max(1.3, 12.2 * pose.eyeScaleY)
    const lx = 40.5 + pose.eyeOx
    const rxPos = 59.5 + pose.eyeOx

    const leftEye = leftEyeRef.current
    const rightEye = rightEyeRef.current
    const leftHappy = leftHappyRef.current
    const rightHappy = rightHappyRef.current

    if (pose.happy) {
      if (leftEye) leftEye.style.display = 'none'
      if (rightEye) rightEye.style.display = 'none'
      if (leftHappy) {
        leftHappy.style.display = ''
        leftHappy.setAttribute(
          'd',
          `M ${lx - 5.5} ${eyeCy + 2} Q ${lx} ${eyeCy - 6} ${lx + 5.5} ${eyeCy + 2}`,
        )
      }
      if (rightHappy) {
        rightHappy.style.display = ''
        rightHappy.setAttribute(
          'd',
          `M ${rxPos - 5.5} ${eyeCy + 2} Q ${rxPos} ${eyeCy - 6} ${rxPos + 5.5} ${eyeCy + 2}`,
        )
      }
    } else {
      if (leftHappy) leftHappy.style.display = 'none'
      if (rightHappy) rightHappy.style.display = 'none'
      if (leftEye) {
        leftEye.style.display = ''
        leftEye.setAttribute('cx', String(lx))
        leftEye.setAttribute('cy', String(eyeCy))
        leftEye.setAttribute('rx', String(rx))
        leftEye.setAttribute('ry', String(ry))
      }
      if (rightEye) {
        rightEye.style.display = ''
        rightEye.setAttribute('cx', String(rxPos))
        rightEye.setAttribute('cy', String(eyeCy))
        rightEye.setAttribute('rx', String(rx))
        rightEye.setAttribute('ry', String(ry))
      }
    }
  }

  useEffect(() => {
    if (!trackCursor) {
      cursorRef.current = { x: 0, y: 0 }
      return
    }
    const onMove = (e: MouseEvent) => {
      const el = svgRef.current
      if (!el) return
      const r = el.getBoundingClientRect()
      const cx = r.left + r.width / 2
      const cy = r.top + r.height / 2
      const nx = Math.max(-1, Math.min(1, (e.clientX - cx) / 360))
      const ny = Math.max(-1, Math.min(1, (e.clientY - cy) / 360))
      cursorRef.current = { x: nx * 4.5, y: ny * 2.5 }
    }
    window.addEventListener('mousemove', onMove, { passive: true })
    return () => window.removeEventListener('mousemove', onMove)
  }, [trackCursor])

  // Single mount-lifetime animation loop (respecting prefers-reduced-motion)
  useEffect(() => {
    const mq =
      typeof window !== 'undefined' && 'matchMedia' in window
        ? window.matchMedia('(prefers-reduced-motion: reduce)')
        : null
    let raf = 0
    const t0 = performance.now()

    const tick = (now: number) => {
      const t = (now - t0) / 1000
      smoothedAmpRef.current += (ampRef.current - smoothedAmpRef.current) * 0.22
      const cur = trackCursorRef.current ? cursorRef.current : { x: 0, y: 0 }
      const pose = computePose(t, moodRef.current, smoothedAmpRef.current, cur, false)
      applyPoseToDom(pose)
      raf = requestAnimationFrame(tick)
    }

    const startOrFreeze = () => {
      cancelAnimationFrame(raf)
      reducedMotionRef.current = Boolean(mq?.matches)
      if (reducedMotionRef.current) {
        const pose = computePose(0, moodRef.current, ampRef.current, { x: 0, y: 0 }, true)
        applyPoseToDom(pose)
      } else {
        raf = requestAnimationFrame(tick)
      }
    }

    startOrFreeze()
    mq?.addEventListener?.('change', startOrFreeze)
    return () => {
      cancelAnimationFrame(raf)
      mq?.removeEventListener?.('change', startOrFreeze)
    }
  }, [])

  // Update static pose immediately when mood changes under prefers-reduced-motion
  useEffect(() => {
    if (reducedMotionRef.current) {
      applyPoseToDom(computePose(0, mood, ampRef.current, { x: 0, y: 0 }, true))
    }
  }, [mood])

  const initialPose = computePose(0, mood, audioLevel ?? amplitude ?? 0.25, { x: 0, y: 0 }, true)
  const initialWave = buildWavePath(initialPose)
  const initCy = 77.5 + initialPose.eyeOy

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
      {drawVermilionBg && <rect x="0" y="0" width="100" height="100" fill="#FF421C" />}
      <path ref={wavePathRef} d={initialWave} fill={waveColor} />
      <ellipse
        ref={leftEyeRef}
        cx={40.5}
        cy={initCy}
        rx={6.2}
        ry={12.2}
        fill={eyeColor}
        style={{ display: initialPose.happy ? 'none' : '' }}
      />
      <ellipse
        ref={rightEyeRef}
        cx={59.5}
        cy={initCy}
        rx={6.2}
        ry={12.2}
        fill={eyeColor}
        style={{ display: initialPose.happy ? 'none' : '' }}
      />
      <path
        ref={leftHappyRef}
        d={`M 35 ${initCy + 2} Q 40.5 ${initCy - 6} 46 ${initCy + 2}`}
        fill="none"
        stroke={eyeColor}
        strokeWidth="4.6"
        strokeLinecap="round"
        style={{ display: initialPose.happy ? '' : 'none' }}
      />
      <path
        ref={rightHappyRef}
        d={`M 54 ${initCy + 2} Q 59.5 ${initCy - 6} 65 ${initCy + 2}`}
        fill="none"
        stroke={eyeColor}
        strokeWidth="4.6"
        strokeLinecap="round"
        style={{ display: initialPose.happy ? '' : 'none' }}
      />
    </svg>
  )
}

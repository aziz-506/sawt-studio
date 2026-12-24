import { useMemo } from 'react'

interface AcousticWaveBackdropProps {
  progress: number // 0..1
  isPlaying: boolean
  isRecording: boolean
  micLevels: number[]
  theme: 'light' | 'dark'
}

const BAR_COUNT = 56

export function AcousticWaveBackdrop({
  progress,
  isPlaying,
  isRecording,
  micLevels,
  theme,
}: AcousticWaveBackdropProps) {
  const staticBars = useMemo(() => {
    const out: number[] = []
    for (let i = 0; i < BAR_COUNT; i++) {
      const t = i / (BAR_COUNT - 1)
      const env = Math.sin(t * Math.PI)
      const h1 = Math.abs(Math.sin(i * 0.48 + 0.7)) * 0.6
      const h2 = Math.abs(Math.cos(i * 1.13 + 0.3)) * 0.4
      out.push(0.16 + env * (h1 + h2) * 0.84)
    }
    return out
  }, [])

  const bars = isRecording && micLevels.length === BAR_COUNT ? micLevels : staticBars
  const playedIndex = Math.round(Math.min(1, Math.max(0, progress)) * BAR_COUNT)

  const activeFill = isRecording
    ? theme === 'dark'
      ? '#f07144'
      : '#c44d23'
    : theme === 'dark'
      ? '#39c095'
      : '#16795a'

  const idleFill =
    theme === 'dark' ? 'rgba(244, 241, 234, 0.16)' : 'rgba(26, 23, 20, 0.14)'

  return (
    <div
      aria-hidden="true"
      className="pointer-events-none absolute inset-0 overflow-hidden rounded-[26px]"
    >
      {/* Saturated geometric color fields directly in DOM for WebGL2 glass refraction */}
      <svg
        viewBox="0 0 1000 220"
        preserveAspectRatio="none"
        className="h-full w-full"
      >
        <defs>
          <linearGradient id="sawtRibbonA" x1="0%" y1="0%" x2="100%" y2="0%">
            <stop
              offset="0%"
              stopColor={theme === 'dark' ? '#c44d23' : '#df8961'}
              stopOpacity={theme === 'dark' ? 0.55 : 0.45}
            />
            <stop
              offset="50%"
              stopColor={theme === 'dark' ? '#d49a4a' : '#e4be83'}
              stopOpacity={theme === 'dark' ? 0.32 : 0.35}
            />
            <stop
              offset="100%"
              stopColor={theme === 'dark' ? '#16795a' : '#5bb494'}
              stopOpacity={theme === 'dark' ? 0.52 : 0.45}
            />
          </linearGradient>
          <linearGradient id="sawtRibbonB" x1="0%" y1="100%" x2="100%" y2="0%">
            <stop
              offset="0%"
              stopColor={theme === 'dark' ? '#16795a' : '#65ba9a'}
              stopOpacity={theme === 'dark' ? 0.4 : 0.34}
            />
            <stop
              offset="100%"
              stopColor={theme === 'dark' ? '#e1693e' : '#df8057'}
              stopOpacity={theme === 'dark' ? 0.38 : 0.32}
            />
          </linearGradient>
        </defs>

        <path
          d="M0,152 C190,72 340,210 540,124 C720,46 860,174 1000,98 L1000,220 L0,220 Z"
          fill="url(#sawtRibbonA)"
        />
        <path
          d="M0,185 C230,115 410,48 640,148 C800,210 910,120 1000,142 L1000,220 L0,220 Z"
          fill="url(#sawtRibbonB)"
        />

        {/* Crisp acoustic harmonic bars */}
        <g>
          {bars.map((val, idx) => {
            const x = 24 + idx * ((1000 - 48) / BAR_COUNT)
            const pulse =
              isPlaying && Math.abs(idx - playedIndex) <= 3
                ? 1 + (1 - Math.abs(idx - playedIndex) / 4) * 0.25
                : 1
            const h = Math.max(14, Math.min(138, val * 118 * pulse))
            const y = 110 - h / 2
            const active = isRecording || idx <= playedIndex
            return (
              <rect
                key={idx}
                x={x}
                y={y}
                width="8"
                height={h}
                rx="4"
                fill={active ? activeFill : idleFill}
                opacity={active ? 0.72 : 0.5}
              />
            )
          })}
        </g>
      </svg>
    </div>
  )
}

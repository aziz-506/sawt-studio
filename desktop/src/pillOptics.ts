import type { CSSProperties } from 'react'
import type { GlassOptics } from '@/components/liquid-glass'
import type { AppConfig, PillScale, PillStyle, ThemeMode } from '@/types'

export interface PillScaleMetrics {
  restW: number
  restH: number
  hoverW: number
  hoverH: number
  recW: number
  recH: number
  transW: number
  transH: number
  doneW: number
  doneH: number
  mascotRec: number
  mascotHover: number
  btnSize: number
}

export const PILL_SCALE_METRICS: Record<PillScale, PillScaleMetrics> = {
  compact: {
    restW: 46,
    restH: 10,
    hoverW: 106,
    hoverH: 28,
    recW: 184,
    recH: 38,
    transW: 112,
    transH: 38,
    doneW: 218,
    doneH: 38,
    mascotRec: 22,
    mascotHover: 16,
    btnSize: 24,
  },
  normal: {
    restW: 52,
    restH: 12,
    hoverW: 118,
    hoverH: 32,
    recW: 208,
    recH: 44,
    transW: 126,
    transH: 44,
    doneW: 244,
    doneH: 44,
    mascotRec: 26,
    mascotHover: 18,
    btnSize: 28,
  },
  large: {
    restW: 60,
    restH: 14,
    hoverW: 132,
    hoverH: 36,
    recW: 236,
    recH: 50,
    transW: 142,
    transH: 50,
    doneW: 268,
    doneH: 50,
    mascotRec: 30,
    mascotHover: 20,
    btnSize: 32,
  },
}

export function getPillScaleMetrics(scale: PillScale | string): PillScaleMetrics {
  if (scale === 'compact' || scale === 'large') return PILL_SCALE_METRICS[scale]
  return PILL_SCALE_METRICS.normal
}

export function resolveIsDark(theme: ThemeMode | string): boolean {
  if (theme === 'dark') return true
  if (theme === 'light') return false
  if (typeof window !== 'undefined' && 'matchMedia' in window) {
    return window.matchMedia('(prefers-color-scheme: dark)').matches
  }
  return true
}

export interface ComputedPillGlass {
  surface: 'liquid'
  blur: number
  tint: number
  optics: GlassOptics
  effectiveDark: boolean
  textColor: string
  mutedTextColor: string
  dotBaseColor: string
  mascotWaveColor: string
  mascotEyeColor: string
  mascotDrawBg: boolean
  canvasAlpha: number
  substrateStyle: CSSProperties
}

export function computePillGlass(
  cfg: Pick<AppConfig, 'pillBlur' | 'pillOpacity' | 'pillRefraction' | 'pillStyle'>,
  resolvedDark: boolean,
  inOverlayWindow: boolean,
): ComputedPillGlass {
  const blurNorm = Math.max(0, Math.min(100, cfg.pillBlur)) / 100
  const opacityNorm = (Math.max(15, Math.min(95, cfg.pillOpacity)) - 15) / 80
  const refractNorm = Math.max(0, Math.min(100, cfg.pillRefraction)) / 100

  const style: PillStyle =
    cfg.pillStyle === 'clear' || cfg.pillStyle === 'obsidian' || cfg.pillStyle === 'vermilion'
      ? cfg.pillStyle
      : 'auto'

  const effectiveDark =
    style === 'obsidian' || style === 'vermilion'
      ? true
      : style === 'clear'
        ? false
        : resolvedDark

  // 0..18px real 32-tap WebGL2 Gaussian blur
  const blur = Number((blurNorm * 18).toFixed(2))

  // 0.08..0.84 tint veil (Clear stays extra crystalline; Vermilion keeps vibrant punch)
  const baseTint = 0.08 + opacityNorm * 0.76
  const tint =
    style === 'clear'
      ? Number((baseTint * 0.45).toFixed(3))
      : style === 'vermilion'
        ? Number((0.22 + opacityNorm * 0.64).toFixed(3))
        : Number(baseTint.toFixed(3))

  const tintColor =
    style === 'vermilion'
      ? '#FF421C'
      : style === 'obsidian'
        ? '#120E0D'
        : style === 'clear'
          ? '#FFFFFF'
          : effectiveDark
            ? '#14100E'
            : '#FFFFFF'

  const optics: GlassOptics = {
    bendMode: 'bezel',
    bendDepth: Number((0.42 + refractNorm * 0.48).toFixed(3)),
    refraction: Number((0.35 + refractNorm * 2.15).toFixed(3)),
    dispersion: Number((0.08 + refractNorm * 0.72).toFixed(3)),
    zoom: Number((1 + refractNorm * 0.06).toFixed(3)),
    rimShine: Number((0.35 + refractNorm * 0.55).toFixed(3)),
    tintColor,
    saturation: style === 'clear' ? 1.65 : 1.45,
    light: 0.95,
    rim: 1.15,
    fresnel: 1.2,
    caustic: 0.85,
    cursorLight: true,
    borderColor:
      style === 'vermilion' ? '#FFD2C7' : effectiveDark ? '#FFFFFF' : '#14100E',
    borderAlpha: style === 'vermilion' ? 0.36 : effectiveDark ? 0.22 : 0.12,
    borderWidth: 1,
    // Keep shadow compact inside transparent Tauri overlay window so canvas never clips at window bounds
    shadow: inOverlayWindow ? 0.26 : 0.85,
    shadowSoftness: inOverlayWindow ? 0.30 : 0.9,
    shadowOffset: inOverlayWindow ? 0.26 : 0.85,
    shadowFlush: true,
    dark: { tint, tintColor },
  }

  const substrateAlpha = inOverlayWindow ? Number((0.24 + opacityNorm * 0.66).toFixed(3)) : 0
  const substrateBackground =
    style === 'vermilion'
      ? 'linear-gradient(125deg, #FF421C 0%, #D92B09 48%, #7A1605 100%), radial-gradient(circle at 22% 18%, rgba(255,196,176,0.55), transparent 58%)'
      : effectiveDark
        ? 'linear-gradient(135deg, rgba(255,66,28,0.34) 0%, rgba(20,16,14,0.92) 48%, rgba(255,255,255,0.22) 100%), radial-gradient(circle at 82% 24%, rgba(255,112,72,0.38), transparent 55%)'
        : 'linear-gradient(135deg, rgba(255,96,54,0.24) 0%, rgba(250,248,247,0.92) 50%, rgba(255,255,255,0.96) 100%), radial-gradient(circle at 20% 25%, rgba(255,66,28,0.28), transparent 55%)'

  return {
    surface: 'liquid' as const,
    blur,
    tint,
    optics,
    effectiveDark,
    textColor: effectiveDark ? '#FFFFFF' : '#14100E',
    mutedTextColor: effectiveDark ? 'rgba(255,255,255,0.72)' : 'rgba(20,16,14,0.64)',
    dotBaseColor: effectiveDark ? 'rgba(255,255,255,0.88)' : 'rgba(20,16,14,0.72)',
    mascotWaveColor: effectiveDark ? '#FFFFFF' : '#161210',
    mascotEyeColor: style === 'vermilion' ? '#FF421C' : '#FF421C',
    mascotDrawBg: style === 'vermilion',
    canvasAlpha: inOverlayWindow ? Number((0.52 + opacityNorm * 0.48).toFixed(3)) : 1,
    substrateStyle: {
      opacity: substrateAlpha,
      backgroundImage: substrateBackground,
    },
  }
}

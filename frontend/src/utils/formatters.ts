import type { SubtitleCue, TranscriptionResult, WordTimestamp } from '@/types'

export function formatClock(sec: number): string {
  const safe = Math.max(0, Number.isFinite(sec) ? sec : 0)
  const mins = Math.floor(safe / 60)
  const secs = Math.floor(safe % 60)
  return `${String(mins).padStart(2, '0')}:${String(secs).padStart(2, '0')}`
}

export function formatPreciseClock(sec: number): string {
  const safe = Math.max(0, Number.isFinite(sec) ? sec : 0)
  const mins = Math.floor(safe / 60)
  const secs = Math.floor(safe % 60)
  const tenths = Math.floor((safe * 10) % 10)
  return `${String(mins).padStart(2, '0')}:${String(secs).padStart(2, '0')}.${tenths}`
}

export function formatSrtTime(sec: number, separator: ',' | '.' = ','): string {
  const totalMs = Math.max(0, Math.round((Number.isFinite(sec) ? sec : 0) * 1000))
  const ms = totalMs % 1000
  const totalS = Math.floor(totalMs / 1000)
  const s = totalS % 60
  const m = Math.floor(totalS / 60) % 60
  const h = Math.floor(totalS / 3600)
  return `${String(h).padStart(2, '0')}:${String(m).padStart(2, '0')}:${String(s).padStart(2, '0')}${separator}${String(ms).padStart(3, '0')}`
}

export function buildSrt(result: TranscriptionResult): string {
  const cues: SubtitleCue[] =
    result.cues && result.cues.length > 0
      ? result.cues
      : [{ start: 0, end: result.duration_sec || 0, text: result.text }]
  return (
    cues
      .map(
        (cue, idx) =>
          `${idx + 1}\n${formatSrtTime(cue.start, ',')} --> ${formatSrtTime(cue.end, ',')}\n${cue.text}`,
      )
      .join('\n\n') + '\n'
  )
}

export function buildVtt(result: TranscriptionResult): string {
  const cues: SubtitleCue[] =
    result.cues && result.cues.length > 0
      ? result.cues
      : [{ start: 0, end: result.duration_sec || 0, text: result.text }]
  return (
    'WEBVTT\n\n' +
    cues
      .map(
        (cue) =>
          `${formatSrtTime(cue.start, '.')} --> ${formatSrtTime(cue.end, '.')}\n${cue.text}`,
      )
      .join('\n\n') +
    '\n'
  )
}

export function isLatinWord(text: string): boolean {
  return /[A-Za-z]/.test(text) && !/[\u0600-\u06FF]/.test(text)
}

export interface BidiWordRun {
  dir: 'ltr' | 'rtl'
  items: { word: WordTimestamp; index: number }[]
}

/**
 * Group consecutive Latin/English words into one LTR run so multi-word English
 * phrases inside Saudi Arabic sentences (e.g. "United States Sports Academy")
 * render strictly Left-to-Right while keeping every individual word clickable.
 */
export function groupBidiWordRuns(words: WordTimestamp[]): BidiWordRun[] {
  const runs: BidiWordRun[] = []
  for (let i = 0; i < words.length; i++) {
    const word = words[i]
    const dir: 'ltr' | 'rtl' = isLatinWord(word.text) ? 'ltr' : 'rtl'
    const last = runs[runs.length - 1]
    if (last && last.dir === dir) {
      last.items.push({ word, index: i })
    } else {
      runs.push({ dir, items: [{ word, index: i }] })
    }
  }
  return runs
}

export function triggerDownload(content: string, filename: string, mime: string): void {
  const blob = new Blob([content], { type: mime })
  const url = URL.createObjectURL(blob)
  const a = document.createElement('a')
  a.href = url
  a.download = filename
  document.body.appendChild(a)
  a.click()
  a.remove()
  setTimeout(() => URL.revokeObjectURL(url), 1000)
}

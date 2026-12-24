import { useMemo } from 'react'
import { HugeiconsIcon } from '@hugeicons/react'
import { Copy01Icon, Search01Icon } from '@hugeicons/core-free-icons'
import { GlassButton } from '@/components/liquid-glass'
import { GlassInput } from '@/components/liquid-glass/glass-input'
import { tr } from '@/i18n'
import type { TranscriptionJob, TranscriptView, UiLang } from '@/types'
import { formatPreciseClock, formatSrtTime, groupBidiWordRuns } from '@/utils/formatters'

interface TranscriptWorkspaceProps {
  uiLang: UiLang
  activeView: TranscriptView
  job: TranscriptionJob | null
  currentTime: number
  searchQuery: string
  onSearchChange: (q: string) => void
  editedPlainText: string
  onEditedPlainTextChange: (next: string) => void
  onSeek: (sec: number) => void
  onCopyText: () => void
  onTrySample: () => void
}

export function TranscriptWorkspace({
  uiLang,
  activeView,
  job,
  currentTime,
  searchQuery,
  onSearchChange,
  editedPlainText,
  onEditedPlainTextChange,
  onSeek,
  onCopyText,
  onTrySample,
}: TranscriptWorkspaceProps) {
  const result = job?.result ?? null
  const words = result?.words ?? []
  const cues = result?.cues ?? []
  const normalizedQuery = searchQuery.trim().toLowerCase()

  const bidiRuns = useMemo(() => groupBidiWordRuns(words), [words])

  const activeWordIndex = useMemo(() => {
    if (!words.length || currentTime <= 0.001) return -1
    // 1. Exact half-open interval [start, end) so clicking word[i].start never matches word[i-1].end
    for (let i = 0; i < words.length; i++) {
      const isLast = i === words.length - 1
      if (
        currentTime >= words[i].start &&
        (isLast ? currentTime <= words[i].end + 0.05 : currentTime < words[i].end)
      ) {
        return i
      }
    }
    // 2. Fallback tolerance for subtle boundary clicks
    for (let i = 0; i < words.length; i++) {
      if (currentTime >= words[i].start - 0.02 && currentTime <= words[i].end + 0.02) {
        return i
      }
    }
    return -1
  }, [words, currentTime])

  const wordCount = useMemo(() => {
    const src = editedPlainText || result?.text || ''
    return src.trim() ? src.trim().split(/\s+/).length : 0
  }, [editedPlainText, result?.text])

  if (!job) {
    return (
      <section className="sawt-panel flex min-h-0 flex-1 flex-col items-center justify-center rounded-3xl p-8 text-center">
        <h2 className="text-lg font-semibold">{tr(uiLang, 'queueEmpty')}</h2>
        <p className="mt-2 max-w-md text-sm leading-relaxed text-[var(--ink-secondary)]">
          {tr(uiLang, 'dropHint')}
        </p>
        <div className="mt-5">
          <GlassButton
            size="md"
            material="tinted"
            className="bg-[#C44D23] text-white"
            onClick={onTrySample}
          >
            {tr(uiLang, 'trySample')}
          </GlassButton>
        </div>
      </section>
    )
  }

  const isWorking = job.status === 'queued' || job.status === 'running'
  const isFailed = job.status === 'failed'

  return (
    <section className="sawt-panel flex min-h-0 flex-1 flex-col overflow-hidden rounded-3xl">
      {/* Header strip: file identity & evidence metrics on leading edge, 40px search + copy on trailing edge */}
      <div className="flex flex-wrap items-center justify-between gap-3 border-b border-[var(--border-hairline)] px-5 py-3.5">
        <div className="flex min-w-0 flex-col gap-0.5">
          <div className="flex flex-wrap items-center gap-2">
            <h2 className="truncate text-[15px] font-semibold tracking-tight">
              {job.filename}
            </h2>
            {result && (
              <span
                dir="ltr"
                className="sawt-mono rounded-full bg-[#16795A]/12 px-2.5 py-0.5 text-[11px] font-medium text-[#16795A] dark:bg-[#2EA880]/15 dark:text-[#4AD1A3]"
              >
                {result.model === 'full' ? '2.0 Full' : '2.0 Nano'} · {result.rtfx.toFixed(1)}x
              </span>
            )}
            {job.isDemo && (
              <span className="rounded-full bg-[#C44D23]/12 px-2.5 py-0.5 text-[11px] font-medium text-[#C44D23] dark:text-[#F0825A]">
                {tr(uiLang, 'demoStatus')}
              </span>
            )}
          </div>
          <div className="flex flex-wrap items-center gap-3 text-xs text-[var(--ink-secondary)]">
            {result ? (
              <>
                <span className="sawt-mono">
                  {wordCount} {tr(uiLang, 'wordsUnit')}
                </span>
                <span>·</span>
                <span className="sawt-mono">
                  {tr(uiLang, 'durationUnit')} {result.duration_sec.toFixed(1)}s
                </span>
                <span>·</span>
                <span>
                  {result.language === 'auto' ? 'Auto (AR/EN)' : result.language.toUpperCase()}
                </span>
              </>
            ) : (
              <span>{uiLang === 'ar' ? job.stage_ar : job.stage_en}</span>
            )}
          </div>
        </div>

        <div className="flex items-center gap-2">
          <GlassInput
            size="md"
            value={searchQuery}
            onValueChange={onSearchChange}
            placeholder={tr(uiLang, 'searchPlaceholder')}
            clearLabel={tr(uiLang, 'clearSearch')}
            start={<HugeiconsIcon icon={Search01Icon} />}
            className="w-48 sm:w-60"
          />
          <GlassButton
            size="md"
            material="tinted"
            className="bg-neutral-900/8 text-[var(--ink-primary)] dark:bg-white/10 dark:text-white"
            icon={<HugeiconsIcon icon={Copy01Icon} />}
            iconPosition="start"
            disabled={!result && !editedPlainText}
            onClick={onCopyText}
          >
            {tr(uiLang, 'copyBtn')}
          </GlassButton>
        </div>
      </div>

      {/* Body surface */}
      <div className="sawt-scroll min-h-0 flex-1 overflow-y-auto px-5 py-5 sm:px-7 sm:py-6">
        {isWorking && (
          <div className="flex flex-col gap-4 py-6">
            <div className="flex items-center justify-between text-sm font-medium">
              <span>{uiLang === 'ar' ? job.stage_ar : job.stage_en}</span>
              <span className="sawt-mono text-[var(--ink-secondary)]">
                {Math.round(job.progress)}%
              </span>
            </div>
            <div className="h-2 w-full overflow-hidden rounded-full bg-black/8 dark:bg-white/10">
              <div
                className="h-full rounded-full bg-[#C44D23] transition-[width] duration-300"
                style={{ width: `${Math.max(6, Math.min(100, job.progress))}%` }}
              />
            </div>
            {job.partial_text && (
              <p
                dir="auto"
                className="mt-2 rounded-2xl border border-[var(--border-hairline)] bg-[var(--surface-subtle)] p-4 text-base leading-loose"
              >
                {job.partial_text}
              </p>
            )}
          </div>
        )}

        {isFailed && (
          <div className="rounded-2xl border border-red-500/25 bg-red-500/8 p-5 text-sm text-red-700 dark:text-red-300">
            <p className="font-semibold">{tr(uiLang, 'failed')}</p>
            {job.error && <p className="sawt-mono mt-1 text-xs opacity-90">{job.error}</p>}
          </div>
        )}

        {!isWorking && !isFailed && result && activeView === 'interactive' && (
          <div className="flex flex-col gap-4">
            <p className="text-xs text-[var(--ink-muted)]">{tr(uiLang, 'clickWordHint')}</p>
            {words.length > 0 ? (
              <div
                dir="auto"
                className="text-[20px] leading-[2.25] font-medium tracking-[-0.005em] text-[var(--ink-primary)] sm:text-[22px]"
              >
                {bidiRuns.map((run, runIdx) => {
                  if (run.dir === 'ltr') {
                    return (
                      <span
                        key={`run-${runIdx}`}
                        dir="ltr"
                        className="mx-1 inline-flex flex-wrap items-baseline gap-1 align-baseline"
                      >
                        {run.items.map(({ word, index }) => {
                          const isActive = index === activeWordIndex
                          const isMatch =
                            normalizedQuery.length > 0 &&
                            word.text.toLowerCase().includes(normalizedQuery)
                          return (
                            <button
                              key={`${index}-${word.start}`}
                              type="button"
                              onClick={() => onSeek(word.start + 0.005)}
                              title={`${formatPreciseClock(word.start)} – ${formatPreciseClock(word.end)}`}
                              className={`cursor-pointer rounded-xl px-2 py-0.5 transition-colors duration-150 ${
                                isActive
                                  ? 'bg-[#C44D23] text-white shadow-sm'
                                  : isMatch
                                    ? 'bg-amber-400/35 text-[var(--ink-primary)] ring-1 ring-amber-500/50'
                                    : 'bg-[#16795A]/10 text-[#116349] hover:bg-[#16795A]/20 dark:bg-[#2EA880]/16 dark:text-[#6EE2BB] dark:hover:bg-[#2EA880]/28'
                              }`}
                            >
                              {word.text}
                            </button>
                          )
                        })}
                      </span>
                    )
                  }
                  return (
                    <span key={`run-${runIdx}`} className="inline">
                      {run.items.map(({ word, index }) => {
                        const isActive = index === activeWordIndex
                        const isMatch =
                          normalizedQuery.length > 0 &&
                          word.text.toLowerCase().includes(normalizedQuery)
                        return (
                          <button
                            key={`${index}-${word.start}`}
                            type="button"
                            onClick={() => onSeek(word.start + 0.005)}
                            title={`${formatPreciseClock(word.start)} – ${formatPreciseClock(word.end)}`}
                            className={`mx-0.5 inline cursor-pointer rounded-xl px-1.5 py-0.5 transition-colors duration-150 ${
                              isActive
                                ? 'bg-[#C44D23] text-white shadow-sm'
                                : isMatch
                                  ? 'bg-amber-400/35 text-[var(--ink-primary)] ring-1 ring-amber-500/50'
                                  : 'hover:bg-black/6 dark:hover:bg-white/10'
                            }`}
                          >
                            {word.text}
                          </button>
                        )
                      })}
                    </span>
                  )
                })}
              </div>
            ) : (
              <p dir="auto" className="text-lg leading-loose">
                {result.text || tr(uiLang, 'noSpeech')}
              </p>
            )}

            {/* Word-level 10ms timestamp strip for active word */}
            {activeWordIndex >= 0 && words[activeWordIndex] && (
              <div className="mt-2 inline-flex w-fit items-center gap-2 rounded-full border border-[var(--border-hairline)] bg-[var(--surface-subtle)] px-3.5 py-1.5 text-xs">
                <span className="h-2 w-2 rounded-full bg-[#C44D23]" />
                <span className="font-semibold">{words[activeWordIndex].text}</span>
                <span dir="ltr" className="sawt-mono text-[var(--ink-secondary)]">
                  {formatPreciseClock(words[activeWordIndex].start)} →{' '}
                  {formatPreciseClock(words[activeWordIndex].end)}
                </span>
              </div>
            )}
          </div>
        )}

        {!isWorking && !isFailed && result && activeView === 'plain' && (
          <div className="flex h-full min-h-[260px] flex-col gap-3">
            <p className="text-xs text-[var(--ink-muted)]">{tr(uiLang, 'editHint')}</p>
            <textarea
              dir="auto"
              value={editedPlainText}
              onChange={(e) => onEditedPlainTextChange(e.target.value)}
              className="sawt-scroll min-h-[240px] flex-1 resize-none rounded-2xl border border-[var(--border-hairline)] bg-[var(--surface-subtle)] p-5 text-[18px] leading-[2.0] text-[var(--ink-primary)] outline-none focus:border-[#C44D23]/50"
            />
          </div>
        )}

        {!isWorking && !isFailed && result && activeView === 'subtitles' && (
          <div className="flex flex-col gap-2.5">
            {(cues.length > 0
              ? cues
              : [{ start: 0, end: result.duration_sec, text: result.text }]
            ).map((cue, idx) => {
              const isActive =
                currentTime >= cue.start - 0.04 && currentTime <= cue.end + 0.06
              const isMatch =
                normalizedQuery.length > 0 &&
                cue.text.toLowerCase().includes(normalizedQuery)
              return (
                <button
                  key={`${idx}-${cue.start}`}
                  type="button"
                  onClick={() => onSeek(cue.start)}
                  className={`flex w-full cursor-pointer flex-col gap-1.5 rounded-2xl border p-4 text-start transition-colors ${
                    isActive
                      ? 'border-[#C44D23]/50 bg-[#C44D23]/8'
                      : isMatch
                        ? 'border-amber-500/40 bg-amber-400/12'
                        : 'border-[var(--border-hairline)] bg-[var(--surface-subtle)] hover:border-[var(--border-strong)]'
                  }`}
                >
                  <div className="flex items-center justify-between gap-2 text-xs">
                    <span className="sawt-mono font-semibold text-[#C44D23]">
                      #{idx + 1}
                    </span>
                    <span dir="ltr" className="sawt-mono text-[var(--ink-secondary)]">
                      {formatSrtTime(cue.start, ',')} --&gt; {formatSrtTime(cue.end, ',')}
                    </span>
                  </div>
                  <p dir="auto" className="text-[16px] leading-relaxed font-medium">
                    {cue.text}
                  </p>
                </button>
              )
            })}
          </div>
        )}
      </div>
    </section>
  )
}

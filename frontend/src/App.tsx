import { useCallback, useEffect, useMemo, useRef, useState, type DragEvent } from 'react'
import { HugeiconsIcon } from '@hugeicons/react'
import {
  Copy01Icon,
  Delete02Icon,
  Download01Icon,
  FileAudioIcon,
  GoBackward10SecIcon,
  GoForward10SecIcon,
  Mic01Icon,
  Moon02Icon,
  PauseIcon,
  PlayIcon,
  SlidersHorizontalIcon,
  SparklesIcon,
  StopIcon,
  Sun01Icon,
  Upload02Icon,
} from '@hugeicons/core-free-icons'

import {
  GlassActionButton,
  GlassButton,
  GlassButtonGroup,
  GlassButtonGroupItem,
  GlassButtonGroupSeparator,
  GlassCard,
  GlassSurfaceProvider,
  GlassTabs,
} from '@/components/liquid-glass'
import {
  GlassDropdownMenu,
  GlassDropdownMenuContent,
  GlassDropdownMenuItem,
  GlassDropdownMenuSeparator,
  GlassDropdownMenuTrigger,
} from '@/components/liquid-glass/glass-dropdown-menu'
import { GlassSelect } from '@/components/liquid-glass/glass-select'
import { GlassToaster, toast } from '@/components/liquid-glass/glass-toast'
import { RangeSlider } from '@/components/liquid-glass/controls/RangeSlider'
import { Switch } from '@/components/liquid-glass/controls/Switch'

import { AcousticWaveBackdrop } from '@/components/AcousticWaveBackdrop'
import { GgufSettingsDialog } from '@/components/GgufSettingsDialog'
import { TranscriptWorkspace } from '@/components/TranscriptWorkspace'
import { DEMO_SAUDI_JOB, FALLBACK_SYSTEM_INFO } from '@/demoData'
import { tr } from '@/i18n'
import type {
  SystemInfo,
  ThemeMode,
  TranscriptionJob,
  TranscriptView,
  UiLang,
} from '@/types'
import {
  buildSrt,
  buildVtt,
  formatClock,
  formatPreciseClock,
  triggerDownload,
} from '@/utils/formatters'

const PLAYBACK_RATES = [1, 1.25, 1.5, 2] as const
const MIC_BAR_COUNT = 56

function SawtMark() {
  return (
    <svg
      width="32"
      height="32"
      viewBox="0 0 36 36"
      fill="none"
      aria-hidden="true"
      className="shrink-0"
    >
      <rect width="36" height="36" rx="10" fill="#C44D23" />
      <path
        d="M9.5 18v-2.2m4.25 6.4V13.8M18 25.5V10.5m4.25 11.7V13.8m4.25 4.4v-2.4"
        stroke="#FFFDF9"
        strokeWidth="2.5"
        strokeLinecap="round"
      />
    </svg>
  )
}

export default function App() {
  // Persisted UI preferences
  const [uiLang, setUiLang] = useState<UiLang>(
    () => (localStorage.getItem('sawt_ui_lang') === 'en' ? 'en' : 'ar'),
  )
  const [theme, setTheme] = useState<ThemeMode>(
    () => (localStorage.getItem('sawt_theme') === 'dark' ? 'dark' : 'light'),
  )
  const [remoteApiUrl, setRemoteApiUrl] = useState<string>(
    () => localStorage.getItem('sawt_remote_api') || '',
  )

  // Studio settings
  const [selectedModel, setSelectedModel] = useState<'nano' | 'full'>('nano')
  const [language, setLanguage] = useState<string>('auto')
  const [mode, setMode] = useState<'verbatim' | 'clean'>('verbatim')
  const [wordTimestamps, setWordTimestamps] = useState<boolean>(true)
  const [engine, setEngine] = useState<'transformers' | 'gguf'>('transformers')
  const [ggufUrl, setGgufUrl] = useState<string>('http://127.0.0.1:8080')
  const [activeView, setActiveView] = useState<TranscriptView>('interactive')
  const [ggufOpen, setGgufOpen] = useState<boolean>(false)

  // Backend & Jobs state
  const [backendConnected, setBackendConnected] = useState<boolean>(false)
  const [systemInfo, setSystemInfo] = useState<SystemInfo>(FALLBACK_SYSTEM_INFO)
  const [jobs, setJobs] = useState<TranscriptionJob[]>([DEMO_SAUDI_JOB])
  const [activeJobId, setActiveJobId] = useState<string>(DEMO_SAUDI_JOB.id)

  // Workspace search & edit state
  const [searchQuery, setSearchQuery] = useState<string>('')
  const [editedTextByJob, setEditedTextByJob] = useState<Record<string, string>>({})
  const [isDragging, setIsDragging] = useState<boolean>(false)

  // Audio playback state
  const audioRef = useRef<HTMLAudioElement | null>(null)
  const fileInputRef = useRef<HTMLInputElement | null>(null)
  const [isPlaying, setIsPlaying] = useState<boolean>(false)
  const [currentTime, setCurrentTime] = useState<number>(0)
  const [duration, setDuration] = useState<number>(DEMO_SAUDI_JOB.result?.duration_sec ?? 7.6)
  const [rateIndex, setRateIndex] = useState<number>(0)

  // Live microphone state
  const [isRecording, setIsRecording] = useState<boolean>(false)
  const [recElapsed, setRecElapsed] = useState<number>(0)
  const [micLevels, setMicLevels] = useState<number[]>([])
  const recorderRef = useRef<MediaRecorder | null>(null)
  const recStreamRef = useRef<MediaStream | null>(null)
  const recChunksRef = useRef<Blob[]>([])
  const recAudioCtxRef = useRef<AudioContext | null>(null)
  const recRafRef = useRef<number>(0)
  const recTimerRef = useRef<number>(0)

  const apiBase = useMemo(() => remoteApiUrl.trim().replace(/\/+$/, ''), [remoteApiUrl])
  const apiUrl = useCallback((path: string) => `${apiBase}${path}`, [apiBase])

  // Sync HTML lang/dir & Tailwind v4 dark class
  useEffect(() => {
    document.documentElement.lang = uiLang
    document.documentElement.dir = uiLang === 'ar' ? 'rtl' : 'ltr'
    localStorage.setItem('sawt_ui_lang', uiLang)
  }, [uiLang])

  useEffect(() => {
    document.documentElement.classList.toggle('dark', theme === 'dark')
    document.documentElement.setAttribute('data-theme', theme)
    localStorage.setItem('sawt_theme', theme)
    const raf = requestAnimationFrame(() => {
      window.dispatchEvent(new Event('resize'))
    })
    return () => cancelAnimationFrame(raf)
  }, [theme])

  const activeJob = useMemo(
    () => jobs.find((j) => j.id === activeJobId) ?? jobs[0] ?? null,
    [jobs, activeJobId],
  )

  const activeAudioSrc = useMemo(() => {
    if (!activeJob) return ''
    if (activeJob.isDemo) return activeJob.demoAudioUrl || './sample/saudi_podcast_sample.wav'
    if (backendConnected) return apiUrl(`/api/jobs/${activeJob.id}/audio`)
    return ''
  }, [activeJob, backendConnected, apiUrl])

  const currentPlainText = useMemo(() => {
    if (!activeJob) return ''
    if (activeJob.id in editedTextByJob) return editedTextByJob[activeJob.id]
    return activeJob.result?.text ?? ''
  }, [activeJob, editedTextByJob])

  // Fetch backend status & jobs
  const fetchSystemAndJobs = useCallback(
    async (silent = true) => {
      try {
        const res = await fetch(apiUrl('/api/system'), { cache: 'no-store' })
        if (!res.ok) throw new Error(`HTTP ${res.status}`)
        const sys: SystemInfo = await res.json()
        setSystemInfo(sys)
        setBackendConnected(true)

        if (sys.engine.loaded_model === 'full' || sys.engine.loaded_model === 'nano') {
          setSelectedModel(sys.engine.loaded_model)
        } else if (sys.hardware.recommended_model) {
          setSelectedModel(sys.hardware.recommended_model)
        }

        const jobsRes = await fetch(apiUrl('/api/jobs'), { cache: 'no-store' })
        if (jobsRes.ok) {
          const remoteJobs: TranscriptionJob[] = await jobsRes.json()
          if (remoteJobs.length > 0) {
            setJobs(remoteJobs)
            setActiveJobId((prev) =>
              remoteJobs.some((j) => j.id === prev) ? prev : remoteJobs[0].id,
            )
          } else {
            // Keep interactive Saudi sample visible on fresh launch so the studio starts inside the task
            setJobs([DEMO_SAUDI_JOB])
            setActiveJobId(DEMO_SAUDI_JOB.id)
          }
        }
        if (!silent) toast.success(tr(uiLang, 'connectedApi'))
      } catch {
        setBackendConnected(false)
        setSystemInfo(FALLBACK_SYSTEM_INFO)
        if (!silent) toast.info(tr(uiLang, 'disconnectedApi'))
      }
    },
    [apiUrl, uiLang],
  )

  useEffect(() => {
    void fetchSystemAndJobs(true)
  }, [fetchSystemAndJobs])

  // Poll active jobs whenever any backend job is queued/running
  const hasRunningJobs = useMemo(
    () =>
      backendConnected &&
      jobs.some((j) => !j.isDemo && (j.status === 'queued' || j.status === 'running')),
    [backendConnected, jobs],
  )

  useEffect(() => {
    if (!hasRunningJobs) return
    const timer = window.setInterval(async () => {
      try {
        const jobsRes = await fetch(apiUrl('/api/jobs'), { cache: 'no-store' })
        if (!jobsRes.ok) return
        const remoteJobs: TranscriptionJob[] = await jobsRes.json()
        if (remoteJobs.length > 0) {
          setJobs(remoteJobs)
        }
      } catch {
        // transient network hiccup
      }
    }, 900)
    return () => window.clearInterval(timer)
  }, [hasRunningJobs, apiUrl])

  // Sync audio element when active job changes
  useEffect(() => {
    const audio = audioRef.current
    if (!audio) return
    audio.pause()
    setIsPlaying(false)
    setCurrentTime(0)
    setDuration(activeJob?.result?.duration_sec ?? activeJob?.duration_sec ?? 7.6)
    if (activeAudioSrc) {
      audio.src = activeAudioSrc
      audio.playbackRate = PLAYBACK_RATES[rateIndex]
      audio.load()
    }
  }, [activeAudioSrc, activeJob?.id])

  // Smooth 60fps time tracking while playing so 10ms word highlight stays tight
  useEffect(() => {
    if (!isPlaying) return
    let raf = 0
    const tick = () => {
      const audio = audioRef.current
      if (audio) {
        setCurrentTime(audio.currentTime)
        if (Number.isFinite(audio.duration) && audio.duration > 0) {
          setDuration(audio.duration)
        }
      }
      raf = requestAnimationFrame(tick)
    }
    raf = requestAnimationFrame(tick)
    return () => cancelAnimationFrame(raf)
  }, [isPlaying])

  const togglePlay = () => {
    const audio = audioRef.current
    if (!audio || !activeAudioSrc) return
    if (audio.paused) {
      audio.playbackRate = PLAYBACK_RATES[rateIndex]
      void audio.play().catch(() => {})
    } else {
      audio.pause()
    }
  }

  const seekTo = (sec: number) => {
    const audio = audioRef.current
    const clamped = Math.max(0, Math.min(duration || 0, sec))
    setCurrentTime(clamped)
    if (audio && activeAudioSrc) {
      audio.currentTime = clamped
      if (audio.paused) {
        void audio.play().catch(() => {})
      }
    }
  }

  const skipBy = (delta: number) => {
    const audio = audioRef.current
    const target = Math.max(0, Math.min(duration || 0, (audio?.currentTime ?? currentTime) + delta))
    setCurrentTime(target)
    if (audio && activeAudioSrc) {
      audio.currentTime = target
    }
  }

  const cyclePlaybackRate = () => {
    const nextIdx = (rateIndex + 1) % PLAYBACK_RATES.length
    setRateIndex(nextIdx)
    if (audioRef.current) {
      audioRef.current.playbackRate = PLAYBACK_RATES[nextIdx]
    }
  }

  // Upload & transcribe files
  const submitFiles = useCallback(
    async (files: FileList | File[]) => {
      const list = Array.from(files)
      if (!list.length) return

      if (!backendConnected) {
        toast.info(tr(uiLang, 'demoBanner'))
        setGgufOpen(true)
        return
      }

      for (const file of list) {
        const form = new FormData()
        form.append('file', file)
        form.append('model', selectedModel)
        form.append('language', language)
        form.append('mode', mode)
        form.append('word_timestamps', String(wordTimestamps))
        form.append('engine', engine)
        form.append('gguf_url', ggufUrl)

        try {
          const res = await fetch(apiUrl('/api/transcribe'), {
            method: 'POST',
            body: form,
          })
          if (!res.ok) throw new Error(`HTTP ${res.status}`)
          const created: { id: string } = await res.json()
          const jobsRes = await fetch(apiUrl('/api/jobs'), { cache: 'no-store' })
          if (jobsRes.ok) {
            const remoteJobs: TranscriptionJob[] = await jobsRes.json()
            setJobs(remoteJobs)
            setActiveJobId(created.id)
          }
        } catch {
          toast.error(tr(uiLang, 'failed'))
        }
      }
    },
    [backendConnected, selectedModel, language, mode, wordTimestamps, engine, ggufUrl, apiUrl, uiLang],
  )

  const handleTrySample = async () => {
    if (!backendConnected) {
      setJobs((prev) =>
        prev.some((j) => j.id === DEMO_SAUDI_JOB.id) ? prev : [DEMO_SAUDI_JOB, ...prev],
      )
      setActiveJobId(DEMO_SAUDI_JOB.id)
      toast.success(tr(uiLang, 'sampleLoadedDemo'))
      return
    }
    try {
      const resp = await fetch('./sample/saudi_podcast_sample.wav')
      const blob = await resp.blob()
      const file = new File([blob], 'saudi_podcast_sample.wav', { type: 'audio/wav' })
      await submitFiles([file])
      toast.success(tr(uiLang, 'sampleStarted'))
    } catch {
      setJobs((prev) =>
        prev.some((j) => j.id === DEMO_SAUDI_JOB.id) ? prev : [DEMO_SAUDI_JOB, ...prev],
      )
      setActiveJobId(DEMO_SAUDI_JOB.id)
    }
  }

  // Real async promise for the single GlassActionButton on screen
  const handlePreloadModel = async () => {
    if (!backendConnected) {
      await new Promise((r) => setTimeout(r, 450))
      toast.info(tr(uiLang, 'demoBanner'))
      return
    }
    const form = new FormData()
    form.append('model', selectedModel)
    const res = await fetch(apiUrl('/api/models/load'), { method: 'POST', body: form })
    if (!res.ok) throw new Error(`HTTP ${res.status}`)

    // Poll until model reports ready or error
    for (let attempt = 0; attempt < 180; attempt++) {
      await new Promise((r) => setTimeout(r, 1000))
      const sysRes = await fetch(apiUrl('/api/system'), { cache: 'no-store' })
      if (!sysRes.ok) continue
      const sys: SystemInfo = await sysRes.json()
      setSystemInfo(sys)
      if (sys.engine.loaded_model === selectedModel || sys.model_load_state.status === 'ready') {
        toast.success(tr(uiLang, 'preloadDone'))
        return
      }
      if (sys.model_load_state.status === 'error') {
        throw new Error(sys.model_load_state.error || 'Model load error')
      }
    }
  }

  // Live microphone recording with Web Audio analyser feeding the SVG wave backdrop
  const stopRecording = () => {
    if (recorderRef.current && recorderRef.current.state !== 'inactive') {
      recorderRef.current.stop()
    }
    if (recRafRef.current) cancelAnimationFrame(recRafRef.current)
    if (recTimerRef.current) clearInterval(recTimerRef.current)
    recStreamRef.current?.getTracks().forEach((track) => track.stop())
    recStreamRef.current = null
    void recAudioCtxRef.current?.close().catch(() => {})
    recAudioCtxRef.current = null
    setIsRecording(false)
    setMicLevels([])
  }

  const toggleRecording = async () => {
    if (isRecording) {
      stopRecording()
      return
    }
    try {
      const stream = await navigator.mediaDevices.getUserMedia({ audio: true })
      recStreamRef.current = stream
      recChunksRef.current = []

      const audioCtx = new AudioContext()
      recAudioCtxRef.current = audioCtx
      const source = audioCtx.createMediaStreamSource(stream)
      const analyser = audioCtx.createAnalyser()
      analyser.fftSize = 128
      source.connect(analyser)
      const dataArray = new Uint8Array(analyser.frequencyBinCount)

      const drawMic = () => {
        analyser.getByteFrequencyData(dataArray)
        const bars: number[] = []
        for (let i = 0; i < MIC_BAR_COUNT; i++) {
          const bin = Math.floor((i / MIC_BAR_COUNT) * dataArray.length)
          bars.push(0.14 + (dataArray[bin] / 255) * 0.86)
        }
        setMicLevels(bars)
        recRafRef.current = requestAnimationFrame(drawMic)
      }
      recRafRef.current = requestAnimationFrame(drawMic)

      const recorder = new MediaRecorder(stream)
      recorderRef.current = recorder
      recorder.ondataavailable = (ev) => {
        if (ev.data.size > 0) recChunksRef.current.push(ev.data)
      }
      recorder.onstop = () => {
        const blob = new Blob(recChunksRef.current, { type: recorder.mimeType || 'audio/webm' })
        const ext = blob.type.includes('ogg') ? 'ogg' : 'webm'
        const file = new File([blob], `mic_${Date.now()}.${ext}`, { type: blob.type })
        void submitFiles([file])
      }
      recorder.start()
      setIsRecording(true)
      setRecElapsed(0)
      const started = Date.now()
      recTimerRef.current = window.setInterval(() => {
        setRecElapsed(Math.floor((Date.now() - started) / 1000))
      }, 250)
    } catch {
      toast.error(tr(uiLang, 'micError'))
    }
  }

  const handleCopyText = async () => {
    if (!currentPlainText) return
    try {
      await navigator.clipboard.writeText(currentPlainText)
      toast.success(tr(uiLang, 'copied'))
    } catch {
      toast.error(tr(uiLang, 'failed'))
    }
  }

  const handleExport = (fmt: 'txt' | 'srt' | 'vtt' | 'json') => {
    if (!activeJob?.result) return
    const stem = activeJob.filename.replace(/\.[^.]+$/, '') || 'transcript'
    const resObj =
      currentPlainText !== activeJob.result.text
        ? { ...activeJob.result, text: currentPlainText }
        : activeJob.result

    if (fmt === 'txt') {
      triggerDownload(resObj.text + '\n', `${stem}.txt`, 'text/plain;charset=utf-8')
    } else if (fmt === 'srt') {
      triggerDownload(buildSrt(resObj), `${stem}.srt`, 'application/x-subrip;charset=utf-8')
    } else if (fmt === 'vtt') {
      triggerDownload(buildVtt(resObj), `${stem}.vtt`, 'text/vtt;charset=utf-8')
    } else {
      triggerDownload(
        JSON.stringify(resObj, null, 2),
        `${stem}.json`,
        'application/json;charset=utf-8',
      )
    }
    toast.success(`${tr(uiLang, 'downloaded')} (${stem}.${fmt})`)
  }

  const handleDeleteJob = async (job: TranscriptionJob) => {
    if (backendConnected && !job.isDemo) {
      await fetch(apiUrl(`/api/jobs/${job.id}`), { method: 'DELETE' }).catch(() => {})
    }
    setJobs((prev) => {
      const next = prev.filter((item) => item.id !== job.id)
      if (activeJobId === job.id) {
        setActiveJobId(next[0]?.id ?? '')
      }
      return next
    })
  }

  const handleDrop = (e: DragEvent<HTMLDivElement>) => {
    e.preventDefault()
    setIsDragging(false)
    if (e.dataTransfer.files?.length) {
      void submitFiles(e.dataTransfer.files)
    }
  }

  const handleSaveSettings = (next: {
    engine: 'transformers' | 'gguf'
    ggufUrl: string
    remoteApiUrl: string
  }) => {
    setEngine(next.engine)
    setGgufUrl(next.ggufUrl)
    setRemoteApiUrl(next.remoteApiUrl)
    localStorage.setItem('sawt_remote_api', next.remoteApiUrl)
    toast.success(tr(uiLang, 'settingsSaved'))
    if (next.remoteApiUrl !== remoteApiUrl) {
      setTimeout(() => void fetchSystemAndJobs(false), 120)
    }
  }

  const activeModelSpec = systemInfo.models[selectedModel]
  const isSelectedModelLoaded =
    backendConnected && systemInfo.engine.loaded_model === selectedModel
  const progressRatio = duration > 0 ? Math.min(1, Math.max(0, currentTime / duration)) : 0

  const languageOptions = useMemo(
    () =>
      systemInfo.languages.map((item) => ({
        value: item.code,
        label: uiLang === 'ar' ? item.label_ar : item.label_en,
      })),
    [systemInfo.languages, uiLang],
  )

  return (
    <GlassSurfaceProvider key={theme} surface="hybrid">
      <div className="sawt-canvas-bg grid min-h-dvh grid-rows-[auto_minmax(0,1fr)] overflow-x-clip lg:h-dvh lg:overflow-hidden">
        {/* Hidden audio player & file picker */}
        <audio
          ref={audioRef}
          onPlay={() => setIsPlaying(true)}
          onPause={() => setIsPlaying(false)}
          onEnded={() => setIsPlaying(false)}
          onLoadedMetadata={(e) => {
            const d = e.currentTarget.duration
            if (Number.isFinite(d) && d > 0) setDuration(d)
          }}
        />
        <input
          ref={fileInputRef}
          type="file"
          multiple
          accept="audio/*,video/*"
          className="hidden"
          onChange={(e) => {
            if (e.target.files?.length) {
              void submitFiles(e.target.files)
              e.target.value = ''
            }
          }}
        />

        {/* Top Bar — 40px (md) glass controls row over atmospheric backdrop */}
        <header className="flex flex-wrap items-center justify-between gap-2 px-3 py-2.5 sm:px-5 lg:h-16 lg:flex-nowrap">
          <div className="flex items-center gap-3">
            <SawtMark />
            <div className="flex flex-col leading-tight">
              <div className="flex items-center gap-2">
                <span className="text-[15px] font-bold tracking-tight">
                  {tr(uiLang, 'brandTitle')}
                </span>
                <span className="inline-flex items-center gap-1.5 rounded-full border border-[var(--border-hairline)] bg-[var(--surface-panel)] px-2 py-0.5 text-[11px] font-medium text-[var(--ink-secondary)]">
                  <span
                    className={`h-1.5 w-1.5 rounded-full ${
                      backendConnected ? 'bg-[#16795A]' : 'bg-[#C44D23]'
                    }`}
                  />
                  {backendConnected ? tr(uiLang, 'localStatus') : tr(uiLang, 'demoStatus')}
                </span>
              </div>
              <span className="text-[11.5px] text-[var(--ink-secondary)]">
                {tr(uiLang, 'brandSub')}
              </span>
            </div>
          </div>

          {/* Center main screen control (desktop) */}
          <div className="hidden md:block">
            <GlassTabs
              aria-label="Transcript view"
              size="md"
              value={activeView}
              onValueChange={(v) => setActiveView(v as TranscriptView)}
              options={[
                { value: 'interactive', label: tr(uiLang, 'tabInteractive') },
                { value: 'plain', label: tr(uiLang, 'tabPlain') },
                { value: 'subtitles', label: tr(uiLang, 'tabSubtitles') },
              ]}
            />
          </div>

          {/* Trailing actions — 8px gap between group and export menu */}
          <div className="flex items-center gap-2">
            <GlassButtonGroup size="md" aria-label="Studio preferences">
              <GlassButtonGroupItem
                aria-label={tr(uiLang, 'langUiAria')}
                onClick={() => setUiLang((l) => (l === 'ar' ? 'en' : 'ar'))}
              >
                <span className="px-0.5 text-xs font-semibold">
                  {uiLang === 'ar' ? 'EN' : 'عربي'}
                </span>
              </GlassButtonGroupItem>
              <GlassButtonGroupSeparator />
              <GlassButtonGroupItem
                aria-label={tr(uiLang, 'themeAria')}
                onClick={() => setTheme((t) => (t === 'dark' ? 'light' : 'dark'))}
              >
                <HugeiconsIcon icon={theme === 'dark' ? Sun01Icon : Moon02Icon} />
              </GlassButtonGroupItem>
              <GlassButtonGroupSeparator />
              <GlassButtonGroupItem
                aria-label={tr(uiLang, 'ggufBtn')}
                onClick={() => setGgufOpen(true)}
              >
                <HugeiconsIcon icon={SlidersHorizontalIcon} />
              </GlassButtonGroupItem>
            </GlassButtonGroup>

            <GlassDropdownMenu>
              <GlassDropdownMenuTrigger disabled={!activeJob?.result}>
                <HugeiconsIcon icon={Download01Icon} />
                <span>{tr(uiLang, 'exportBtn')}</span>
              </GlassDropdownMenuTrigger>
              <GlassDropdownMenuContent align="end">
                <GlassDropdownMenuItem onSelect={() => handleExport('srt')}>
                  {tr(uiLang, 'exportSrt')}
                </GlassDropdownMenuItem>
                <GlassDropdownMenuItem onSelect={() => handleExport('vtt')}>
                  {tr(uiLang, 'exportVtt')}
                </GlassDropdownMenuItem>
                <GlassDropdownMenuItem onSelect={() => handleExport('txt')}>
                  {tr(uiLang, 'exportTxt')}
                </GlassDropdownMenuItem>
                <GlassDropdownMenuItem onSelect={() => handleExport('json')}>
                  {tr(uiLang, 'exportJson')}
                </GlassDropdownMenuItem>
                <GlassDropdownMenuSeparator />
                <GlassDropdownMenuItem onSelect={() => void handleCopyText()}>
                  <HugeiconsIcon icon={Copy01Icon} />
                  <span>{tr(uiLang, 'copyAll')}</span>
                </GlassDropdownMenuItem>
              </GlassDropdownMenuContent>
            </GlassDropdownMenu>
          </div>
        </header>

        {/* Main Studio Shell — full-height columns with internal scroll on desktop, stacked on mobile */}
        <main className="grid min-h-0 grid-cols-1 gap-3 px-3 pb-3 sm:px-5 sm:pb-5 lg:grid-cols-[332px_minmax(0,1fr)]">
          {/* Plain Studio Sidebar Panel (NOT GlassCard — glass stays on controls) */}
          <aside className="sawt-panel sawt-scroll flex min-h-0 flex-col gap-5 overflow-x-clip overflow-y-auto rounded-3xl p-4">
            {/* Model Tier Section */}
            <div className="flex flex-col gap-3">
              <div className="flex items-center justify-between gap-2">
                <span className="text-xs font-semibold text-[var(--ink-secondary)]">
                  {tr(uiLang, 'modelSection')}
                </span>
                <span dir="ltr" className="sawt-mono text-[11px] text-[var(--ink-muted)]">
                  {systemInfo.hardware.device.toUpperCase()} · {systemInfo.hardware.ram_gb} GB
                </span>
              </div>

              <div className="flex w-full justify-center">
                <GlassTabs
                  aria-label={tr(uiLang, 'modelSection')}
                  size="md"
                  value={selectedModel}
                  onValueChange={(v) => setSelectedModel(v === 'full' ? 'full' : 'nano')}
                  options={[
                    { value: 'nano', label: tr(uiLang, 'nanoShort') },
                    { value: 'full', label: tr(uiLang, 'fullShort') },
                  ]}
                />
              </div>

              <div className="rounded-2xl border border-[var(--border-hairline)] bg-[var(--surface-subtle)] p-3 text-xs leading-relaxed">
                <p className="text-[var(--ink-primary)]">
                  {selectedModel === 'nano' ? tr(uiLang, 'nanoDesc') : tr(uiLang, 'fullDesc')}
                </p>
                {activeModelSpec && (
                  <div className="mt-2 flex flex-wrap items-center justify-between gap-2 border-t border-[var(--border-hairline)] pt-2 text-[11px] text-[var(--ink-secondary)]">
                    <span dir="ltr" className="sawt-mono">
                      HF {activeModelSpec.size_hf_gb} GB · GGUF {activeModelSpec.gguf_q4_mb} MB
                    </span>
                    <span
                      className={`font-semibold ${
                        isSelectedModelLoaded
                          ? 'text-[#16795A] dark:text-[#4AD1A3]'
                          : 'text-[var(--ink-muted)]'
                      }`}
                    >
                      {isSelectedModelLoaded
                        ? tr(uiLang, 'statusLoaded')
                        : activeModelSpec.cached
                          ? tr(uiLang, 'statusCached')
                          : tr(uiLang, 'statusCloud')}
                    </span>
                  </div>
                )}
              </div>

              {/* Single GlassActionButton on the screen — wrapped LTR so trailing droplet never overlaps RTL label */}
              <div dir="ltr" className="flex w-full justify-center">
                <GlassActionButton
                  size="md"
                  material="tinted"
                  className="bg-[#1C1917] text-white dark:bg-[#C44D23] dark:text-white"
                  pendingLabel={tr(uiLang, 'preloadPending')}
                  successLabel={tr(uiLang, 'preloadDone')}
                  resetKey={selectedModel}
                  onAction={handlePreloadModel}
                >
                  <span dir={uiLang === 'ar' ? 'rtl' : 'ltr'}>{tr(uiLang, 'preloadBtn')}</span>
                </GlassActionButton>
              </div>
            </div>

            <div className="h-px bg-[var(--border-hairline)]" />

            {/* Transcription Settings */}
            <div className="flex flex-col gap-3.5">
              <span className="text-xs font-semibold text-[var(--ink-secondary)]">
                {tr(uiLang, 'settingsSection')}
              </span>

              {/* 48px GlassSelect on its own dedicated row */}
              <GlassSelect
                label={tr(uiLang, 'langLabel')}
                value={language}
                onValueChange={(v) => setLanguage(v || 'auto')}
                options={languageOptions}
                className="w-full"
              />

              <div className="flex items-center justify-between gap-3">
                <span className="text-xs font-medium text-[var(--ink-secondary)]">
                  {tr(uiLang, 'modeLabel')}
                </span>
                <GlassTabs
                  aria-label={tr(uiLang, 'modeLabel')}
                  size="md"
                  value={mode}
                  onValueChange={(v) => setMode(v === 'clean' ? 'clean' : 'verbatim')}
                  options={[
                    { value: 'verbatim', label: tr(uiLang, 'modeVerbatim') },
                    { value: 'clean', label: tr(uiLang, 'modeClean') },
                  ]}
                />
              </div>

              <div className="flex items-center justify-between gap-3 rounded-2xl border border-[var(--border-hairline)] bg-[var(--surface-subtle)] px-3.5 py-2.5">
                <span className="text-xs font-medium">{tr(uiLang, 'tsLabel')}</span>
                <div dir="ltr" className="shrink-0">
                  <Switch
                    checked={wordTimestamps}
                    onChange={setWordTimestamps}
                    label=""
                    size="sm"
                    color="#16795A"
                    theme={theme}
                  />
                </div>
              </div>
            </div>

            <div className="h-px bg-[var(--border-hairline)]" />

            {/* Session Queue */}
            <div className="flex min-h-0 flex-1 flex-col gap-2.5">
              <div className="flex items-center justify-between gap-2">
                <span className="text-xs font-semibold text-[var(--ink-secondary)]">
                  {tr(uiLang, 'queueSection')}
                </span>
                <GlassButton
                  size="sm"
                  material="tinted"
                  className="bg-[#16795A]/12 text-[#16795A] dark:bg-[#2EA880]/18 dark:text-[#6EE2BB]"
                  icon={<HugeiconsIcon icon={SparklesIcon} />}
                  iconPosition="start"
                  onClick={() => void handleTrySample()}
                >
                  {tr(uiLang, 'trySample')}
                </GlassButton>
              </div>

              <div className="flex flex-col gap-1.5">
                {jobs.length === 0 ? (
                  <p className="py-4 text-center text-xs text-[var(--ink-muted)]">
                    {tr(uiLang, 'queueEmpty')}
                  </p>
                ) : (
                  jobs.map((job) => {
                    const selected = job.id === activeJob?.id
                    return (
                      <div
                        key={job.id}
                        className={`group flex items-center justify-between gap-2 rounded-2xl border px-3 py-2.5 transition-colors ${
                          selected
                            ? 'border-[#C44D23]/45 bg-[#C44D23]/10'
                            : 'border-[var(--border-hairline)] bg-[var(--surface-subtle)] hover:border-[var(--border-strong)]'
                        }`}
                      >
                        <button
                          type="button"
                          onClick={() => setActiveJobId(job.id)}
                          className="flex min-w-0 flex-1 cursor-pointer items-center gap-2.5 text-start"
                        >
                          <span className="flex h-8 w-8 shrink-0 items-center justify-center rounded-xl bg-black/6 text-[var(--ink-secondary)] dark:bg-white/8">
                            <HugeiconsIcon icon={FileAudioIcon} size={16} />
                          </span>
                          <div className="min-w-0 flex-1">
                            <p className="truncate text-xs font-semibold">{job.filename}</p>
                            <p dir="ltr" className="sawt-mono mt-0.5 text-[11px] text-[var(--ink-secondary)]">
                              {job.status === 'completed' && job.result
                                ? `${job.result.duration_sec.toFixed(1)}s · ${job.result.rtfx.toFixed(1)}x`
                                : uiLang === 'ar'
                                  ? job.stage_ar
                                  : job.stage_en}
                            </p>
                          </div>
                        </button>
                        <button
                          type="button"
                          aria-label={tr(uiLang, 'deleteJob')}
                          onClick={() => void handleDeleteJob(job)}
                          className="flex h-7 w-7 shrink-0 cursor-pointer items-center justify-center rounded-lg text-[var(--ink-muted)] opacity-60 transition hover:bg-red-500/12 hover:text-red-600 hover:opacity-100"
                        >
                          <HugeiconsIcon icon={Delete02Icon} size={14} />
                        </button>
                      </div>
                    )
                  })
                )}
              </div>

              {!backendConnected && (
                <a
                  href="https://github.com/aziz-506/sawt-studio"
                  target="_blank"
                  rel="noreferrer"
                  className="mt-auto rounded-2xl border border-[var(--border-hairline)] bg-[var(--surface-subtle)] p-3 text-xs leading-relaxed text-[var(--ink-secondary)] transition hover:border-[#C44D23]/40"
                >
                  <span className="font-semibold text-[var(--ink-primary)]">
                    {tr(uiLang, 'downloadRepo')} →
                  </span>
                  <span dir="ltr" className="mt-0.5 block opacity-85">
                    github.com/aziz-506/sawt-studio
                  </span>
                </a>
              )}
            </div>
          </aside>

          {/* Primary Studio Stage + Interactive Transcript Column */}
          <div
            onDragOver={(e) => {
              e.preventDefault()
              setIsDragging(true)
            }}
            onDragLeave={() => setIsDragging(false)}
            onDrop={handleDrop}
            className="grid min-h-0 grid-rows-[auto_minmax(0,1fr)] gap-3"
          >
            {/* Mobile view switcher (<md) */}
            <div className="flex justify-center md:hidden">
              <GlassTabs
                aria-label="Transcript view"
                size="md"
                value={activeView}
                onValueChange={(v) => setActiveView(v as TranscriptView)}
                options={[
                  { value: 'interactive', label: tr(uiLang, 'tabInteractive') },
                  { value: 'plain', label: tr(uiLang, 'tabPlain') },
                  { value: 'subtitles', label: tr(uiLang, 'tabSubtitles') },
                ]}
              />
            </div>

            {/* Atmospheric Acoustic Stage with floating WebGL2 Liquid GlassCard */}
            <div
              className={`sawt-stage-field relative overflow-hidden rounded-[26px] border p-4 transition-colors sm:p-5 ${
                isDragging
                  ? 'border-[#C44D23] ring-2 ring-[#C44D23]/40'
                  : 'border-[var(--border-hairline)]'
              }`}
            >
              <AcousticWaveBackdrop
                progress={progressRatio}
                isPlaying={isPlaying}
                isRecording={isRecording}
                micLevels={micLevels}
                theme={theme}
              />

              <GlassCard
                live={isPlaying || isRecording}
                surface="liquid"
                blur={3}
                className="relative z-10 flex w-full flex-col gap-3 rounded-[22px] px-4 py-3.5 sm:px-5"
              >
                {/* 40px (md) Audio Transport + Capture Row */}
                <div className="flex flex-wrap items-center justify-between gap-2">
                  <div dir="ltr" className="flex items-center gap-2">
                    <GlassButtonGroup size="md" aria-label="Audio transport">
                      <GlassButtonGroupItem
                        aria-label={tr(uiLang, 'back5Aria')}
                        disabled={!activeAudioSrc}
                        onClick={() => skipBy(-5)}
                      >
                        <HugeiconsIcon icon={GoBackward10SecIcon} />
                      </GlassButtonGroupItem>
                      <GlassButtonGroupItem
                        aria-label={tr(uiLang, 'playAria')}
                        disabled={!activeAudioSrc}
                        onClick={togglePlay}
                      >
                        <HugeiconsIcon icon={isPlaying ? PauseIcon : PlayIcon} />
                      </GlassButtonGroupItem>
                      <GlassButtonGroupItem
                        aria-label={tr(uiLang, 'fwd5Aria')}
                        disabled={!activeAudioSrc}
                        onClick={() => skipBy(5)}
                      >
                        <HugeiconsIcon icon={GoForward10SecIcon} />
                      </GlassButtonGroupItem>
                      <GlassButtonGroupSeparator />
                      <GlassButtonGroupItem
                        aria-label={tr(uiLang, 'speedAria')}
                        onClick={cyclePlaybackRate}
                      >
                        <span className="sawt-mono px-1 text-xs font-semibold">
                          {PLAYBACK_RATES[rateIndex]}x
                        </span>
                      </GlassButtonGroupItem>
                    </GlassButtonGroup>
                  </div>

                  {/* Separate GlassButtons kept 8px apart (gap-2) */}
                  <div className="flex items-center gap-2">
                    <GlassButton
                      size="md"
                      icon={<HugeiconsIcon icon={Upload02Icon} />}
                      iconPosition="start"
                      onClick={() => fileInputRef.current?.click()}
                    >
                      {tr(uiLang, 'uploadBtn')}
                    </GlassButton>
                    <GlassButton
                      size="md"
                      material={isRecording ? 'tinted' : 'clear'}
                      className={isRecording ? 'bg-[#C44D23] text-white' : ''}
                      icon={<HugeiconsIcon icon={isRecording ? StopIcon : Mic01Icon} />}
                      iconPosition="start"
                      onClick={() => void toggleRecording()}
                    >
                      {isRecording
                        ? `${tr(uiLang, 'stopRecordBtn')} · ${formatClock(recElapsed)}`
                        : tr(uiLang, 'recordBtn')}
                    </GlassButton>
                  </div>
                </div>

                {/* Scrubber Row — snug max-w-lg pairing timestamps directly against RangeSlider track */}
                <div
                  dir="ltr"
                  className="mx-auto flex w-full max-w-[560px] items-center gap-3 pt-0.5"
                >
                  <span className="sawt-mono w-12 shrink-0 text-xs font-medium opacity-85">
                    {formatPreciseClock(currentTime)}
                  </span>
                  <div className="flex min-w-0 flex-1 justify-center">
                    <RangeSlider
                      value={Math.round(currentTime * 100)}
                      onChange={(val) => {
                        const target = val / 100
                        setCurrentTime(target)
                        if (audioRef.current && activeAudioSrc) {
                          audioRef.current.currentTime = target
                        }
                      }}
                      min={0}
                      max={Math.max(100, Math.round((duration || 7.6) * 100))}
                      step={5}
                      label=""
                      showValue={false}
                      size="sm"
                      color="#C44D23"
                      theme={theme}
                    />
                  </div>
                  <span className="sawt-mono w-12 shrink-0 text-right text-xs font-medium opacity-75">
                    {formatPreciseClock(duration)}
                  </span>
                </div>
              </GlassCard>
            </div>

            {/* Interactive Transcript / Plain Editor / SRT Cue Timeline */}
            <TranscriptWorkspace
              uiLang={uiLang}
              activeView={activeView}
              job={activeJob}
              currentTime={currentTime}
              searchQuery={searchQuery}
              onSearchChange={setSearchQuery}
              editedPlainText={currentPlainText}
              onEditedPlainTextChange={(next) => {
                if (!activeJob) return
                setEditedTextByJob((prev) => ({ ...prev, [activeJob.id]: next }))
              }}
              onSeek={seekTo}
              onCopyText={() => void handleCopyText()}
              onTrySample={() => void handleTrySample()}
            />
          </div>
        </main>

        <GgufSettingsDialog
          open={ggufOpen}
          onOpenChange={setGgufOpen}
          uiLang={uiLang}
          engine={engine}
          ggufUrl={ggufUrl}
          remoteApiUrl={remoteApiUrl}
          selectedModel={activeModelSpec}
          onSave={handleSaveSettings}
        />

        <GlassToaster side="bottom" align="end" />
      </div>
    </GlassSurfaceProvider>
  )
}

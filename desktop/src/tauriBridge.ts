import { invoke } from '@tauri-apps/api/core'
import { listen, type UnlistenFn } from '@tauri-apps/api/event'
import type {
  AppConfig,
  AppSnapshot,
  DictionaryEntry,
  DownloadProgressPayload,
  HubTab,
  PillPayload,
  PillStatus,
  VoiceSnippet,
} from '@/types'

export const isTauriEnv = (): boolean =>
  typeof window !== 'undefined' && '__TAURI_INTERNALS__' in window

export const DEFAULT_CONFIG: AppConfig = {
  hotkey: 'Ctrl+Win',
  triggerMode: 'toggle',
  repasteHotkey: 'Ctrl+Shift+V',
  activeModel: 'nano-q4',
  language: 'auto',
  style: 'clean',
  autoPaste: true,
  restoreClipboard: true,
  saveAudioBackup: true,
  uiLang: 'ar',
  theme: 'dark',
  pillBlur: 55,
  pillOpacity: 62,
  pillRefraction: 65,
  pillScale: 'normal',
  pillStyle: 'auto',
  pillX: null,
  pillY: null,
  showFlowBarAlways: true,
  snoozeDurationMin: 15,
  snoozeUntilMs: 0,
  hideInScreenCapture: false,
  soundEnabled: true,
  dictionary: [
    { id: 'dict-1', spoken: 'كوهير', replacement: 'Cohere' },
    { id: 'dict-2', spoken: 'صوت فلو', replacement: 'Sawt Flow' },
  ],
  snippets: [
    { id: 'snip-1', trigger: 'إيميلي', expansion: 'hello@sawtstudio.dev' },
    {
      id: 'snip-2',
      trigger: 'تحية العمل',
      expansion: 'السلام عليكم، يعطيك العافية — مرفق التحديث الأخير.',
    },
  ],
}

function buildSeedSnapshot(): AppSnapshot {
  const now = Date.now()
  const yesterday = now - 26 * 3600 * 1000
  return {
    config: {
      ...DEFAULT_CONFIG,
      dictionary: DEFAULT_CONFIG.dictionary.map((d) => ({ ...d })),
      snippets: DEFAULT_CONFIG.snippets.map((s) => ({ ...s })),
    },
    runtimeReady: true,
    loadedModel: 'nano-q4',
    isRecording: false,
    isTranscribing: false,
    models: [
      {
        id: 'nano-q4',
        tier: 'mid',
        nameAr: 'Nano 450M · خفيف (Q4_K_M)',
        nameEn: 'Nano 450M · Fast (Q4_K_M)',
        descAr: 'مثالي للكمبيوترات المتوسطة واللابتوبات — 335 MB فقط وسرعة فائقة على المعالج (6.5x)',
        descEn: 'Ideal for mid-range PCs & laptops — only 335 MB and 6.5x real-time on CPU',
        filename: 'cohere-transcribe-2.0-nano-Q4_K_M.gguf',
        sizeMb: 335,
        url: 'https://huggingface.co/aziz506/sawt-transcribe-2.0-nano/resolve/main/gguf/cohere-transcribe-2.0-nano-Q4_K_M.gguf',
        downloaded: true,
        loaded: true,
        recommended: true,
      },
      {
        id: 'nano-q8',
        tier: 'mid',
        nameAr: 'Nano 450M · دقة عالية (Q8_0)',
        nameEn: 'Nano 450M · High Quality (Q8_0)',
        descAr: 'دقة مطابقة للأصل في حجم 528 MB — توازن ممتاز على CPU وكروت 4GB',
        descEn: 'Near-lossless Nano accuracy in 528 MB — crisp balance on CPU & 4GB GPUs',
        filename: 'cohere-transcribe-2.0-nano-Q8_0.gguf',
        sizeMb: 528,
        url: 'https://huggingface.co/aziz506/sawt-transcribe-2.0-nano/resolve/main/gguf/cohere-transcribe-2.0-nano-Q8_0.gguf',
        downloaded: false,
        loaded: false,
        recommended: false,
      },
      {
        id: 'full-q4',
        tier: 'power',
        nameAr: 'Full 2B · كمبيوتر قوي (Q4_K_M)',
        nameEn: 'Full 2B · Powerful PC (Q4_K_M)',
        descAr: 'أقوى دقة للهجة السعودية والضوضاء والتبديل عربي–إنجليزي بحجم 1.40 GB',
        descEn: 'Flagship 2B accuracy for Saudi Arabic, noisy rooms & code-switching (1.40 GB)',
        filename: 'cohere-transcribe-2.0-Q4_K_M.gguf',
        sizeMb: 1405,
        url: 'https://huggingface.co/aziz506/sawt-transcribe-2.0/resolve/main/gguf/cohere-transcribe-2.0-Q4_K_M.gguf',
        downloaded: false,
        loaded: false,
        recommended: false,
      },
      {
        id: 'full-q8',
        tier: 'power',
        nameAr: 'Full 2B · أقصى دقة (Q8_0)',
        nameEn: 'Full 2B · Maximum Quality (Q8_0)',
        descAr: 'أعلى دقة ممكنة لكروت الشاشة 8GB+ أو أجهزة Mac بذاكرة 16GB+',
        descEn: 'Maximum studio precision for 8GB+ GPUs or 16GB+ Apple Silicon Macs',
        filename: 'cohere-transcribe-2.0-Q8_0.gguf',
        sizeMb: 2352,
        url: 'https://huggingface.co/aziz506/sawt-transcribe-2.0/resolve/main/gguf/cohere-transcribe-2.0-Q8_0.gguf',
        downloaded: false,
        loaded: false,
        recommended: false,
      },
    ],
    history: [
      {
        id: 'demo-1',
        text: 'كان في الصالات اللي موجودة وجايبين معاهم أعتقد United States Sports Academy مدربين في كل أنواع الرياضة.',
        createdAt: new Date(now - 6 * 60_000).toISOString(),
        durationSec: 7.6,
        elapsedSec: 1.17,
        modelId: 'nano-q4',
        language: 'auto',
        style: 'clean',
        pasted: true,
        audioPath: 'recordings/saudi_podcast_sample.wav',
        words: [],
      },
      {
        id: 'demo-2',
        text: 'أرسل لي التقرير النهائي على Slack قبل اجتماع الساعة أربعة وإن شاء الله نراجعه مع الفريق.',
        createdAt: new Date(now - 42 * 60_000).toISOString(),
        durationSec: 5.1,
        elapsedSec: 0.78,
        modelId: 'nano-q4',
        language: 'auto',
        style: 'clean',
        pasted: true,
        audioPath: 'recordings/demo_slack.wav',
        words: [],
      },
      {
        id: 'demo-3',
        text: 'Please share the Cohere Transcribe benchmark results with the product team before Thursday morning.',
        createdAt: new Date(yesterday).toISOString(),
        durationSec: 6.4,
        elapsedSec: 0.94,
        modelId: 'nano-q4',
        language: 'auto',
        style: 'clean',
        pasted: true,
        audioPath: 'recordings/demo_benchmark.wav',
        words: [],
      },
    ],
  }
}

export const PREVIEW_SNAPSHOT: AppSnapshot = buildSeedSnapshot()

export const EMPTY_DESKTOP_SNAPSHOT: AppSnapshot = {
  config: {
    ...DEFAULT_CONFIG,
    dictionary: [],
    snippets: [],
  },
  runtimeReady: false,
  loadedModel: null,
  isRecording: false,
  isTranscribing: false,
  models: PREVIEW_SNAPSHOT.models.map((m) => ({ ...m, downloaded: false, loaded: false })),
  history: [],
}

export function pillFromConfig(
  cfg: AppConfig,
  status: PillStatus,
  overrides: Partial<PillPayload> = {},
): PillPayload {
  return {
    status,
    level: 0,
    elapsedSec: 0,
    text: '',
    error: null,
    entryId: null,
    uiLang: cfg.uiLang,
    theme: cfg.theme,
    hotkey: cfg.hotkey,
    pillBlur: cfg.pillBlur,
    pillOpacity: cfg.pillOpacity,
    pillRefraction: cfg.pillRefraction,
    pillScale: cfg.pillScale,
    pillStyle: cfg.pillStyle,
    soundEnabled: cfg.soundEnabled,
    showFlowBarAlways: cfg.showFlowBarAlways,
    snoozeUntilMs: cfg.snoozeUntilMs,
    ...overrides,
  }
}

// =========================================================================
// Client-side Post-Processor Mirror (used in standalone browser preview)
// =========================================================================

function escapeRegex(s: string): string {
  return s.replace(/[.*+?^${}()|[\]\\]/g, '\\$&')
}

export function applyPostProcessPreview(
  raw: string,
  style: 'clean' | 'verbatim',
  dictionary: DictionaryEntry[],
  snippets: VoiceSnippet[],
): string {
  let text = raw.trim()
  if (!text) return ''

  if (style === 'clean') {
    text = text
      .replace(/(^|[\s،,.;:!?؟])(اممم+|اهه+|ااه|أه|اه|umm+|um|uhh+|uh|erm|er|hmm+)(?=$|[\s،,.;:!?؟])/giu, '$1')
      .replace(/\s+([،,.;:!?؟])/g, '$1')
      .replace(/^[،,]\s*/, '')
      .replace(/[ \t]{2,}/g, ' ')
      .trim()
  }

  const dictSorted = [...dictionary]
    .filter((d) => d.spoken.trim().length > 0)
    .sort((a, b) => b.spoken.trim().length - a.spoken.trim().length)
  if (dictSorted.length > 0) {
    const pattern = new RegExp(
      `(?<![\\p{L}\\p{N}_])(${dictSorted.map((d) => escapeRegex(d.spoken.trim())).join('|')})(?![\\p{L}\\p{N}_])`,
      'giu',
    )
    const map = new Map(dictSorted.map((d) => [d.spoken.trim().toLowerCase(), d.replacement]))
    text = text.replace(pattern, (m) => map.get(m.toLowerCase()) ?? m)
  }

  const snipSorted = [...snippets]
    .filter((s) => s.trigger.trim().length > 0)
    .sort((a, b) => b.trigger.trim().length - a.trigger.trim().length)
  if (snipSorted.length > 0) {
    const bare = text.replace(/^[.,!?؟،؛:\s]+|[.,!?؟،؛:\s]+$/g, '').toLowerCase()
    const exact = snipSorted.find((s) => s.trigger.trim().toLowerCase() === bare)
    if (exact) return exact.expansion

    const pattern = new RegExp(
      `(?<![\\p{L}\\p{N}_])(${snipSorted.map((s) => escapeRegex(s.trigger.trim())).join('|')})(?![\\p{L}\\p{N}_])`,
      'giu',
    )
    const map = new Map(snipSorted.map((s) => [s.trigger.trim().toLowerCase(), s.expansion]))
    text = text.replace(pattern, (m) => map.get(m.toLowerCase()) ?? m)
  }

  return text
    .split('\n')
    .map((l) => l.replace(/[ \t]{2,}/g, ' ').trim())
    .join('\n')
    .trim()
}

// =========================================================================
// Reactive Browser Mock Store (localStorage + BroadcastChannel + storage)
// =========================================================================

const STORAGE_KEY = 'sawt_flow_desktop_mock_v1'
const CHANNEL_NAME = 'sawt-flow-mock'

type BroadcastMsg =
  | { type: 'state'; snap: AppSnapshot }
  | { type: 'pill'; pill: PillPayload }
  | { type: 'download'; progress: DownloadProgressPayload }
  | { type: 'open-tab'; tab: HubTab }

const stateListeners = new Set<(snap: AppSnapshot) => void>()
const pillListeners = new Set<(pill: PillPayload) => void>()
const dlListeners = new Set<(p: DownloadProgressPayload) => void>()
const tabListeners = new Set<(tab: HubTab) => void>()

let mockSnap: AppSnapshot | null = null
let mockPillStatus: PillStatus = 'idle'
let mockRecordTimer: number | null = null
let mockRecordStartMs = 0
let mockSnoozeInterval: number | null = null
let mockChannel: BroadcastChannel | null = null
let mockListenersBound = false

function sanitizeConfig(cfg: Partial<AppConfig> | undefined): AppConfig {
  const merged: AppConfig = {
    ...DEFAULT_CONFIG,
    ...(cfg ?? {}),
    dictionary: Array.isArray(cfg?.dictionary) ? cfg.dictionary : DEFAULT_CONFIG.dictionary,
    snippets: Array.isArray(cfg?.snippets) ? cfg.snippets : DEFAULT_CONFIG.snippets,
  }
  merged.pillBlur = Math.max(0, Math.min(100, Math.round(merged.pillBlur ?? 55)))
  merged.pillOpacity = Math.max(15, Math.min(95, Math.round(merged.pillOpacity ?? 62)))
  merged.pillRefraction = Math.max(0, Math.min(100, Math.round(merged.pillRefraction ?? 65)))
  if (!['compact', 'normal', 'large'].includes(merged.pillScale)) merged.pillScale = 'normal'
  if (!['auto', 'clear', 'obsidian', 'vermilion'].includes(merged.pillStyle)) merged.pillStyle = 'auto'
  if (!['light', 'dark', 'system'].includes(merged.theme)) merged.theme = 'dark'
  if (!['toggle', 'hold'].includes(merged.triggerMode)) merged.triggerMode = 'toggle'
  if (!['clean', 'verbatim'].includes(merged.style)) merged.style = 'clean'
  if (!['ar', 'en'].includes(merged.uiLang)) merged.uiLang = 'ar'
  merged.snoozeDurationMin =
    !merged.snoozeDurationMin || merged.snoozeDurationMin <= 0
      ? 15
      : Math.max(1, Math.min(1440, Math.round(merged.snoozeDurationMin)))
  return merged
}

function loadMockSnapshot(): AppSnapshot {
  if (mockSnap) return mockSnap
  const seed = buildSeedSnapshot()
  if (typeof window !== 'undefined') {
    try {
      const raw = window.localStorage.getItem(STORAGE_KEY)
      if (raw) {
        const parsed = JSON.parse(raw) as Partial<AppSnapshot>
        mockSnap = {
          ...seed,
          ...parsed,
          config: sanitizeConfig(parsed.config),
          models: Array.isArray(parsed.models) && parsed.models.length > 0 ? parsed.models : seed.models,
          history: Array.isArray(parsed.history) ? parsed.history : seed.history,
          isRecording: false,
          isTranscribing: false,
        }
        return mockSnap
      }
    } catch {
      // Fallback to fresh seed if storage blocked or malformed
    }
  }
  mockSnap = seed
  return mockSnap
}

function saveMockSnapshot(snap: AppSnapshot, broadcast = true): void {
  mockSnap = snap
  if (typeof window !== 'undefined') {
    try {
      window.localStorage.setItem(STORAGE_KEY, JSON.stringify(snap))
    } catch {
      // Ignore storage quota / private mode failures
    }
  }
  stateListeners.forEach((cb) => cb(snap))
  if (broadcast) {
    postBroadcast({ type: 'state', snap })
  }
}

function emitMockPill(pill: PillPayload, broadcast = true): void {
  mockPillStatus = pill.status
  pillListeners.forEach((cb) => cb(pill))
  if (broadcast) {
    postBroadcast({ type: 'pill', pill })
  }
}

function emitMockDownload(progress: DownloadProgressPayload, broadcast = true): void {
  dlListeners.forEach((cb) => cb(progress))
  if (broadcast) {
    postBroadcast({ type: 'download', progress })
  }
}

function emitMockOpenTab(tab: HubTab, broadcast = true): void {
  tabListeners.forEach((cb) => cb(tab))
  if (broadcast) {
    postBroadcast({ type: 'open-tab', tab })
  }
}

function postBroadcast(msg: BroadcastMsg): void {
  ensureMockChannel()
  try {
    mockChannel?.postMessage(msg)
  } catch {
    // Ignore closed channel errors
  }
}

function ensureMockChannel(): void {
  if (typeof window === 'undefined' || isTauriEnv() || mockListenersBound) return
  mockListenersBound = true

  if ('BroadcastChannel' in window) {
    try {
      mockChannel = new BroadcastChannel(CHANNEL_NAME)
      mockChannel.onmessage = (ev: MessageEvent<BroadcastMsg>) => {
        const msg = ev.data
        if (!msg || typeof msg !== 'object') return
        if (msg.type === 'state') {
          mockSnap = msg.snap
          stateListeners.forEach((cb) => cb(msg.snap))
        } else if (msg.type === 'pill') {
          mockPillStatus = msg.pill.status
          pillListeners.forEach((cb) => cb(msg.pill))
        } else if (msg.type === 'download') {
          dlListeners.forEach((cb) => cb(msg.progress))
        } else if (msg.type === 'open-tab') {
          tabListeners.forEach((cb) => cb(msg.tab))
        }
      }
    } catch {
      mockChannel = null
    }
  }

  window.addEventListener('storage', (ev) => {
    if (ev.key !== STORAGE_KEY || !ev.newValue) return
    try {
      const parsed = JSON.parse(ev.newValue) as AppSnapshot
      mockSnap = { ...parsed, config: sanitizeConfig(parsed.config) }
      stateListeners.forEach((cb) => cb(mockSnap!))
    } catch {
      // Ignore malformed cross-tab data
    }
  })

  mockSnoozeInterval = window.setInterval(() => {
    const snap = loadMockSnapshot()
    if (snap.config.snoozeUntilMs > 0 && Date.now() >= snap.config.snoozeUntilMs) {
      const next: AppSnapshot = {
        ...snap,
        config: { ...snap.config, snoozeUntilMs: 0 },
      }
      saveMockSnapshot(next)
      emitMockPill(pillFromConfig(next.config, 'idle'))
    }
  }, 1000)
  void mockSnoozeInterval
}

function stopMockRecordTimer(): void {
  if (mockRecordTimer !== null) {
    window.clearInterval(mockRecordTimer)
    mockRecordTimer = null
  }
}

function mockStartDictation(): void {
  const snap = loadMockSnapshot()
  if (snap.isRecording || snap.isTranscribing) return
  const nextConfig: AppConfig =
    snap.config.snoozeUntilMs > Date.now()
      ? { ...snap.config, snoozeUntilMs: 0 }
      : snap.config
  const nextSnap: AppSnapshot = { ...snap, config: nextConfig, isRecording: true }
  saveMockSnapshot(nextSnap)
  mockRecordStartMs = Date.now()
  emitMockPill(pillFromConfig(nextConfig, 'recording', { level: 0.42, elapsedSec: 0 }))

  stopMockRecordTimer()
  mockRecordTimer = window.setInterval(() => {
    const cur = loadMockSnapshot()
    if (!cur.isRecording) {
      stopMockRecordTimer()
      return
    }
    const elapsedSec = (Date.now() - mockRecordStartMs) / 1000
    const level = Math.max(
      0.18,
      Math.min(0.96, 0.44 + Math.sin(elapsedSec * 7.2) * 0.24 + Math.cos(elapsedSec * 12.1) * 0.16),
    )
    emitMockPill(pillFromConfig(cur.config, 'recording', { level, elapsedSec }))
  }, 90)
}

function mockStopDictation(): void {
  const snap = loadMockSnapshot()
  if (snap.isTranscribing) return
  stopMockRecordTimer()
  const durationSec =
    mockRecordStartMs > 0
      ? Math.max(0.8, (Date.now() - mockRecordStartMs) / 1000)
      : 2.4
  mockRecordStartMs = 0
  const transSnap: AppSnapshot = { ...snap, isRecording: false, isTranscribing: true }
  saveMockSnapshot(transSnap)
  emitMockPill(pillFromConfig(transSnap.config, 'transcribing', { elapsedSec: durationSec }))

  window.setTimeout(() => {
    const latest = loadMockSnapshot()
    if (!latest.isTranscribing) return
    const rawSample =
      latest.config.uiLang === 'ar'
        ? 'اممم، جربنا كوهير داخل صوت فلو والنتيجة سريعة وممتازة على الجهاز المحلي.'
        : 'Um, we tested Cohere inside Sawt Flow and local offline dictation feels effortless.'
    const finalText = applyPostProcessPreview(
      rawSample,
      latest.config.style,
      latest.config.dictionary,
      latest.config.snippets,
    )
    const entry = {
      id: `mock-${Date.now()}`,
      text: finalText,
      createdAt: new Date().toISOString(),
      durationSec,
      elapsedSec: 0.42,
      modelId: latest.config.activeModel,
      language: latest.config.language,
      style: latest.config.style,
      pasted: latest.config.autoPaste,
      audioPath: latest.config.saveAudioBackup ? `recordings/mock_${Date.now()}.wav` : null,
      words: [],
    }
    const doneSnap: AppSnapshot = {
      ...latest,
      isTranscribing: false,
      history: [entry, ...latest.history],
    }
    saveMockSnapshot(doneSnap)
    if (doneSnap.config.snoozeUntilMs <= Date.now()) {
      emitMockPill(
        pillFromConfig(doneSnap.config, 'done', {
          elapsedSec: entry.elapsedSec,
          text: entry.text,
          entryId: entry.id,
        }),
      )
    }
  }, 550)
}

function mockCancelDictation(): void {
  stopMockRecordTimer()
  const snap = loadMockSnapshot()
  const nextSnap: AppSnapshot = { ...snap, isRecording: false, isTranscribing: false }
  saveMockSnapshot(nextSnap)
  const snoozed = nextSnap.config.snoozeUntilMs > Date.now()
  emitMockPill(pillFromConfig(nextSnap.config, snoozed ? 'snoozed' : 'idle'))
}

// =========================================================================
// Unified Desktop IPC Bridge (Tauri v2 + Reactive Standalone Browser Mock)
// =========================================================================

export const desktopApi = {
  getState: async (): Promise<AppSnapshot> => {
    if (!isTauriEnv()) {
      ensureMockChannel()
      return loadMockSnapshot()
    }
    return invoke<AppSnapshot>('get_state')
  },

  updateConfig: async (next: AppConfig): Promise<AppSnapshot> => {
    if (!isTauriEnv()) {
      ensureMockChannel()
      const clean = sanitizeConfig(next)
      const prev = loadMockSnapshot()
      const updated: AppSnapshot = { ...prev, config: clean }
      saveMockSnapshot(updated)
      const status: PillStatus =
        clean.snoozeUntilMs > Date.now()
          ? 'snoozed'
          : prev.isRecording
            ? 'recording'
            : prev.isTranscribing
              ? 'transcribing'
              : mockPillStatus === 'snoozed'
                ? 'idle'
                : mockPillStatus
      emitMockPill(pillFromConfig(clean, status))
      return updated
    }
    return invoke<AppSnapshot>('update_config', { next })
  },

  downloadModel: async (modelId: string): Promise<AppSnapshot> => {
    if (!isTauriEnv()) {
      ensureMockChannel()
      const prev = loadMockSnapshot()
      const target = prev.models.find((m) => m.id === modelId)
      const totalMb = target?.sizeMb ?? 335
      const steps = [
        { pct: 12, stage: 'runtime', dl: 14, tot: 18 },
        { pct: 48, stage: 'model', dl: Math.round(totalMb * 0.45), tot: totalMb },
        { pct: 88, stage: 'model', dl: Math.round(totalMb * 0.92), tot: totalMb },
        { pct: 97, stage: 'loading', dl: totalMb, tot: totalMb },
        { pct: 100, stage: 'ready', dl: totalMb, tot: totalMb },
      ]
      for (const s of steps) {
        emitMockDownload({
          modelId,
          stage: s.stage,
          percent: s.pct,
          downloadedMb: s.dl,
          totalMb: s.tot,
        })
        await new Promise((r) => window.setTimeout(r, 140))
      }
      const updated: AppSnapshot = {
        ...prev,
        runtimeReady: true,
        loadedModel: modelId,
        config: { ...prev.config, activeModel: modelId },
        models: prev.models.map((m) =>
          m.id === modelId ? { ...m, downloaded: true, loaded: true } : { ...m, loaded: false },
        ),
      }
      saveMockSnapshot(updated)
      return updated
    }
    return invoke<AppSnapshot>('download_model', { modelId })
  },

  loadModel: async (modelId: string): Promise<AppSnapshot> => {
    if (!isTauriEnv()) {
      ensureMockChannel()
      const prev = loadMockSnapshot()
      const updated: AppSnapshot = {
        ...prev,
        loadedModel: modelId,
        config: { ...prev.config, activeModel: modelId },
        models: prev.models.map((m) => ({ ...m, loaded: m.id === modelId })),
      }
      saveMockSnapshot(updated)
      return updated
    }
    return invoke<AppSnapshot>('load_model', { modelId })
  },

  deleteModel: async (modelId: string): Promise<AppSnapshot> => {
    if (!isTauriEnv()) {
      ensureMockChannel()
      const prev = loadMockSnapshot()
      const updated: AppSnapshot = {
        ...prev,
        loadedModel: prev.loadedModel === modelId ? null : prev.loadedModel,
        models: prev.models.map((m) =>
          m.id === modelId ? { ...m, downloaded: false, loaded: false } : m,
        ),
      }
      saveMockSnapshot(updated)
      return updated
    }
    return invoke<AppSnapshot>('delete_model', { modelId })
  },

  toggleDictation: async (): Promise<void> => {
    if (!isTauriEnv()) {
      ensureMockChannel()
      const snap = loadMockSnapshot()
      if (snap.isRecording) mockStopDictation()
      else mockStartDictation()
      return
    }
    return invoke('toggle_dictation')
  },

  startManualDictation: async (): Promise<void> => {
    if (!isTauriEnv()) {
      ensureMockChannel()
      mockStartDictation()
      return
    }
    return invoke('start_manual_dictation')
  },

  stopManualDictation: async (): Promise<void> => {
    if (!isTauriEnv()) {
      ensureMockChannel()
      mockStopDictation()
      return
    }
    return invoke('stop_manual_dictation')
  },

  cancelDictation: async (): Promise<void> => {
    if (!isTauriEnv()) {
      ensureMockChannel()
      mockCancelDictation()
      return
    }
    return invoke('cancel_dictation')
  },

  hideOverlay: async (): Promise<void> => {
    if (!isTauriEnv()) {
      ensureMockChannel()
      const snap = loadMockSnapshot()
      const snoozed = snap.config.snoozeUntilMs > Date.now()
      emitMockPill(pillFromConfig(snap.config, snoozed ? 'snoozed' : 'idle'))
      return
    }
    return invoke('hide_overlay')
  },

  showOverlayPreview: async (state: PillStatus = 'done'): Promise<void> => {
    if (!isTauriEnv()) {
      ensureMockChannel()
      const snap = loadMockSnapshot()
      const sampleText =
        snap.history[0]?.text ||
        'كان في الصالات اللي موجودة وجايبين معاهم أعتقد United States Sports Academy'
      emitMockPill(
        pillFromConfig(snap.config, state, {
          level: state === 'recording' ? 0.62 : 0,
          elapsedSec: state === 'recording' ? 3.4 : state === 'transcribing' ? 4.2 : 1.17,
          text: state === 'done' ? sampleText : '',
        }),
      )
      return
    }
    return invoke('show_overlay_preview', { state })
  },

  snoozeOverlay: async (minutes: number): Promise<number> => {
    if (!isTauriEnv()) {
      ensureMockChannel()
      stopMockRecordTimer()
      const prev = loadMockSnapshot()
      const mins = minutes > 0 ? minutes : prev.config.snoozeDurationMin || 15
      const until = Date.now() + mins * 60_000
      const next: AppSnapshot = {
        ...prev,
        isRecording: false,
        isTranscribing: false,
        config: { ...prev.config, snoozeUntilMs: until },
      }
      saveMockSnapshot(next)
      emitMockPill(pillFromConfig(next.config, 'snoozed'))
      return until
    }
    return invoke<number>('snooze_overlay', { minutes })
  },

  wakeOverlay: async (): Promise<void> => {
    if (!isTauriEnv()) {
      ensureMockChannel()
      const prev = loadMockSnapshot()
      const next: AppSnapshot = {
        ...prev,
        config: { ...prev.config, snoozeUntilMs: 0 },
      }
      saveMockSnapshot(next)
      emitMockPill(pillFromConfig(next.config, 'idle'))
      return
    }
    return invoke('wake_overlay')
  },

  savePillPosition: async (x: number, y: number): Promise<void> => {
    if (!isTauriEnv()) {
      ensureMockChannel()
      const prev = loadMockSnapshot()
      saveMockSnapshot({
        ...prev,
        config: { ...prev.config, pillX: Math.round(x), pillY: Math.round(y) },
      })
      return
    }
    return invoke('save_pill_position', { x: Math.round(x), y: Math.round(y) })
  },

  resetPillPosition: async (): Promise<void> => {
    if (!isTauriEnv()) {
      ensureMockChannel()
      const prev = loadMockSnapshot()
      saveMockSnapshot({
        ...prev,
        config: { ...prev.config, pillX: null, pillY: null },
      })
      return
    }
    return invoke('reset_pill_position')
  },

  setHideInCapture: async (enabled: boolean): Promise<void> => {
    if (!isTauriEnv()) {
      ensureMockChannel()
      const prev = loadMockSnapshot()
      saveMockSnapshot({
        ...prev,
        config: { ...prev.config, hideInScreenCapture: enabled },
      })
      return
    }
    return invoke('set_hide_in_capture', { enabled })
  },

  openMainTab: async (tab: HubTab): Promise<void> => {
    if (!isTauriEnv()) {
      ensureMockChannel()
      emitMockOpenTab(tab)
      return
    }
    return invoke('open_main_tab', { tab })
  },

  resizeOverlayMode: async (mode: string): Promise<void> => {
    if (!isTauriEnv()) return
    return invoke('resize_overlay_mode', { mode })
  },

  copyText: async (text: string): Promise<void> => {
    if (!isTauriEnv()) {
      try {
        await navigator.clipboard?.writeText(text)
      } catch {
        // Ignore clipboard permission denials in headless browsers
      }
      return
    }
    return invoke('copy_text', { text })
  },

  repasteText: async (text: string): Promise<void> => {
    if (!isTauriEnv()) {
      try {
        await navigator.clipboard?.writeText(text)
      } catch {
        // Ignore clipboard permission denials in headless browsers
      }
      return
    }
    return invoke('repaste_text', { text })
  },

  undoLastPaste: async (): Promise<void> => {
    if (!isTauriEnv()) return
    return invoke('undo_last_paste')
  },

  retranscribeEntry: async (entryId: string): Promise<AppSnapshot> => {
    if (!isTauriEnv()) {
      ensureMockChannel()
      const prev = loadMockSnapshot()
      const updated: AppSnapshot = {
        ...prev,
        history: prev.history.map((item) =>
          item.id === entryId
            ? {
                ...item,
                text: applyPostProcessPreview(
                  item.text,
                  prev.config.style,
                  prev.config.dictionary,
                  prev.config.snippets,
                ),
                modelId: prev.config.activeModel,
              }
            : item,
        ),
      }
      saveMockSnapshot(updated)
      return updated
    }
    return invoke<AppSnapshot>('retranscribe_entry', { entryId })
  },

  deleteEntry: async (entryId: string): Promise<AppSnapshot> => {
    if (!isTauriEnv()) {
      ensureMockChannel()
      const prev = loadMockSnapshot()
      const updated: AppSnapshot = {
        ...prev,
        history: prev.history.filter((item) => item.id !== entryId),
      }
      saveMockSnapshot(updated)
      return updated
    }
    return invoke<AppSnapshot>('delete_entry', { entryId })
  },

  onState: async (cb: (snap: AppSnapshot) => void): Promise<UnlistenFn> => {
    if (!isTauriEnv()) {
      ensureMockChannel()
      stateListeners.add(cb)
      return () => {
        stateListeners.delete(cb)
      }
    }
    return listen<AppSnapshot>('sawt://state', (ev) => cb(ev.payload))
  },

  onPill: async (cb: (pill: PillPayload) => void): Promise<UnlistenFn> => {
    if (!isTauriEnv()) {
      ensureMockChannel()
      pillListeners.add(cb)
      return () => {
        pillListeners.delete(cb)
      }
    }
    return listen<PillPayload>('sawt://pill', (ev) => cb(ev.payload))
  },

  onDownloadProgress: async (cb: (p: DownloadProgressPayload) => void): Promise<UnlistenFn> => {
    if (!isTauriEnv()) {
      ensureMockChannel()
      dlListeners.add(cb)
      return () => {
        dlListeners.delete(cb)
      }
    }
    return listen<DownloadProgressPayload>('sawt://download-progress', (ev) => cb(ev.payload))
  },

  onOpenTab: async (cb: (tab: HubTab) => void): Promise<UnlistenFn> => {
    if (!isTauriEnv()) {
      ensureMockChannel()
      tabListeners.add(cb)
      return () => {
        tabListeners.delete(cb)
      }
    }
    return listen<string>('sawt://open-tab', (ev) => {
      const t = ev.payload as HubTab
      if (['home', 'dictionary', 'snippets', 'style', 'models', 'appearance'].includes(t)) {
        cb(t)
      }
    })
  },
}

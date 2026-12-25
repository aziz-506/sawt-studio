export interface DictionaryEntry {
  id: string
  spoken: string
  replacement: string
}

export interface VoiceSnippet {
  id: string
  trigger: string
  expansion: string
}

export type PillScale = 'compact' | 'normal' | 'large'
export type PillStyle = 'auto' | 'clear' | 'obsidian' | 'vermilion'
export type ThemeMode = 'light' | 'dark' | 'system'
export type HubTab = 'home' | 'dictionary' | 'snippets' | 'style' | 'models' | 'appearance'

export interface AppConfig {
  hotkey: string
  triggerMode: 'toggle' | 'hold'
  repasteHotkey: string
  activeModel: string
  language: string
  style: 'clean' | 'verbatim'
  autoPaste: boolean
  restoreClipboard: boolean
  saveAudioBackup: boolean
  uiLang: 'ar' | 'en'
  theme: ThemeMode

  // Contract B — Overlay Optics, Drag, Snooze, Privacy & Vocabulary
  pillBlur: number
  pillOpacity: number
  pillRefraction: number
  pillScale: PillScale
  pillStyle: PillStyle
  pillX: number | null
  pillY: number | null
  showFlowBarAlways: boolean
  snoozeDurationMin: number
  snoozeUntilMs: number
  hideInScreenCapture: boolean
  soundEnabled: boolean
  dictionary: DictionaryEntry[]
  snippets: VoiceSnippet[]
}

export interface ModelItem {
  id: string
  tier: 'mid' | 'power'
  nameAr: string
  nameEn: string
  descAr: string
  descEn: string
  filename: string
  sizeMb: number
  url: string
  downloaded: boolean
  loaded: boolean
  recommended: boolean
}

export interface WordStamp {
  text: string
  start: number
  end: number
}

export interface DictationEntry {
  id: string
  text: string
  createdAt: string
  durationSec: number
  elapsedSec: number
  modelId: string
  language: string
  style: string
  pasted: boolean
  audioPath: string | null
  words: WordStamp[]
}

export interface AppSnapshot {
  config: AppConfig
  models: ModelItem[]
  runtimeReady: boolean
  loadedModel: string | null
  isRecording: boolean
  isTranscribing: boolean
  history: DictationEntry[]
}

export type PillStatus = 'idle' | 'recording' | 'transcribing' | 'done' | 'error' | 'snoozed'

export interface PillPayload {
  status: PillStatus
  level: number
  elapsedSec: number
  text: string
  error: string | null
  entryId: string | null
  uiLang: 'ar' | 'en'
  theme: ThemeMode
  hotkey: string
  pillBlur: number
  pillOpacity: number
  pillRefraction: number
  pillScale: PillScale
  pillStyle: PillStyle
  soundEnabled: boolean
  showFlowBarAlways: boolean
  snoozeUntilMs: number
}

export interface DownloadProgressPayload {
  modelId: string
  stage: string
  percent: number
  downloadedMb?: number
  totalMb?: number
}

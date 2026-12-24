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
  theme: 'light' | 'dark'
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

export interface PillPayload {
  status: 'idle' | 'recording' | 'transcribing' | 'done' | 'error'
  level: number
  elapsedSec: number
  text: string
  error: string | null
  entryId: string | null
  uiLang: 'ar' | 'en'
  theme: 'light' | 'dark'
  hotkey: string
}

export interface DownloadProgressPayload {
  modelId: string
  stage: string
  percent: number
}

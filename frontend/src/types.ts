export interface LanguageOption {
  code: string
  label_ar: string
  label_en: string
}

export interface ModelCatalogInfo {
  id: 'nano' | 'full' | string
  tier: 'mid' | 'power'
  name_ar: string
  name_en: string
  subtitle_ar: string
  subtitle_en: string
  hf_repo: string
  params: string
  size_hf_gb: number
  min_vram_gb: number
  min_ram_gb: number
  gguf_llama_repo: string
  gguf_llama_cmd: string
  gguf_transcribe_repo: string
  gguf_q4_mb: number
  gguf_q8_mb: number
  cached?: boolean
  disk_gb?: number | null
}

export interface HardwareInfo {
  os: string
  arch: string
  cpu_cores: number
  ram_gb: number
  device: string
  device_name: string
  vram_gb: number
  dtype: string
  recommended_model: 'nano' | 'full'
  tier_label_ar: string
  tier_label_en: string
  has_ffmpeg: boolean
  has_llama_cpp: boolean
  has_transcribe_cpp: boolean
}

export interface SystemInfo {
  version: string
  hardware: HardwareInfo
  engine: {
    loaded_model: string | null
    loading_model: string | null
    device: string
    dtype: string
  }
  model_load_state: {
    status: 'idle' | 'loading' | 'ready' | 'error'
    model: string | null
    message_ar: string
    message_en: string
    error: string | null
  }
  models: Record<string, ModelCatalogInfo>
  languages: LanguageOption[]
}

export interface WordTimestamp {
  text: string
  start: number
  end: number
}

export interface SubtitleCue {
  start: number
  end: number
  text: string
}

export interface TranscriptionResult {
  text: string
  segments: SubtitleCue[]
  words: WordTimestamp[]
  cues: SubtitleCue[]
  model: string
  model_repo: string
  engine: string
  device: string
  language: string
  mode: 'verbatim' | 'clean'
  timestamps_enabled: boolean
  duration_sec: number
  elapsed_sec: number
  rtfx: number
}

export interface TranscriptionJob {
  id: string
  filename: string
  status: 'queued' | 'running' | 'completed' | 'failed'
  progress: number
  stage_ar: string
  stage_en: string
  partial_text: string
  error: string | null
  result: TranscriptionResult | null
  created_at: number
  finished_at: number | null
  duration_sec: number | null
  preview: string
  isDemo?: boolean
  demoAudioUrl?: string
  params: {
    model: string
    language: string
    mode: 'verbatim' | 'clean'
    word_timestamps: boolean
    engine: 'transformers' | 'gguf'
    gguf_url: string
  }
}

export type UiLang = 'ar' | 'en'
export type ThemeMode = 'light' | 'dark'
export type TranscriptView = 'interactive' | 'plain' | 'subtitles'

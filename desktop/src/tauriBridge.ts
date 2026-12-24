import { invoke } from '@tauri-apps/api/core'
import { listen, type UnlistenFn } from '@tauri-apps/api/event'
import type { AppConfig, AppSnapshot, DownloadProgressPayload, PillPayload } from '@/types'

export const isTauriEnv = (): boolean =>
  typeof window !== 'undefined' && '__TAURI_INTERNALS__' in window

export const PREVIEW_SNAPSHOT: AppSnapshot = {
  config: {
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
    theme: 'light',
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
      text: 'كان في الصالات اللي موجودة وجايبين معاهم أعتقد United States Sports Academy مدربين في كل أنواع',
      createdAt: new Date().toISOString(),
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
      createdAt: new Date(Date.now() - 420_000).toISOString(),
      durationSec: 5.1,
      elapsedSec: 0.78,
      modelId: 'nano-q4',
      language: 'auto',
      style: 'clean',
      pasted: true,
      audioPath: 'recordings/demo_slack.wav',
      words: [],
    },
  ],
}

export const desktopApi = {
  getState: async (): Promise<AppSnapshot> => {
    if (!isTauriEnv()) return PREVIEW_SNAPSHOT
    return invoke<AppSnapshot>('get_state')
  },
  updateConfig: async (next: AppConfig): Promise<AppSnapshot> => {
    if (!isTauriEnv()) return { ...PREVIEW_SNAPSHOT, config: next }
    return invoke<AppSnapshot>('update_config', { next })
  },
  downloadModel: async (modelId: string): Promise<AppSnapshot> => {
    if (!isTauriEnv()) return PREVIEW_SNAPSHOT
    return invoke<AppSnapshot>('download_model', { modelId })
  },
  loadModel: async (modelId: string): Promise<AppSnapshot> => {
    if (!isTauriEnv()) return { ...PREVIEW_SNAPSHOT, loadedModel: modelId }
    return invoke<AppSnapshot>('load_model', { modelId })
  },
  deleteModel: async (modelId: string): Promise<AppSnapshot> => {
    if (!isTauriEnv()) return PREVIEW_SNAPSHOT
    return invoke<AppSnapshot>('delete_model', { modelId })
  },
  toggleDictation: async (): Promise<void> => {
    if (!isTauriEnv()) return
    return invoke('toggle_dictation')
  },
  cancelDictation: async (): Promise<void> => {
    if (!isTauriEnv()) return
    return invoke('cancel_dictation')
  },
  hideOverlay: async (): Promise<void> => {
    if (!isTauriEnv()) return
    return invoke('hide_overlay')
  },
  showOverlayPreview: async (): Promise<void> => {
    if (!isTauriEnv()) return
    return invoke('show_overlay_preview')
  },
  copyText: async (text: string): Promise<void> => {
    if (!isTauriEnv()) {
      await navigator.clipboard?.writeText(text)
      return
    }
    return invoke('copy_text', { text })
  },
  repasteText: async (text: string): Promise<void> => {
    if (!isTauriEnv()) {
      await navigator.clipboard?.writeText(text)
      return
    }
    return invoke('repaste_text', { text })
  },
  undoLastPaste: async (): Promise<void> => {
    if (!isTauriEnv()) return
    return invoke('undo_last_paste')
  },
  retranscribeEntry: async (entryId: string): Promise<AppSnapshot> => {
    if (!isTauriEnv()) return PREVIEW_SNAPSHOT
    return invoke<AppSnapshot>('retranscribe_entry', { entryId })
  },
  deleteEntry: async (entryId: string): Promise<AppSnapshot> => {
    if (!isTauriEnv()) return PREVIEW_SNAPSHOT
    return invoke<AppSnapshot>('delete_entry', { entryId })
  },
  onState: async (cb: (snap: AppSnapshot) => void): Promise<UnlistenFn> => {
    if (!isTauriEnv()) return () => {}
    return listen<AppSnapshot>('sawt://state', (ev) => cb(ev.payload))
  },
  onPill: async (cb: (pill: PillPayload) => void): Promise<UnlistenFn> => {
    if (!isTauriEnv()) return () => {}
    return listen<PillPayload>('sawt://pill', (ev) => cb(ev.payload))
  },
  onDownloadProgress: async (cb: (p: DownloadProgressPayload) => void): Promise<UnlistenFn> => {
    if (!isTauriEnv()) return () => {}
    return listen<DownloadProgressPayload>('sawt://download-progress', (ev) => cb(ev.payload))
  },
}

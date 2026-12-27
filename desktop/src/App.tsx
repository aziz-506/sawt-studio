import { useEffect, useMemo, useState } from 'react'
import { Field, FieldLabel } from '@ui-sdk/react/field'
import { HugeiconsIcon } from '@hugeicons/react'
import {
  Add01Icon,
  BookOpen01Icon,
  CheckmarkCircle02Icon,
  Copy01Icon,
  CpuIcon,
  Delete02Icon,
  Download01Icon,
  FlashIcon,
  Home01Icon,
  KeyboardIcon,
  Mic01Icon,
  Moon02Icon,
  RefreshIcon,
  RotateClockwiseIcon,
  Search01Icon,
  Shield01Icon,
  SlidersHorizontalIcon,
  SparklesIcon,
  StopIcon,
  Sun01Icon,
  Undo02Icon,
} from '@hugeicons/core-free-icons'
import {
  GlassButton,
  GlassButtonGroup,
  GlassButtonGroupItem,
  GlassStyles,
  GlassSurfaceProvider,
  GlassTabs,
} from '@/components/liquid-glass'
import { RangeSlider } from '@/components/liquid-glass/controls/RangeSlider'
import { Switch } from '@/components/liquid-glass/controls/Switch'
import { GlassInput } from '@/components/liquid-glass/glass-input'
import { GlassSelect } from '@/components/liquid-glass/glass-select'
import { GlassToaster, toast } from '@/components/liquid-glass/glass-toast'
import { PillPreviewStage } from '@/components/PillPreviewStage'
import { resolveIsDark } from '@/pillOptics'
import { SawtMascot } from '@/SawtMascot'
import { playChime } from '@/soundChimes'
import {
  applyPostProcessPreview,
  DEFAULT_CONFIG,
  desktopApi,
  EMPTY_DESKTOP_SNAPSHOT,
  isTauriEnv,
  PREVIEW_SNAPSHOT,
} from '@/tauriBridge'
import type {
  AppConfig,
  AppSnapshot,
  DictationEntry,
  DownloadProgressPayload,
  HubTab,
  PillScale,
  PillStatus,
  PillStyle,
  ThemeMode,
} from '@/types'

const LANGUAGES = [
  { value: 'auto', ar: 'تحديد تلقائي (14 لغة · عربي + إنجليزي)', en: 'Auto-detect (14 languages · AR + EN)' },
  { value: 'ar', ar: 'العربية (سعودي / خليجي / فصحى)', en: 'Arabic (Saudi / Gulf / MSA)' },
  { value: 'en', ar: 'الإنجليزية (English)', en: 'English' },
  { value: 'fr', ar: 'الفرنسية (Français)', en: 'French' },
  { value: 'de', ar: 'الألمانية (Deutsch)', en: 'German' },
  { value: 'es', ar: 'الإسبانية (Español)', en: 'Spanish' },
]

const HOTKEYS = [
  { value: 'Ctrl+Win', ar: 'Ctrl + Win (مثل Wispr Flow)', en: 'Ctrl + Win (Wispr Flow default)' },
  { value: 'Ctrl+Space', ar: 'Ctrl + Space', en: 'Ctrl + Space' },
  { value: 'Alt+Space', ar: 'Alt + Space', en: 'Alt + Space' },
  { value: 'Ctrl+Shift+Space', ar: 'Ctrl + Shift + Space', en: 'Ctrl + Shift + Space' },
]

const TAB_HIGHLIGHT = 'bg-[#FF421C]/16 dark:bg-[#FF421C]/32'

function formatDownloadStage(stage: string, isAr: boolean): string {
  switch (stage) {
    case 'runtime':
      return isAr ? 'جاري تحميل محرك transcribe.cpp…' : 'Downloading transcribe.cpp engine…'
    case 'extracting':
      return isAr ? 'جاري فك ضغط وتجهيز المحرك…' : 'Extracting native engine…'
    case 'model':
      return isAr ? 'جاري تحميل النموذج من Hugging Face…' : 'Downloading model from Hugging Face…'
    case 'loading':
      return isAr ? 'جاري تفعيل النموذج محلياً…' : 'Loading model locally…'
    case 'ready':
      return isAr ? 'جاهز للاستخدام' : 'Ready'
    default:
      return stage
  }
}

function countWords(text: string): number {
  const trimmed = text.trim()
  if (!trimmed) return 0
  return trimmed.split(/\s+/).length
}

function formatCountdown(untilMs: number, nowMs: number): string {
  const remSec = Math.max(0, Math.ceil((untilMs - nowMs) / 1000))
  const m = Math.floor(remSec / 60)
  const s = remSec % 60
  return `${String(m).padStart(2, '0')}:${String(s).padStart(2, '0')}`
}

function getDateBucket(iso: string): 'today' | 'yesterday' | 'earlier' {
  const d = new Date(iso)
  if (Number.isNaN(d.getTime())) return 'today'
  const now = new Date()
  const startToday = new Date(now.getFullYear(), now.getMonth(), now.getDate()).getTime()
  const startYesterday = startToday - 86_400_000
  const ts = d.getTime()
  if (ts >= startToday) return 'today'
  if (ts >= startYesterday) return 'yesterday'
  return 'earlier'
}

function formatEntryTime(iso: string, isAr: boolean): string {
  const d = new Date(iso)
  if (Number.isNaN(d.getTime())) return ''
  return d.toLocaleTimeString(isAr ? 'ar-SA' : 'en-US', {
    hour: '2-digit',
    minute: '2-digit',
  })
}

export default function App() {
  const [snap, setSnap] = useState<AppSnapshot>(() =>
    isTauriEnv() ? EMPTY_DESKTOP_SNAPSHOT : PREVIEW_SNAPSHOT,
  )
  const [tab, setTab] = useState<HubTab>('home')
  const [search, setSearch] = useState('')
  const [dlProgress, setDlProgress] = useState<DownloadProgressPayload | null>(null)
  const [downloadingModelId, setDownloadingModelId] = useState<string | null>(null)
  const [activatingModelId, setActivatingModelId] = useState<string | null>(null)
  const [downloadError, setDownloadError] = useState<{ modelId: string; message: string } | null>(
    null,
  )
  const [busyEntryId, setBusyEntryId] = useState<string | null>(null)
  const [nowMs, setNowMs] = useState(() => Date.now())
  const [previewState, setPreviewState] = useState<PillStatus>('recording')

  // Dictionary & Snippets form drafts
  const [dictSpoken, setDictSpoken] = useState('')
  const [dictReplacement, setDictReplacement] = useState('')
  const [snipTrigger, setSnipTrigger] = useState('')
  const [snipExpansion, setSnipExpansion] = useState('')

  const cfg = snap.config
  const isAr = cfg.uiLang === 'ar'
  const [resolvedDark, setResolvedDark] = useState<boolean>(() => resolveIsDark(cfg.theme))
  const isSnoozed = cfg.snoozeUntilMs > nowMs

  // Sync HTML dir/lang
  useEffect(() => {
    document.documentElement.lang = cfg.uiLang
    document.documentElement.dir = isAr ? 'rtl' : 'ltr'
  }, [cfg.uiLang, isAr])

  // Sync Tailwind v4 .dark, data-theme, and color-scheme across all 3 theme engines
  useEffect(() => {
    const mq = window.matchMedia('(prefers-color-scheme: dark)')
    const apply = () => {
      const dark = cfg.theme === 'dark' || (cfg.theme === 'system' && mq.matches)
      setResolvedDark(dark)
      const root = document.documentElement
      root.classList.toggle('dark', dark)
      root.dataset.theme = dark ? 'dark' : 'light'
      root.style.colorScheme = dark ? 'dark' : 'light'
    }
    apply()
    if (cfg.theme !== 'system') return
    mq.addEventListener('change', apply)
    return () => mq.removeEventListener('change', apply)
  }, [cfg.theme])

  // Live 1s countdown ticker while snoozed
  useEffect(() => {
    if (cfg.snoozeUntilMs <= 0) return
    setNowMs(Date.now())
    const id = window.setInterval(() => setNowMs(Date.now()), 1000)
    return () => window.clearInterval(id)
  }, [cfg.snoozeUntilMs])

  // Load state & subscribe to Tauri / mock reactive events
  useEffect(() => {
    void desktopApi
      .getState()
      .then(setSnap)
      .catch((e) => {
        toast.error(String(e))
      })
    let unState: (() => void) | undefined
    let unDl: (() => void) | undefined
    let unTab: (() => void) | undefined

    void desktopApi.onState(setSnap).then((u) => {
      unState = u
    })
    void desktopApi
      .onDownloadProgress((p) => {
        setDlProgress(p.percent >= 100 ? null : p)
      })
      .then((u) => {
        unDl = u
      })
    void desktopApi
      .onOpenTab((nextTab) => {
        setTab(nextTab)
      })
      .then((u) => {
        unTab = u
      })

    return () => {
      unState?.()
      unDl?.()
      unTab?.()
    }
  }, [])

  const patchConfig = async (patch: Partial<AppConfig>) => {
    const next: AppConfig = { ...cfg, ...patch }
    setSnap((prev) => ({ ...prev, config: next }))
    try {
      const updated = await desktopApi.updateConfig(next)
      setSnap(updated)
    } catch {
      toast.error(isAr ? 'تعذر حفظ الإعدادات' : 'Failed to save settings')
    }
  }

  const activeModelObj = useMemo(
    () => snap.models.find((m) => m.id === cfg.activeModel) ?? snap.models[0],
    [snap.models, cfg.activeModel],
  )

  const stats = useMemo(() => {
    let todayWords = 0
    let totalWords = 0
    let totalSec = 0
    for (const item of snap.history) {
      const words = countWords(item.text)
      totalWords += words
      totalSec += Math.max(0.5, item.durationSec || 0)
      if (getDateBucket(item.createdAt) === 'today') {
        todayWords += words
      }
    }
    const avgWpm = totalSec > 0 ? Math.round((totalWords / totalSec) * 60) : 0
    return { todayWords, avgWpm }
  }, [snap.history])

  const groupedHistory = useMemo(() => {
    const q = search.trim().toLowerCase()
    const filtered = q
      ? snap.history.filter((h) => h.text.toLowerCase().includes(q))
      : snap.history
    const groups: { key: 'today' | 'yesterday' | 'earlier'; items: DictationEntry[] }[] = [
      { key: 'today', items: [] },
      { key: 'yesterday', items: [] },
      { key: 'earlier', items: [] },
    ]
    for (const item of filtered) {
      const bucket = getDateBucket(item.createdAt)
      const target = groups.find((g) => g.key === bucket)
      target?.items.push(item)
    }
    return groups.filter((g) => g.items.length > 0)
  }, [snap.history, search])

  const styleDemoOutput = useMemo(() => {
    const raw = isAr
      ? 'اممم، جربنا كوهير داخل صوت فلو والنتيجة سريعة جداً.'
      : 'Um, we tested Cohere inside Sawt Flow and uh the result is instant.'
    return {
      raw,
      processed: applyPostProcessPreview(raw, cfg.style, cfg.dictionary, cfg.snippets),
    }
  }, [isAr, cfg.style, cfg.dictionary, cfg.snippets])

  const handleDownloadModel = async (id: string) => {
    if (downloadingModelId) return
    const target = snap.models.find((m) => m.id === id)
    setDownloadError(null)
    setDownloadingModelId(id)
    setDlProgress({
      modelId: id,
      stage: snap.runtimeReady ? 'model' : 'runtime',
      percent: 1,
      downloadedMb: 0,
      totalMb: snap.runtimeReady ? (target?.sizeMb ?? 335) : 18,
    })
    try {
      toast.info(
        isAr
          ? 'بدأ التحميل المحلي من Hugging Face…'
          : 'Starting local download from Hugging Face…',
      )
      const next = await desktopApi.downloadModel(id)
      setSnap(next)
      setDownloadError(null)
      toast.success(isAr ? 'تم تحميل وتفعيل النموذج بنجاح' : 'Model downloaded and activated')
    } catch (e) {
      const msg = e instanceof Error ? e.message : String(e)
      setDownloadError({ modelId: id, message: msg })
      toast.error(msg)
      // Always sync snapshot so a downloaded model still reflects on-disk state even if load failed
      void desktopApi.getState().then(setSnap).catch(() => {})
    } finally {
      setDownloadingModelId(null)
      setDlProgress(null)
    }
  }

  const handleLoadModel = async (id: string) => {
    if (activatingModelId || downloadingModelId) return
    setDownloadError(null)
    setActivatingModelId(id)
    try {
      const next = await desktopApi.loadModel(id)
      setSnap(next)
      toast.success(isAr ? 'تم تفعيل النموذج بنجاح' : 'Model activated')
    } catch (e) {
      const msg = e instanceof Error ? e.message : String(e)
      setDownloadError({ modelId: id, message: msg })
      toast.error(msg)
    } finally {
      setActivatingModelId(null)
    }
  }

  const handleToggleDictation = async () => {
    try {
      if (!isTauriEnv()) {
        playChime(snap.isRecording ? 'confirm' : 'start', cfg.soundEnabled)
      }
      await desktopApi.toggleDictation()
    } catch (e) {
      toast.error(String(e))
    }
  }

  const handleSnooze = async (minutes = cfg.snoozeDurationMin || 15) => {
    try {
      playChime('snooze', cfg.soundEnabled)
      const until = await desktopApi.snoozeOverlay(minutes)
      setNowMs(Date.now())
      setSnap((prev) => ({
        ...prev,
        config: { ...prev.config, snoozeUntilMs: until },
      }))
      toast.info(
        isAr
          ? `تم إخفاء الشريط لمدة ${minutes} دقيقة`
          : `Flow Bar snoozed for ${minutes} min`,
      )
    } catch (e) {
      toast.error(String(e))
    }
  }

  const handleWake = async () => {
    try {
      playChime('wake', cfg.soundEnabled)
      await desktopApi.wakeOverlay()
      setNowMs(Date.now())
      setSnap((prev) => ({
        ...prev,
        config: { ...prev.config, snoozeUntilMs: 0 },
      }))
      toast.success(isAr ? 'تم إيقاظ شريط Sawt Flow' : 'Sawt Flow Bar awake')
    } catch (e) {
      toast.error(String(e))
    }
  }

  const handleResetPosition = async () => {
    await desktopApi.resetPillPosition()
    toast.success(isAr ? 'تمت إعادة الشريط إلى أسفل المنتصف' : 'Flow Bar reset to bottom-center')
  }

  const handleResetAppearanceDefaults = async () => {
    await patchConfig({
      pillBlur: DEFAULT_CONFIG.pillBlur,
      pillOpacity: DEFAULT_CONFIG.pillOpacity,
      pillRefraction: DEFAULT_CONFIG.pillRefraction,
      pillScale: DEFAULT_CONFIG.pillScale,
      pillStyle: DEFAULT_CONFIG.pillStyle,
      showFlowBarAlways: DEFAULT_CONFIG.showFlowBarAlways,
      snoozeDurationMin: DEFAULT_CONFIG.snoozeDurationMin,
      hideInScreenCapture: DEFAULT_CONFIG.hideInScreenCapture,
      soundEnabled: DEFAULT_CONFIG.soundEnabled,
    })
    await desktopApi.setHideInCapture(false)
    await desktopApi.resetPillPosition()
    toast.success(isAr ? 'تمت استعادة الإعدادات الافتراضية' : 'Appearance defaults restored')
  }

  const handleToggleCapturePrivacy = async (enabled: boolean) => {
    setSnap((prev) => ({
      ...prev,
      config: { ...prev.config, hideInScreenCapture: enabled },
    }))
    try {
      await desktopApi.setHideInCapture(enabled)
    } catch {
      toast.error(isAr ? 'تعذر تحديث خصوصية التصوير' : 'Failed to update capture privacy')
    }
  }

  const handleAddDictionary = async () => {
    const spoken = dictSpoken.trim()
    const replacement = dictReplacement.trim()
    if (!spoken || !replacement) return
    const nextEntry = { id: `dict-${Date.now()}`, spoken, replacement }
    await patchConfig({ dictionary: [nextEntry, ...cfg.dictionary] })
    setDictSpoken('')
    setDictReplacement('')
    toast.success(isAr ? 'تمت إضافة الكلمة إلى القاموس' : 'Added to Dictionary')
  }

  const handleRemoveDictionary = async (id: string) => {
    await patchConfig({ dictionary: cfg.dictionary.filter((d) => d.id !== id) })
  }

  const handleAddSnippet = async () => {
    const trigger = snipTrigger.trim()
    const expansion = snipExpansion.trim()
    if (!trigger || !expansion) return
    const nextSnippet = { id: `snip-${Date.now()}`, trigger, expansion }
    await patchConfig({ snippets: [nextSnippet, ...cfg.snippets] })
    setSnipTrigger('')
    setSnipExpansion('')
    toast.success(isAr ? 'تمت إضافة المختصر الصوتي' : 'Voice snippet saved')
  }

  const handleRemoveSnippet = async (id: string) => {
    await patchConfig({ snippets: cfg.snippets.filter((s) => s.id !== id) })
  }

  const handleCopy = async (text: string) => {
    await desktopApi.copyText(text)
    toast.success(isAr ? 'تم نسخ النص' : 'Copied to clipboard')
  }

  const handleRePaste = async (text: string) => {
    await desktopApi.repasteText(text)
    toast.success(isAr ? 'تمت إعادة اللصق' : 'Re-pasted')
  }

  const handleUndo = async () => {
    await desktopApi.undoLastPaste()
    toast.success(isAr ? 'تم تنفيذ التراجع (Undo)' : 'Undo sent')
  }

  const handleRetranscribe = async (id: string) => {
    setBusyEntryId(id)
    try {
      const next = await desktopApi.retranscribeEntry(id)
      setSnap(next)
      toast.success(isAr ? 'تمت إعادة التفريغ بنجاح' : 'Re-transcribed')
    } catch (e) {
      toast.error(String(e))
    } finally {
      setBusyEntryId(null)
    }
  }

  const navItems: {
    id: HubTab
    testId: string
    labelAr: string
    labelEn: string
    icon: typeof Home01Icon
    count?: number
  }[] = [
    { id: 'home', testId: 'desktop-nav-home', labelAr: 'الرئيسية', labelEn: 'Home', icon: Home01Icon },
    {
      id: 'dictionary',
      testId: 'desktop-nav-dictionary',
      labelAr: 'القاموس',
      labelEn: 'Dictionary',
      icon: BookOpen01Icon,
      count: cfg.dictionary.length,
    },
    {
      id: 'snippets',
      testId: 'desktop-nav-snippets',
      labelAr: 'المختصرات',
      labelEn: 'Snippets',
      icon: FlashIcon,
      count: cfg.snippets.length,
    },
    { id: 'style', testId: 'desktop-nav-style', labelAr: 'الأسلوب', labelEn: 'Style', icon: SparklesIcon },
    { id: 'models', testId: 'desktop-nav-models', labelAr: 'النماذج', labelEn: 'Models', icon: CpuIcon },
    {
      id: 'appearance',
      testId: 'desktop-nav-appearance',
      labelAr: 'المظهر والإعدادات',
      labelEn: 'Appearance',
      icon: SlidersHorizontalIcon,
    },
  ]

  return (
    <GlassSurfaceProvider surface="hybrid">
      <GlassStyles />
      <GlassToaster side="bottom" align="center" gather={false} />

      <div className="grid h-dvh grid-cols-[240px_minmax(0,1fr)] bg-[#FAF8F7] text-[#14100E] dark:bg-[#0E0B0A] dark:text-white">
        {/* Plain Matte Left/Start Sidebar (Wispr-Flow navigation hierarchy) */}
        <aside className="flex min-h-0 flex-col border-e border-black/8 bg-[#FFFFFF] dark:border-white/10 dark:bg-[#161210]">
          <div className="flex items-center gap-3 border-b border-black/8 px-4 py-4 dark:border-white/10">
            <SawtMascot
              mood={snap.isRecording ? 'listening' : snap.isTranscribing ? 'thinking' : 'idle'}
              audioLevel={snap.isRecording ? 0.72 : 0.22}
              size={36}
              rounded={10}
              className="shrink-0"
            />
            <div className="min-w-0 flex-1">
              <div className="flex items-center gap-2">
                <span dir="ltr" className="truncate text-sm font-extrabold tracking-tight">
                  Sawt Flow
                </span>
                <span
                  dir="ltr"
                  className="sawt-mono inline-flex shrink-0 items-center gap-1 rounded-full bg-[#FF421C] px-2 py-0.5 text-[10px] font-bold leading-none text-white"
                >
                  v1.9.2-beta
                </span>
              </div>
              <div className="mt-0.5 text-[11px] text-[#6E635F] dark:text-[#A69C98]">
                {isAr ? 'إملاء محلي · Cohere 2.0' : 'Offline · Cohere 2.0'}
              </div>
            </div>
          </div>

          <nav aria-label={isAr ? 'القائمة الرئيسية' : 'Main navigation'} className="min-h-0 flex-1 space-y-1 overflow-y-auto p-3">
            {navItems.map((item) => {
              const active = tab === item.id
              return (
                <button
                  key={item.id}
                  type="button"
                  data-testid={item.testId}
                  onClick={() => setTab(item.id)}
                  className={`flex w-full cursor-pointer items-center justify-between gap-2.5 rounded-xl px-3 py-2.5 text-sm font-semibold transition-colors ${
                    active
                      ? 'bg-[#FF421C]/12 text-[#FF421C] dark:bg-[#FF421C]/18 dark:text-[#FF785A]'
                      : 'text-[#554B47] hover:bg-black/5 hover:text-[#14100E] dark:text-[#B5ABA6] dark:hover:bg-white/6 dark:hover:text-white'
                  }`}
                >
                  <span className="flex min-w-0 items-center gap-2.5">
                    <HugeiconsIcon icon={item.icon} size={18} className="shrink-0" />
                    <span className="truncate">{isAr ? item.labelAr : item.labelEn}</span>
                  </span>
                  {typeof item.count === 'number' && item.count > 0 && (
                    <span className="sawt-mono rounded-full bg-black/6 px-2 py-0.5 text-[11px] font-semibold text-[#6E635F] dark:bg-white/10 dark:text-[#C5BBB6]">
                      {item.count}
                    </span>
                  )}
                </button>
              )
            })}
          </nav>

          {/* Sidebar Footer: Hotkey Reference + Language & Quick Theme Controls */}
          <div className="space-y-3 border-t border-black/8 p-3.5 dark:border-white/10">
            <div className="rounded-xl border border-black/8 bg-[#FAF8F7] px-3 py-2.5 dark:border-white/10 dark:bg-[#0E0B0A]">
              <div className="flex items-center justify-between gap-2 text-[11px] font-medium text-[#6E635F] dark:text-[#A69C98]">
                <span className="flex items-center gap-1.5">
                  <HugeiconsIcon icon={KeyboardIcon} size={13} />
                  {isAr ? 'الاختصار العالمي' : 'Global Hotkey'}
                </span>
                <span dir="ltr" className="sawt-mono font-bold text-[#FF421C]">
                  {cfg.hotkey}
                </span>
              </div>
              <div dir="ltr" className="sawt-mono mt-1 text-[10px] text-[#847873] dark:text-[#8E837E]">
                Undo: Ctrl+Alt+Z · Re-Paste: {cfg.repasteHotkey}
              </div>
            </div>

            <div className="flex items-center gap-2">
              <GlassButton
                size="sm"
                material="tinted"
                className="flex-1 bg-black/7 text-[#14100E] dark:bg-white/10 dark:text-white"
                onClick={() => void patchConfig({ uiLang: isAr ? 'en' : 'ar' })}
              >
                {isAr ? 'English' : 'عربي'}
              </GlassButton>
              <GlassButton
                size="sm"
                material="tinted"
                className="w-8 !px-0 bg-black/7 text-[#14100E] dark:bg-white/10 dark:text-white"
                aria-label={isAr ? 'تبديل المظهر الفاتح والداكن' : 'Toggle light or dark theme'}
                icon={<HugeiconsIcon icon={resolvedDark ? Sun01Icon : Moon02Icon} />}
                onClick={() => void patchConfig({ theme: resolvedDark ? 'light' : 'dark' })}
              />
            </div>
          </div>
        </aside>

        {/* Main Workspace Scroll Column */}
        <main className="min-h-0 overflow-x-clip overflow-y-auto">
          <div className="mx-auto max-w-4xl space-y-5 px-6 py-6">
            {/* Global Actionable Snooze Banner (shown on any tab when Flow Bar is snoozed) */}
            {isSnoozed && (
              <div className="flex flex-wrap items-center justify-between gap-3 rounded-2xl border border-[#FF421C]/45 bg-[#FF421C]/10 px-4 py-3">
                <div className="flex items-center gap-3">
                  <span className="flex h-9 w-9 shrink-0 items-center justify-center rounded-xl bg-[#FF421C]/18 text-[#FF421C]">
                    <HugeiconsIcon icon={Moon02Icon} size={18} />
                  </span>
                  <div>
                    <div className="text-sm font-bold">
                      {isAr ? 'شريط Sawt Flow في وضع النوم المؤقت' : 'Sawt Flow Bar is snoozed'}
                    </div>
                    <div className="text-xs text-[#6E635F] dark:text-[#C5BBB6]">
                      {isAr ? 'سيعود تلقائياً بعد ' : 'Auto-wakes in '}
                      <span dir="ltr" className="sawt-mono font-bold text-[#FF421C]">
                        {formatCountdown(cfg.snoozeUntilMs, nowMs)}
                      </span>
                      {isAr ? ' — أو اضغط الاختصار في أي وقت.' : ' — or press your hotkey anytime.'}
                    </div>
                  </div>
                </div>

                {/* Keep data-testid="desktop-wake-now" strictly unique: Appearance tab renders its own dedicated wake button */}
                <GlassButton
                  size="md"
                  material="tinted"
                  data-testid={tab === 'appearance' ? undefined : 'desktop-wake-now'}
                  className="bg-[#FF421C] text-white"
                  icon={<HugeiconsIcon icon={Sun01Icon} />}
                  onClick={() => void handleWake()}
                >
                  {isAr ? 'استيقاظ الآن' : 'Wake Now'}
                </GlassButton>
              </div>
            )}

            {/* ============================================================= */}
            {/* TAB 1: HOME (Wispr Stats + Actionable Banner + Date History)  */}
            {/* ============================================================= */}
            {tab === 'home' && (
              <div className="space-y-5">
                <div className="flex flex-wrap items-center justify-between gap-3">
                  <div>
                    <h1 className="text-xl font-extrabold tracking-tight">
                      {isAr ? 'الرئيسية وسجل الإملاء' : 'Home & Dictation History'}
                    </h1>
                    <p className="mt-0.5 text-xs text-[#6E635F] dark:text-[#A69C98]">
                      {isAr
                        ? 'اضغط الاختصار في أي تطبيق وتكلم طبيعياً — يُدرج النص فوراً مع حفظ الحافظة.'
                        : 'Press your shortcut in any app and speak naturally — inserted locally with clipboard protection.'}
                    </p>
                  </div>

                  <div className="flex items-center gap-2">
                    <GlassButton
                      size="md"
                      material="tinted"
                      className="bg-[#FF421C] text-white"
                      icon={<HugeiconsIcon icon={snap.isRecording ? StopIcon : Mic01Icon} />}
                      onClick={() => void handleToggleDictation()}
                    >
                      {snap.isRecording
                        ? isAr ? 'إيقاف وإدراج' : 'Stop & Insert'
                        : isAr ? 'بدء الإملاء' : 'Start Dictation'}
                    </GlassButton>
                    {!isSnoozed && (
                      <GlassButton
                        size="md"
                        material="tinted"
                        className="bg-black/7 text-[#14100E] dark:bg-white/10 dark:text-white"
                        icon={<HugeiconsIcon icon={Moon02Icon} />}
                        onClick={() => void handleSnooze(cfg.snoozeDurationMin || 15)}
                      >
                        {isAr ? `نوم ${cfg.snoozeDurationMin || 15}د` : `Sleep ${cfg.snoozeDurationMin || 15}m`}
                      </GlassButton>
                    )}
                  </div>
                </div>

                {/* Compact Wispr 3-Stat Strip */}
                <div className="grid grid-cols-1 gap-3 sm:grid-cols-3">
                  <div className="rounded-2xl border border-black/8 bg-[#FFFFFF] p-4 dark:border-white/10 dark:bg-[#161210]">
                    <div className="text-xs font-semibold text-[#6E635F] dark:text-[#A69C98]">
                      {isAr ? 'كلمات اليوم' : "Today's Words"}
                    </div>
                    <div dir="ltr" className="sawt-mono mt-1.5 text-2xl font-bold text-[#FF421C]">
                      {stats.todayWords}
                    </div>
                  </div>
                  <div className="rounded-2xl border border-black/8 bg-[#FFFFFF] p-4 dark:border-white/10 dark:bg-[#161210]">
                    <div className="text-xs font-semibold text-[#6E635F] dark:text-[#A69C98]">
                      {isAr ? 'متوسط السرعة' : 'Average Speed'}
                    </div>
                    <div dir="ltr" className="sawt-mono mt-1.5 text-2xl font-bold">
                      {stats.avgWpm} <span className="text-xs font-medium text-[#6E635F] dark:text-[#A69C98]">WPM</span>
                    </div>
                  </div>
                  <div className="rounded-2xl border border-black/8 bg-[#FFFFFF] p-4 dark:border-white/10 dark:bg-[#161210]">
                    <div className="text-xs font-semibold text-[#6E635F] dark:text-[#A69C98]">
                      {isAr ? 'النموذج النشط (أوفلاين)' : 'Active Offline Model'}
                    </div>
                    <div className="mt-1.5 truncate text-sm font-extrabold">
                      {activeModelObj
                        ? isAr
                          ? activeModelObj.nameAr
                          : activeModelObj.nameEn
                        : 'Nano 450M'}
                    </div>
                  </div>
                </div>

                {/* Actionable Model Download Banner (if active model OR native runtime not yet ready) */}
                {activeModelObj && (!activeModelObj.downloaded || !snap.runtimeReady) && (
                  <div className="space-y-3 rounded-2xl border border-[#FF421C]/50 bg-[#FFFFFF] p-4 dark:bg-[#161210]">
                    <div className="flex flex-wrap items-center justify-between gap-4">
                      <div className="min-w-0 flex-1">
                        <h2 className="text-sm font-extrabold">
                          {isAr
                            ? `حمّل نموذج ${activeModelObj.nameAr} (${activeModelObj.sizeMb} MB)`
                            : `Download ${activeModelObj.nameEn} (${activeModelObj.sizeMb} MB)`}
                        </h2>
                        <p className="mt-0.5 text-xs text-[#6E635F] dark:text-[#A69C98]">
                          {isAr
                            ? 'يُحمّل مرة واحدة مع محرك transcribe.cpp ويعمل محلياً 100% بدون إنترنت.'
                            : 'One-time download with transcribe.cpp engine — runs 100% locally offline.'}
                        </p>
                        {dlProgress && (
                          <div className="mt-2.5 max-w-sm">
                            <div className="h-2 overflow-hidden rounded-full bg-black/10 dark:bg-white/10">
                              <div
                                className="h-full bg-[#FF421C] transition-all duration-200"
                                style={{ width: `${Math.max(2, dlProgress.percent)}%` }}
                              />
                            </div>
                            <div className="mt-1.5 flex items-center justify-between gap-2 text-[11px] text-[#6E635F] dark:text-[#A69C98]">
                              <span>{formatDownloadStage(dlProgress.stage, isAr)}</span>
                              <span dir="ltr" className="sawt-mono font-semibold text-[#FF421C]">
                                {dlProgress.percent.toFixed(0)}%
                                {dlProgress.totalMb && dlProgress.totalMb > 0
                                  ? ` · ${(dlProgress.downloadedMb ?? 0).toFixed(0)}/${dlProgress.totalMb.toFixed(0)} MB`
                                  : ''}
                              </span>
                            </div>
                          </div>
                        )}
                      </div>
                      <GlassButton
                        size="md"
                        material="tinted"
                        className="bg-[#FF421C] text-white"
                        disabled={downloadingModelId !== null}
                        icon={<HugeiconsIcon icon={Download01Icon} />}
                        onClick={() => void handleDownloadModel(activeModelObj.id)}
                      >
                        {downloadingModelId === activeModelObj.id
                          ? isAr
                            ? 'جاري التحميل…'
                            : 'Downloading…'
                          : isAr
                            ? 'تحميل الآن'
                            : 'Download Now'}
                      </GlassButton>
                    </div>

                    {downloadError && (
                      <div className="flex flex-wrap items-center justify-between gap-2 rounded-xl border border-red-500/35 bg-red-500/10 px-3 py-2 text-xs text-red-700 dark:text-red-300">
                        <span className="min-w-0 flex-1 break-words">{downloadError.message}</span>
                        <button
                          type="button"
                          onClick={() => void handleDownloadModel(downloadError.modelId)}
                          className="shrink-0 cursor-pointer rounded-full bg-red-500/20 px-2.5 py-1 font-bold hover:bg-red-500/30"
                        >
                          {isAr ? 'إعادة المحاولة' : 'Retry'}
                        </button>
                      </div>
                    )}
                  </div>
                )}

                {/* Searchable Date-Grouped History */}
                <section className="space-y-3">
                  <div className="flex items-center justify-between gap-3">
                    <GlassInput
                      size="md"
                      clearable={false}
                      value={search}
                      onValueChange={setSearch}
                      start={<HugeiconsIcon icon={Search01Icon} />}
                      placeholder={isAr ? 'ابحث في سجل الإملاء…' : 'Search dictation history…'}
                      aria-label={isAr ? 'البحث في السجل' : 'Search dictation history'}
                      className="w-full"
                    />
                  </div>

                  {groupedHistory.length === 0 ? (
                    <div className="rounded-2xl border border-black/8 bg-[#FFFFFF] p-10 text-center text-sm text-[#6E635F] dark:border-white/10 dark:bg-[#161210] dark:text-[#A69C98]">
                      {isAr ? 'لا توجد تسجيلات مطابقة بعد.' : 'No dictations match your search yet.'}
                    </div>
                  ) : (
                    groupedHistory.map((group) => (
                      <div key={group.key} className="space-y-2.5">
                        <h2 className="px-1 text-xs font-bold uppercase tracking-wide text-[#6E635F] dark:text-[#A69C98]">
                          {group.key === 'today'
                            ? isAr ? 'اليوم' : 'Today'
                            : group.key === 'yesterday'
                              ? isAr ? 'أمس' : 'Yesterday'
                              : isAr ? 'سابقاً' : 'Earlier'}
                        </h2>
                        {group.items.map((item) => (
                          <article
                            key={item.id}
                            className="rounded-2xl border border-black/8 bg-[#FFFFFF] p-4 dark:border-white/10 dark:bg-[#161210]"
                          >
                            <p dir="auto" className="text-[15px] font-medium leading-relaxed">
                              {item.text}
                            </p>
                            <div className="mt-3 flex flex-wrap items-center justify-between gap-2 border-t border-black/6 pt-3 dark:border-white/8">
                              <span className="sawt-mono inline-flex flex-wrap items-center gap-1.5 text-xs text-[#6E635F] dark:text-[#A69C98]">
                                <bdi>{formatEntryTime(item.createdAt, isAr)}</bdi>
                                <span aria-hidden="true">·</span>
                                <bdi dir="ltr">{item.durationSec.toFixed(1)}s</bdi>
                                <span aria-hidden="true">·</span>
                                <bdi dir="ltr">{item.modelId}</bdi>
                              </span>
                              <div className="flex items-center gap-2">
                                <GlassButtonGroup
                                  aria-label={isAr ? 'أدوات النص' : 'Transcript tools'}
                                  size="sm"
                                  material="tinted"
                                  className="bg-black/6 text-[#14100E] dark:bg-white/10 dark:text-white"
                                >
                                  <GlassButtonGroupItem
                                    aria-label={isAr ? 'نسخ' : 'Copy'}
                                    onClick={() => void handleCopy(item.text)}
                                  >
                                    <HugeiconsIcon icon={Copy01Icon} />
                                  </GlassButtonGroupItem>
                                  <GlassButtonGroupItem
                                    aria-label={isAr ? 'تراجع' : 'Undo'}
                                    onClick={() => void handleUndo()}
                                  >
                                    <HugeiconsIcon icon={Undo02Icon} />
                                  </GlassButtonGroupItem>
                                  {item.audioPath && (
                                    <GlassButtonGroupItem
                                      aria-label={isAr ? 'إعادة تفريغ' : 'Re-transcribe'}
                                      disabled={busyEntryId === item.id}
                                      onClick={() => void handleRetranscribe(item.id)}
                                    >
                                      <HugeiconsIcon icon={RefreshIcon} />
                                    </GlassButtonGroupItem>
                                  )}
                                  <GlassButtonGroupItem
                                    aria-label={isAr ? 'حذف' : 'Delete'}
                                    onClick={() => void desktopApi.deleteEntry(item.id).then(setSnap)}
                                  >
                                    <HugeiconsIcon icon={Delete02Icon} />
                                  </GlassButtonGroupItem>
                                </GlassButtonGroup>

                                <GlassButton
                                  size="sm"
                                  material="tinted"
                                  className="bg-[#FF421C] text-white"
                                  icon={<HugeiconsIcon icon={CheckmarkCircle02Icon} />}
                                  onClick={() => void handleRePaste(item.text)}
                                >
                                  {isAr ? 'لصق' : 'Paste'}
                                </GlassButton>
                              </div>
                            </div>
                          </article>
                        ))}
                      </div>
                    ))
                  )}
                </section>
              </div>
            )}

            {/* ============================================================= */}
            {/* TAB 2: DICTIONARY (Local Saudi/Gulf Arabic & Tech Terms)      */}
            {/* ============================================================= */}
            {tab === 'dictionary' && (
              <div className="space-y-5">
                <div>
                  <h1 className="text-xl font-extrabold tracking-tight">
                    {isAr ? 'القاموس الشخصي' : 'Personal Dictionary'}
                  </h1>
                  <p className="mt-0.5 text-xs text-[#6E635F] dark:text-[#A69C98]">
                    {isAr
                      ? 'صحّح أسماء المشاريع، المصطلحات التقنية، والكلمات السعودية تلقائياً بعد التفريغ محلياً.'
                      : 'Automatically correct project names, technical terms, and Arabic spellings offline right after transcription.'}
                  </p>
                </div>

                <form
                  onSubmit={(e) => {
                    e.preventDefault()
                    void handleAddDictionary()
                  }}
                  className="rounded-2xl border border-black/8 bg-[#FFFFFF] p-5 dark:border-white/10 dark:bg-[#161210]"
                >
                  <div className="grid grid-cols-1 gap-3 sm:grid-cols-[1fr_1fr_auto] sm:items-end">
                    <Field className="flex flex-col gap-1.5">
                      <FieldLabel className="text-xs font-bold text-[#6E635F] dark:text-[#A69C98]">
                        {isAr ? 'الكلمة المنطوقة' : 'Spoken word'}
                      </FieldLabel>
                      <GlassInput
                        size="md"
                        clearable={false}
                        value={dictSpoken}
                        onValueChange={setDictSpoken}
                        placeholder={isAr ? 'مثال: كوهير' : 'e.g. sawt'}
                        className="w-full"
                      />
                    </Field>
                    <Field className="flex flex-col gap-1.5">
                      <FieldLabel className="text-xs font-bold text-[#6E635F] dark:text-[#A69C98]">
                        {isAr ? 'الكتابة الصحيحة' : 'Replacement'}
                      </FieldLabel>
                      <GlassInput
                        size="md"
                        clearable={false}
                        value={dictReplacement}
                        onValueChange={setDictReplacement}
                        placeholder={isAr ? 'مثال: Cohere' : 'e.g. Sawt Flow'}
                        className="w-full"
                      />
                    </Field>
                    <GlassButton
                      type="submit"
                      size="md"
                      material="tinted"
                      className="bg-[#FF421C] text-white"
                      disabled={!dictSpoken.trim() || !dictReplacement.trim()}
                      icon={<HugeiconsIcon icon={Add01Icon} />}
                    >
                      {isAr ? 'إضافة' : 'Add'}
                    </GlassButton>
                  </div>
                </form>

                <div className="space-y-2.5">
                  {cfg.dictionary.length === 0 ? (
                    <div className="rounded-2xl border border-black/8 bg-[#FFFFFF] p-8 text-center text-sm text-[#6E635F] dark:border-white/10 dark:bg-[#161210] dark:text-[#A69C98]">
                      {isAr ? 'لم تضف أي كلمات بعد.' : 'No dictionary entries yet.'}
                    </div>
                  ) : (
                    cfg.dictionary.map((entry) => (
                      <div
                        key={entry.id}
                        className="flex items-center justify-between gap-3 rounded-2xl border border-black/8 bg-[#FFFFFF] px-4 py-3 dark:border-white/10 dark:bg-[#161210]"
                      >
                        <div className="flex min-w-0 flex-wrap items-center gap-2 text-sm">
                          <span className="rounded-lg bg-black/5 px-2.5 py-1 font-medium text-[#554B47] dark:bg-white/8 dark:text-[#C5BBB6]">
                            {entry.spoken}
                          </span>
                          <span className="text-xs text-[#8E837E]">{isAr ? '←' : '→'}</span>
                          <span className="font-bold text-[#FF421C]">{entry.replacement}</span>
                        </div>
                        <GlassButton
                          size="sm"
                          material="tinted"
                          className="w-8 !px-0 bg-black/6 text-[#14100E] dark:bg-white/10 dark:text-white"
                          aria-label={isAr ? 'حذف الكلمة' : 'Delete entry'}
                          icon={<HugeiconsIcon icon={Delete02Icon} />}
                          onClick={() => void handleRemoveDictionary(entry.id)}
                        />
                      </div>
                    ))
                  )}
                </div>
              </div>
            )}

            {/* ============================================================= */}
            {/* TAB 3: SNIPPETS (Spoken Trigger -> Expanded Text/Template)    */}
            {/* ============================================================= */}
            {tab === 'snippets' && (
              <div className="space-y-5">
                <div>
                  <h1 className="text-xl font-extrabold tracking-tight">
                    {isAr ? 'المختصرات الصوتية' : 'Voice Snippets'}
                  </h1>
                  <p className="mt-0.5 text-xs text-[#6E635F] dark:text-[#A69C98]">
                    {isAr
                      ? 'قل عبارة قصيرة مثل «إيميلي» أو «تحية العمل» ليدرج النص الكامل فوراً.'
                      : 'Speak a short trigger phrase like "my email" to expand instantly into a full template.'}
                  </p>
                </div>

                <form
                  onSubmit={(e) => {
                    e.preventDefault()
                    void handleAddSnippet()
                  }}
                  className="space-y-3 rounded-2xl border border-black/8 bg-[#FFFFFF] p-5 dark:border-white/10 dark:bg-[#161210]"
                >
                  <Field className="flex flex-col gap-1.5">
                    <FieldLabel className="text-xs font-bold text-[#6E635F] dark:text-[#A69C98]">
                      {isAr ? 'عبارة التشغيل الصوتية' : 'Spoken trigger'}
                    </FieldLabel>
                    <GlassInput
                      size="md"
                      clearable={false}
                      value={snipTrigger}
                      onValueChange={setSnipTrigger}
                      placeholder={isAr ? 'مثال: إيميلي أو عنواني' : 'e.g. my email or calendar link'}
                      className="w-full"
                    />
                  </Field>

                  <div className="flex flex-col gap-1.5">
                    <label
                      htmlFor="sawt-snippet-expansion"
                      className="text-xs font-bold text-[#6E635F] dark:text-[#A69C98]"
                    >
                      {isAr ? 'النص الكامل المُدرج (يدعم عدة أسطر)' : 'Expanded text (supports multiple lines)'}
                    </label>
                    <textarea
                      id="sawt-snippet-expansion"
                      rows={3}
                      value={snipExpansion}
                      onChange={(e) => setSnipExpansion(e.target.value)}
                      placeholder={
                        isAr
                          ? 'مثال: السلام عليكم، يعطيك العافية…'
                          : 'e.g. Best regards,\nAziz — aziz@sawtstudio.dev'
                      }
                      className="w-full rounded-xl border border-black/12 bg-[#FAF8F7] px-3.5 py-2.5 text-sm text-[#14100E] placeholder:text-[#8E837E] focus:border-[#FF421C] focus:outline-none dark:border-white/14 dark:bg-[#0E0B0A] dark:text-white"
                    />
                  </div>

                  <div className="flex justify-end">
                    <GlassButton
                      type="submit"
                      size="md"
                      material="tinted"
                      className="bg-[#FF421C] text-white"
                      disabled={!snipTrigger.trim() || !snipExpansion.trim()}
                      icon={<HugeiconsIcon icon={Add01Icon} />}
                    >
                      {isAr ? 'حفظ المختصر' : 'Save Snippet'}
                    </GlassButton>
                  </div>
                </form>

                <div className="space-y-2.5">
                  {cfg.snippets.length === 0 ? (
                    <div className="rounded-2xl border border-black/8 bg-[#FFFFFF] p-8 text-center text-sm text-[#6E635F] dark:border-white/10 dark:bg-[#161210] dark:text-[#A69C98]">
                      {isAr ? 'لا توجد مختصرات صوتية بعد.' : 'No voice snippets added yet.'}
                    </div>
                  ) : (
                    cfg.snippets.map((snip) => (
                      <div
                        key={snip.id}
                        className="flex items-start justify-between gap-3 rounded-2xl border border-black/8 bg-[#FFFFFF] p-4 dark:border-white/10 dark:bg-[#161210]"
                      >
                        <div className="min-w-0 flex-1 space-y-1.5">
                          <span className="inline-flex items-center gap-1.5 rounded-full bg-[#FF421C]/14 px-2.5 py-0.5 text-xs font-bold text-[#FF421C]">
                            <HugeiconsIcon icon={FlashIcon} size={12} />
                            {snip.trigger}
                          </span>
                          <p dir="auto" className="whitespace-pre-wrap text-sm leading-relaxed">
                            {snip.expansion}
                          </p>
                        </div>
                        <GlassButton
                          size="sm"
                          material="tinted"
                          className="w-8 shrink-0 !px-0 bg-black/6 text-[#14100E] dark:bg-white/10 dark:text-white"
                          aria-label={isAr ? 'حذف المختصر' : 'Delete snippet'}
                          icon={<HugeiconsIcon icon={Delete02Icon} />}
                          onClick={() => void handleRemoveSnippet(snip.id)}
                        />
                      </div>
                    ))
                  )}
                </div>
              </div>
            )}

            {/* ============================================================= */}
            {/* TAB 4: STYLE (Clean vs Verbatim, Language, Paste Switches)    */}
            {/* ============================================================= */}
            {tab === 'style' && (
              <div className="space-y-5">
                <div>
                  <h1 className="text-xl font-extrabold tracking-tight">
                    {isAr ? 'الأسلوب ولغة التفريغ' : 'Dictation Style & Language'}
                  </h1>
                  <p className="mt-0.5 text-xs text-[#6E635F] dark:text-[#A69C98]">
                    {isAr
                      ? 'تحكم في تنظيف الحشو، لغة التفريغ، وسلوك اللصق وحفظ الصوت المحلي.'
                      : 'Control filler cleanup, recognition language, auto-paste, and local audio recovery.'}
                  </p>
                </div>

                <div className="space-y-5 rounded-2xl border border-black/8 bg-[#FFFFFF] p-5 dark:border-white/10 dark:bg-[#161210]">
                  <div className="space-y-2">
                    <div className="text-xs font-bold text-[#6E635F] dark:text-[#A69C98]">
                      {isAr ? 'أسلوب صياغة النص' : 'Formatting Style'}
                    </div>
                    <GlassTabs
                      aria-label={isAr ? 'أسلوب الصياغة' : 'Formatting Style'}
                      size="md"
                      value={cfg.style}
                      onValueChange={(v) => void patchConfig({ style: v as 'clean' | 'verbatim' })}
                      highlightClassName={TAB_HIGHLIGHT}
                      options={[
                        {
                          value: 'clean',
                          label: isAr ? 'نظيف (إزالة اممم / الحشو)' : 'Clean (remove fillers)',
                        },
                        {
                          value: 'verbatim',
                          label: isAr ? 'حرفي (كما نطقت بالضبط)' : 'Verbatim (word-for-word)',
                        },
                      ]}
                    />
                  </div>

                  {/* Live Style + Dictionary Before/After Preview */}
                  <div className="grid grid-cols-1 gap-3 rounded-xl border border-black/8 bg-[#FAF8F7] p-4 sm:grid-cols-2 dark:border-white/10 dark:bg-[#0E0B0A]">
                    <div>
                      <div className="text-[11px] font-semibold text-[#6E635F] dark:text-[#A69C98]">
                        {isAr ? 'النطق الخام' : 'Spoken input'}
                      </div>
                      <p dir="auto" className="mt-1 text-xs leading-relaxed opacity-75">
                        {styleDemoOutput.raw}
                      </p>
                    </div>
                    <div>
                      <div className="text-[11px] font-semibold text-[#FF421C]">
                        {isAr ? 'الناتج بعد المعالجة المحلية' : 'Local processed output'}
                      </div>
                      <p dir="auto" className="mt-1 text-xs font-semibold leading-relaxed">
                        {styleDemoOutput.processed}
                      </p>
                    </div>
                  </div>

                  {/* 48px GlassSelect row for Transcription Language */}
                  <div>
                    <GlassSelect
                      label={isAr ? 'لغة التفريغ الصوتي' : 'Transcription Language'}
                      value={cfg.language}
                      onValueChange={(val) => {
                        if (val) void patchConfig({ language: val })
                      }}
                      className="w-full"
                      options={LANGUAGES.map((l) => ({
                        value: l.value,
                        label: isAr ? l.ar : l.en,
                      }))}
                    />
                  </div>

                  <div className="flex flex-col items-start gap-4 border-t border-black/8 pt-4 dark:border-white/10">
                    <Switch
                      checked={cfg.autoPaste}
                      onChange={(v) => void patchConfig({ autoPaste: v })}
                      color="#FF421C"
                      label={isAr ? 'اللصق التلقائي مكان المؤشر' : 'Auto-paste at active cursor'}
                      description={
                        isAr
                          ? 'إدراج النص مباشرة في التطبيق النشط بمجرد إنهاء الكلام.'
                          : 'Insert transcribed text directly into the focused app as soon as you finish.'
                      }
                    />
                    <Switch
                      checked={cfg.restoreClipboard}
                      onChange={(v) => void patchConfig({ restoreClipboard: v })}
                      color="#FF421C"
                      label={isAr ? 'الحفاظ على الحافظة الأصلية' : 'Preserve original clipboard'}
                      description={
                        isAr
                          ? 'إرجاع ما كنت قد نسخته سابقاً فور انتهاء اللصق التلقائي.'
                          : 'Restore whatever you previously copied immediately after auto-paste.'
                      }
                    />
                    <Switch
                      checked={cfg.saveAudioBackup}
                      onChange={(v) => void patchConfig({ saveAudioBackup: v })}
                      color="#FF421C"
                      label={isAr ? 'حفظ نسخة صوتية احتياطية (WAV)' : 'Save local audio backup (WAV)'}
                      description={
                        isAr
                          ? 'يتيح إعادة التفريغ لاحقاً بنموذج أقوى دون فقدان أي إملاء.'
                          : 'Enables one-click re-transcription with a stronger model without losing audio.'
                      }
                    />
                  </div>
                </div>
              </div>
            )}

            {/* ============================================================= */}
            {/* TAB 5: MODELS (Offline GGUF Catalog & Real Progress)          */}
            {/* ============================================================= */}
            {tab === 'models' && (
              <div className="space-y-5">
                <div className="flex flex-wrap items-center justify-between gap-3">
                  <div>
                    <h1 className="text-xl font-extrabold tracking-tight">
                      {isAr ? 'النماذج المحلية (GGUF)' : 'Local Offline Models (GGUF)'}
                    </h1>
                    <p className="mt-0.5 text-xs text-[#6E635F] dark:text-[#A69C98]">
                      {isAr
                        ? 'تعمل محلياً بالكامل عبر محرك transcribe.cpp v0.6.0 دون إرسال أي صوت للسحابة.'
                        : 'Runs 100% locally via transcribe.cpp v0.6.0 — zero audio ever leaves your machine.'}
                    </p>
                  </div>
                  <div className="flex flex-wrap items-center gap-2">
                    <span
                      className={`inline-flex items-center gap-1.5 rounded-full border px-3 py-1 text-xs font-bold ${
                        snap.runtimeReady
                          ? 'border-emerald-500/35 bg-emerald-500/12 text-emerald-700 dark:text-emerald-300'
                          : 'border-[#FF421C]/35 bg-[#FF421C]/10 text-[#FF421C]'
                      }`}
                    >
                      <HugeiconsIcon icon={CpuIcon} size={14} />
                      {snap.runtimeReady
                        ? isAr
                          ? 'المحرك جاهز (v0.6.0)'
                          : 'Engine Ready (v0.6.0)'
                        : isAr
                          ? 'سيُحمّل المحرك تلقائياً (18 MB)'
                          : 'Engine auto-installs (18 MB)'}
                    </span>
                    <span className="inline-flex items-center gap-1.5 rounded-full border border-emerald-500/35 bg-emerald-500/12 px-3 py-1 text-xs font-bold text-emerald-700 dark:text-emerald-300">
                      <HugeiconsIcon icon={Shield01Icon} size={14} />
                      {isAr ? 'خصوصية محلية 100%' : '100% Private & Local'}
                    </span>
                  </div>
                </div>

                {downloadError && (
                  <div className="flex flex-wrap items-center justify-between gap-3 rounded-2xl border border-red-500/40 bg-red-500/10 px-4 py-3 text-xs text-red-700 dark:text-red-300">
                    <div className="min-w-0 flex-1 space-y-0.5">
                      <div className="font-bold">
                        {isAr ? 'تعذر إكمال التحميل أو تشغيل المحرك' : 'Download or Engine Load Failed'}
                      </div>
                      <p className="break-words opacity-90">{downloadError.message}</p>
                    </div>
                    <div className="flex shrink-0 items-center gap-2">
                      <GlassButton
                        size="sm"
                        material="tinted"
                        className="bg-[#FF421C] text-white"
                        disabled={downloadingModelId !== null}
                        onClick={() => void handleDownloadModel(downloadError.modelId)}
                      >
                        {isAr ? 'إعادة المحاولة' : 'Retry'}
                      </GlassButton>
                      <button
                        type="button"
                        onClick={() => setDownloadError(null)}
                        className="cursor-pointer rounded-full px-2 py-1 text-[11px] font-semibold opacity-75 hover:opacity-100"
                      >
                        {isAr ? 'إخفاء' : 'Dismiss'}
                      </button>
                    </div>
                  </div>
                )}

                <div className="grid grid-cols-1 gap-4 md:grid-cols-2">
                  {snap.models.map((m) => {
                    const isThisDownloading = downloadingModelId === m.id
                    const isThisActivating = activatingModelId === m.id
                    const progressForThis = dlProgress?.modelId === m.id ? dlProgress : null
                    return (
                      <div
                        key={m.id}
                        className={`flex flex-col justify-between rounded-2xl border p-5 ${
                          m.loaded
                            ? 'border-[#FF421C]/70 bg-[#FFFFFF] dark:bg-[#1B1210]'
                            : 'border-black/8 bg-[#FFFFFF] dark:border-white/10 dark:bg-[#161210]'
                        }`}
                      >
                        <div>
                          <div className="flex items-start justify-between gap-2">
                            <h2 className="text-sm font-extrabold">
                              {isAr ? m.nameAr : m.nameEn}
                            </h2>
                            <span
                              dir="ltr"
                              className="sawt-mono shrink-0 rounded-full bg-[#FF421C]/14 px-2.5 py-0.5 text-xs font-bold text-[#FF421C]"
                            >
                              {m.sizeMb} MB
                            </span>
                          </div>
                          <p className="mt-1.5 text-xs leading-relaxed text-[#6E635F] dark:text-[#A69C98]">
                            {isAr ? m.descAr : m.descEn}
                          </p>

                          {progressForThis && (
                            <div className="mt-3.5">
                              <div className="h-2 overflow-hidden rounded-full bg-black/10 dark:bg-white/10">
                                <div
                                  className="h-full bg-[#FF421C] transition-all duration-200"
                                  style={{ width: `${Math.max(2, progressForThis.percent)}%` }}
                                />
                              </div>
                              <div className="mt-1.5 flex items-center justify-between gap-2 text-[11px] text-[#6E635F] dark:text-[#A69C98]">
                                <span className="truncate">
                                  {formatDownloadStage(progressForThis.stage, isAr)}
                                </span>
                                <span dir="ltr" className="sawt-mono shrink-0 font-semibold text-[#FF421C]">
                                  {progressForThis.percent.toFixed(0)}%
                                  {progressForThis.totalMb && progressForThis.totalMb > 0
                                    ? ` · ${(progressForThis.downloadedMb ?? 0).toFixed(0)}/${progressForThis.totalMb.toFixed(0)} MB`
                                    : ''}
                                </span>
                              </div>
                            </div>
                          )}
                        </div>

                        <div className="mt-4 flex items-center gap-2 pt-2">
                          {m.loaded ? (
                            <span className="inline-flex h-10 items-center rounded-full border border-[#FF421C]/40 bg-[#FF421C]/14 px-3.5 text-xs font-bold text-[#FF421C]">
                              {isAr ? 'نشط وجاهز ✓' : 'Active ✓'}
                            </span>
                          ) : m.downloaded && snap.runtimeReady ? (
                            <GlassButton
                              size="md"
                              material="tinted"
                              className="bg-[#14100E] text-white dark:bg-white dark:text-[#0E0B0A]"
                              disabled={isThisActivating || downloadingModelId !== null}
                              onClick={() => void handleLoadModel(m.id)}
                            >
                              {isThisActivating
                                ? isAr
                                  ? 'جاري التفعيل…'
                                  : 'Activating…'
                                : isAr
                                  ? 'تفعيل'
                                  : 'Activate'}
                            </GlassButton>
                          ) : (
                            <GlassButton
                              size="md"
                              material="tinted"
                              className="bg-[#FF421C] text-white"
                              disabled={downloadingModelId !== null}
                              icon={<HugeiconsIcon icon={Download01Icon} />}
                              onClick={() => void handleDownloadModel(m.id)}
                            >
                              {isThisDownloading
                                ? isAr
                                  ? 'جاري التحميل…'
                                  : 'Downloading…'
                                : m.downloaded && !snap.runtimeReady
                                  ? isAr
                                    ? 'تثبيت المحرك وتفعيل'
                                    : 'Install Engine & Activate'
                                  : isAr
                                    ? 'تحميل النموذج'
                                    : 'Download'}
                            </GlassButton>
                          )}

                          {m.downloaded && (
                            <GlassButton
                              size="md"
                              material="tinted"
                              className="bg-black/7 text-[#14100E] dark:bg-white/10 dark:text-white"
                              disabled={downloadingModelId !== null || activatingModelId !== null}
                              onClick={() => void desktopApi.deleteModel(m.id).then(setSnap)}
                            >
                              {isAr ? 'حذف' : 'Delete'}
                            </GlassButton>
                          )}
                        </div>
                      </div>
                    )
                  })}
                </div>
              </div>
            )}

            {/* ============================================================= */}
            {/* TAB 6: APPEARANCE & SETTINGS (Live Pill Stage + Optics)       */}
            {/* ============================================================= */}
            {tab === 'appearance' && (
              <div className="space-y-5">
                <div className="flex flex-wrap items-center justify-between gap-3">
                  <div>
                    <h1 className="text-xl font-extrabold tracking-tight">
                      {isAr ? 'المظهر وإعدادات شريط التدفق' : 'Flow Bar Appearance & Settings'}
                    </h1>
                    <p className="mt-0.5 text-xs text-[#6E635F] dark:text-[#A69C98]">
                      {isAr
                        ? 'خصّص زجاج Liquid Glass، الحجم، النوم المؤقت 15 دقيقة، والخصوصية بشكل فوري.'
                        : 'Tune real WebGL2 Liquid Glass optics, scale, 15-minute snooze, hotkey, and capture privacy live.'}
                    </p>
                  </div>

                  <GlassButton
                    size="md"
                    material="tinted"
                    className="bg-black/7 text-[#14100E] dark:bg-white/10 dark:text-white"
                    onClick={() => void desktopApi.showOverlayPreview(previewState)}
                  >
                    {isAr ? 'اختبار على سطح المكتب' : 'Test Native Overlay'}
                  </GlassButton>
                </div>

                {/* Live Interactive Liquid Glass Pill Preview Stage */}
                <section className="space-y-3 rounded-2xl border border-black/8 bg-[#FFFFFF] p-4 dark:border-white/10 dark:bg-[#161210]">
                  <PillPreviewStage
                    cfg={cfg}
                    resolvedDark={resolvedDark}
                    previewState={previewState}
                    isAr={isAr}
                    onPreviewStateChange={setPreviewState}
                  />

                  <div className="flex flex-wrap items-center justify-between gap-2">
                    <span className="text-xs font-bold text-[#6E635F] dark:text-[#A69C98]">
                      {isAr ? 'حالة المعاينة:' : 'Preview state:'}
                    </span>
                    <GlassTabs
                      aria-label={isAr ? 'حالة معاينة الشريط' : 'Pill preview state'}
                      size="sm"
                      value={previewState}
                      onValueChange={(v) => setPreviewState(v as PillStatus)}
                      highlightClassName={TAB_HIGHLIGHT}
                      options={[
                        { value: 'idle', label: isAr ? 'مصغّر' : 'Micro' },
                        { value: 'recording', label: isAr ? 'استماع' : 'Listen' },
                        { value: 'transcribing', label: isAr ? 'تفريغ' : 'Think' },
                        { value: 'done', label: isAr ? 'تم' : 'Done' },
                        { value: 'snoozed', label: isAr ? 'نوم' : 'Sleep' },
                      ]}
                    />
                  </div>
                </section>

                {/* Genuine WebGL2 Liquid Glass Optics Sliders */}
                <section className="space-y-5 rounded-2xl border border-black/8 bg-[#FFFFFF] p-5 dark:border-white/10 dark:bg-[#161210]">
                  <h2 className="text-sm font-extrabold">
                    {isAr ? 'إعدادات الزجاج السائل (WebGL2 Liquid Glass)' : 'Liquid Glass Optics (WebGL2)'}
                  </h2>

                  <div className="grid grid-cols-1 gap-3.5 md:grid-cols-3">
                    <div
                      data-testid="desktop-slider-blur"
                      className="rounded-xl border border-black/6 bg-[#FAF8F7] p-3.5 dark:border-white/8 dark:bg-[#0E0B0A]"
                    >
                      <RangeSlider
                        label={isAr ? 'الضبابية (Blur)' : 'Blur'}
                        min={0}
                        max={100}
                        step={1}
                        value={cfg.pillBlur}
                        onChange={(v) => void patchConfig({ pillBlur: Math.round(v) })}
                        color="#FF421C"
                        startIcon="minus"
                        endIcon="plus"
                        showValue
                      />
                    </div>
                    <div
                      data-testid="desktop-slider-opacity"
                      className="rounded-xl border border-black/6 bg-[#FAF8F7] p-3.5 dark:border-white/8 dark:bg-[#0E0B0A]"
                    >
                      <RangeSlider
                        label={isAr ? 'الشفافية (Opacity)' : 'Opacity'}
                        min={15}
                        max={95}
                        step={1}
                        value={cfg.pillOpacity}
                        onChange={(v) => void patchConfig({ pillOpacity: Math.round(v) })}
                        color="#FF421C"
                        startIcon="moon"
                        endIcon="sun"
                        showValue
                      />
                    </div>
                    <div
                      data-testid="desktop-slider-refraction"
                      className="rounded-xl border border-black/6 bg-[#FAF8F7] p-3.5 dark:border-white/8 dark:bg-[#0E0B0A]"
                    >
                      <RangeSlider
                        label={isAr ? 'الانكسار (Refraction)' : 'Refraction'}
                        min={0}
                        max={100}
                        step={1}
                        value={cfg.pillRefraction}
                        onChange={(v) => void patchConfig({ pillRefraction: Math.round(v) })}
                        color="#FF421C"
                        startIcon="minus"
                        endIcon="sparkle"
                        showValue
                      />
                    </div>
                  </div>

                  <div className="grid grid-cols-1 gap-4 border-t border-black/8 pt-4 md:grid-cols-2 dark:border-white/10">
                    <div className="space-y-2">
                      <div className="text-xs font-bold text-[#6E635F] dark:text-[#A69C98]">
                        {isAr ? 'حجم الشريط العائم' : 'Flow Bar Scale'}
                      </div>
                      <GlassTabs
                        aria-label={isAr ? 'حجم الشريط العائم' : 'Flow Bar Scale'}
                        size="md"
                        value={cfg.pillScale}
                        onValueChange={(v) => void patchConfig({ pillScale: v as PillScale })}
                        highlightClassName={TAB_HIGHLIGHT}
                        options={[
                          { value: 'compact', label: isAr ? 'صغير' : 'Compact' },
                          { value: 'normal', label: isAr ? 'متوسط' : 'Normal' },
                          { value: 'large', label: isAr ? 'كبير' : 'Large' },
                        ]}
                      />
                    </div>

                    <div className="space-y-2">
                      <div className="text-xs font-bold text-[#6E635F] dark:text-[#A69C98]">
                        {isAr ? 'نمط الزجاج' : 'Glass Preset'}
                      </div>
                      <GlassTabs
                        aria-label={isAr ? 'نمط الزجاج' : 'Glass Preset'}
                        size="md"
                        value={cfg.pillStyle}
                        onValueChange={(v) => void patchConfig({ pillStyle: v as PillStyle })}
                        highlightClassName={TAB_HIGHLIGHT}
                        options={[
                          { value: 'auto', label: isAr ? 'تلقائي' : 'Auto' },
                          { value: 'clear', label: isAr ? 'صافي' : 'Clear' },
                          { value: 'obsidian', label: isAr ? 'داكن' : 'Obsidian' },
                          { value: 'vermilion', label: isAr ? 'قرمزي' : 'Vermilion' },
                        ]}
                      />
                    </div>
                  </div>
                </section>

                {/* Snooze (15 min default) & Position Controls */}
                <section className="space-y-4 rounded-2xl border border-black/8 bg-[#FFFFFF] p-5 dark:border-white/10 dark:bg-[#161210]">
                  <div className="flex flex-wrap items-center justify-between gap-2">
                    <div>
                      <h2 className="text-sm font-extrabold">
                        {isAr ? 'وضع النوم المؤقت (Snooze) والموضع' : 'Temporary Sleep (Snooze) & Position'}
                      </h2>
                      <p className="mt-0.5 text-xs text-[#6E635F] dark:text-[#A69C98]">
                        {isSnoozed
                          ? isAr
                            ? `الشريط مخفي حالياً — يعود بعد ${formatCountdown(cfg.snoozeUntilMs, nowMs)}`
                            : `Flow Bar is snoozed — auto-wakes in ${formatCountdown(cfg.snoozeUntilMs, nowMs)}`
                          : isAr
                            ? 'أخفِ الشريط مؤقتاً لمدة 15 دقيقة دون إغلاق التطبيق أو تعطيل الاختصار.'
                            : 'Temporarily hide the Flow Bar for 15 minutes without quitting or disabling your hotkey.'}
                      </p>
                    </div>
                  </div>

                  <div className="space-y-2">
                    <div className="text-xs font-bold text-[#6E635F] dark:text-[#A69C98]">
                      {isAr ? 'مدة النوم الافتراضية' : 'Default Snooze Duration'}
                    </div>
                    <GlassTabs
                      aria-label={isAr ? 'مدة النوم الافتراضية' : 'Default Snooze Duration'}
                      size="md"
                      value={String(cfg.snoozeDurationMin || 15)}
                      onValueChange={(v) => void patchConfig({ snoozeDurationMin: Number(v) })}
                      highlightClassName={TAB_HIGHLIGHT}
                      options={[
                        { value: '10', label: isAr ? '10 د' : '10m' },
                        { value: '15', label: isAr ? '15 د' : '15m' },
                        { value: '30', label: isAr ? '30 د' : '30m' },
                        { value: '60', label: isAr ? '60 د' : '60m' },
                      ]}
                    />
                  </div>

                  {/* Uniform 40px (md) button row with gap-2 (>= 8px prevents WebGL2 button melting!) */}
                  <div className="flex flex-wrap items-center gap-2 pt-1">
                    <GlassButton
                      data-testid="desktop-snooze-15m"
                      size="md"
                      material="tinted"
                      className="bg-[#14100E] text-white dark:bg-white/12 dark:text-white"
                      icon={<HugeiconsIcon icon={Moon02Icon} />}
                      onClick={() => void handleSnooze(cfg.snoozeDurationMin || 15)}
                    >
                      {isAr
                        ? `إخفاء لمدة ${cfg.snoozeDurationMin || 15} دقيقة`
                        : `Sleep ${cfg.snoozeDurationMin || 15} min`}
                    </GlassButton>

                    <GlassButton
                      data-testid="desktop-wake-now"
                      size="md"
                      material="tinted"
                      className={
                        isSnoozed
                          ? 'bg-[#FF421C] text-white'
                          : 'bg-black/7 text-[#14100E] dark:bg-white/10 dark:text-white'
                      }
                      icon={<HugeiconsIcon icon={Sun01Icon} />}
                      onClick={() => void handleWake()}
                    >
                      {isSnoozed
                        ? isAr
                          ? `استيقاظ الآن (${formatCountdown(cfg.snoozeUntilMs, nowMs)})`
                          : `Wake Now (${formatCountdown(cfg.snoozeUntilMs, nowMs)})`
                        : isAr
                          ? 'استيقاظ الآن'
                          : 'Wake Now'}
                    </GlassButton>

                    <GlassButton
                      size="md"
                      material="tinted"
                      className="bg-black/7 text-[#14100E] dark:bg-white/10 dark:text-white"
                      icon={<HugeiconsIcon icon={RotateClockwiseIcon} />}
                      onClick={() => void handleResetPosition()}
                    >
                      {isAr ? 'إعادة التوسيط' : 'Reset Position'}
                    </GlassButton>

                    <GlassButton
                      size="md"
                      material="tinted"
                      className="bg-black/7 text-[#14100E] dark:bg-white/10 dark:text-white"
                      onClick={() => void handleResetAppearanceDefaults()}
                    >
                      {isAr ? 'استعادة الافتراضي' : 'Reset Defaults'}
                    </GlassButton>
                  </div>
                </section>

                {/* Theme, Hotkey, Trigger Mode & Privacy Switches */}
                <section className="space-y-5 rounded-2xl border border-black/8 bg-[#FFFFFF] p-5 dark:border-white/10 dark:bg-[#161210]">
                  <div className="grid grid-cols-1 gap-4 md:grid-cols-2">
                    <div className="space-y-2">
                      <div className="text-xs font-bold text-[#6E635F] dark:text-[#A69C98]">
                        {isAr ? 'مظهر التطبيق' : 'App Theme'}
                      </div>
                      <GlassTabs
                        aria-label={isAr ? 'مظهر التطبيق' : 'App Theme'}
                        size="md"
                        value={cfg.theme}
                        onValueChange={(v) => void patchConfig({ theme: v as ThemeMode })}
                        highlightClassName={TAB_HIGHLIGHT}
                        options={[
                          { value: 'dark', label: isAr ? 'داكن' : 'Dark' },
                          { value: 'light', label: isAr ? 'فاتح' : 'Light' },
                          { value: 'system', label: isAr ? 'النظام' : 'System' },
                        ]}
                      />
                    </div>

                    <div className="space-y-2">
                      <div className="text-xs font-bold text-[#6E635F] dark:text-[#A69C98]">
                        {isAr ? 'طريقة تفعيل الاختصار' : 'Trigger Mode'}
                      </div>
                      <GlassTabs
                        aria-label={isAr ? 'طريقة التفعيل' : 'Trigger Mode'}
                        size="md"
                        value={cfg.triggerMode}
                        onValueChange={(v) => void patchConfig({ triggerMode: v as 'toggle' | 'hold' })}
                        highlightClassName={TAB_HIGHLIGHT}
                        options={[
                          { value: 'toggle', label: isAr ? 'ضغطتان (Toggle)' : 'Toggle' },
                          { value: 'hold', label: isAr ? 'ضغط مستمر (Hold)' : 'Hold-to-Talk' },
                        ]}
                      />
                    </div>
                  </div>

                  {/* Dedicated 48px GlassSelect row for Global Hotkey */}
                  <div>
                    <GlassSelect
                      label={isAr ? 'اختصار الإملاء العالمي' : 'Global Dictation Hotkey'}
                      value={cfg.hotkey}
                      onValueChange={(val) => {
                        if (val) void patchConfig({ hotkey: val })
                      }}
                      className="w-full"
                      options={HOTKEYS.map((hk) => ({
                        value: hk.value,
                        label: isAr ? hk.ar : hk.en,
                      }))}
                    />
                  </div>

                  <div className="flex flex-col items-start gap-4 border-t border-black/8 pt-4 dark:border-white/10">
                    <Switch
                      checked={cfg.showFlowBarAlways}
                      onChange={(v) => void patchConfig({ showFlowBarAlways: v })}
                      color="#FF421C"
                      label={isAr ? 'إظهار شريط التدفق المصغّر دائماً' : 'Always show resting Flow Bar'}
                      description={
                        isAr
                          ? 'يبقي الشريط الرفيع (52×12) جاهزاً للنقر أو السحب في أسفل الشاشة.'
                          : 'Keeps the sleek compact micro-bar ready at the edge for click-to-talk or drag.'
                      }
                    />
                    <Switch
                      checked={cfg.hideInScreenCapture}
                      onChange={(v) => void handleToggleCapturePrivacy(v)}
                      color="#FF421C"
                      label={isAr ? 'إخفاء الشريط في تصوير ومشاركة الشاشة' : 'Hide Flow Bar in screen capture'}
                      description={
                        isAr
                          ? 'يمنع ظهور الشريط العائم في Zoom وOBS ومشاركة الشاشة (Windows / macOS).'
                          : 'Excludes the floating Flow Bar from screen shares and recordings (Windows / macOS).'
                      }
                    />
                    <Switch
                      checked={cfg.soundEnabled}
                      onChange={(v) => void patchConfig({ soundEnabled: v })}
                      color="#FF421C"
                      label={isAr ? 'نغمات صوتية هادئة عند البدء والإدراج' : 'Subtle audio feedback chimes'}
                      description={
                        isAr
                          ? 'صوت خفيف جداً لتأكيد بدء الاستماع وإدراج النص.'
                          : 'Soft tones when starting dictation, inserting text, or snoozing.'
                      }
                    />
                  </div>
                </section>
              </div>
            )}
          </div>
        </main>
      </div>
    </GlassSurfaceProvider>
  )
}

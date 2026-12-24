import { useEffect, useMemo, useState } from 'react'
import { HugeiconsIcon } from '@hugeicons/react'
import {
  CheckmarkCircle02Icon,
  Copy01Icon,
  Delete02Icon,
  Download01Icon,
  Mic01Icon,
  Moon02Icon,
  RefreshIcon,
  Search01Icon,
  StopIcon,
  Sun01Icon,
  Undo02Icon,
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
import { GlassInput } from '@/components/liquid-glass/glass-input'
import { GlassSelect } from '@/components/liquid-glass/glass-select'
import { GlassToaster, toast } from '@/components/liquid-glass/glass-toast'
import { Switch } from '@/components/liquid-glass/controls/Switch'
import { desktopApi, PREVIEW_SNAPSHOT } from '@/tauriBridge'
import type { AppConfig, AppSnapshot, DownloadProgressPayload } from '@/types'

type NavTab = 'home' | 'vault' | 'models' | 'settings'

const LANGUAGES = [
  { value: 'auto', ar: 'تحديد تلقائي للغة (14 لغة · عربي + إنجليزي)', en: 'Auto-detect (14 languages · AR + EN)' },
  { value: 'ar', ar: 'العربية (سعودي / خليجي / فصحى)', en: 'Arabic (Saudi / Gulf / MSA)' },
  { value: 'en', ar: 'الإنجليزية (English)', en: 'English' },
  { value: 'fr', ar: 'الفرنسية (Français)', en: 'French' },
  { value: 'de', ar: 'الألمانية (Deutsch)', en: 'German' },
  { value: 'es', ar: 'الإسبانية (Español)', en: 'Spanish' },
  { value: 'tr', ar: 'التركية / غيرها (استخدم Auto)', en: 'Other (Use Auto)' },
]

function SawtMark() {
  return (
    <svg width="32" height="32" viewBox="0 0 36 36" fill="none" aria-hidden="true" className="shrink-0">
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
  const [snap, setSnap] = useState<AppSnapshot>(PREVIEW_SNAPSHOT)
  const [tab, setTab] = useState<NavTab>('home')
  const [search, setSearch] = useState('')
  const [dlProgress, setDlProgress] = useState<DownloadProgressPayload | null>(null)
  const [busyEntryId, setBusyEntryId] = useState<string | null>(null)

  const cfg = snap.config
  const isAr = cfg.uiLang === 'ar'
  const theme = cfg.theme

  useEffect(() => {
    document.documentElement.lang = cfg.uiLang
    document.documentElement.dir = isAr ? 'rtl' : 'ltr'
  }, [cfg.uiLang, isAr])

  useEffect(() => {
    document.documentElement.classList.toggle('dark', theme === 'dark')
    document.documentElement.setAttribute('data-theme', theme)
    const raf = requestAnimationFrame(() => window.dispatchEvent(new Event('resize')))
    return () => cancelAnimationFrame(raf)
  }, [theme])

  useEffect(() => {
    void desktopApi.getState().then(setSnap)
    let unState: (() => void) | undefined
    let unDl: (() => void) | undefined
    void desktopApi.onState(setSnap).then((u) => {
      unState = u
    })
    void desktopApi.onDownloadProgress((p) => {
      setDlProgress(p.percent >= 100 ? null : p)
    }).then((u) => {
      unDl = u
    })
    return () => {
      unState?.()
      unDl?.()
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

  const filteredHistory = useMemo(() => {
    const q = search.trim().toLowerCase()
    if (!q) return snap.history
    return snap.history.filter((h) => h.text.toLowerCase().includes(q))
  }, [snap.history, search])

  const latest = snap.history[0] ?? null

  const handleDownloadModel = async (modelId: string) => {
    setDlProgress({ modelId, stage: 'starting', percent: 2 })
    try {
      const updated = await desktopApi.downloadModel(modelId)
      setSnap(updated)
      setDlProgress(null)
      toast.success(isAr ? 'تم تحميل النموذج وتشغيله بنجاح!' : 'Model downloaded and loaded!')
    } catch (e) {
      setDlProgress(null)
      toast.error(String(e))
      throw e
    }
  }

  const handleActivateModel = async (modelId: string) => {
    try {
      const updated = await desktopApi.loadModel(modelId)
      setSnap(updated)
      toast.success(isAr ? 'تم تفعيل النموذج' : 'Model activated')
    } catch (e) {
      toast.error(String(e))
    }
  }

  const handleCopy = async (text: string) => {
    await desktopApi.copyText(text)
    toast.success(isAr ? 'تم نسخ النص إلى الحافظة' : 'Copied to clipboard')
  }

  const handleRepaste = async (text: string) => {
    await desktopApi.repasteText(text)
    toast.success(isAr ? 'تمت إعادة اللصق' : 'Re-pasted into active app')
  }

  const handleUndo = async () => {
    await desktopApi.undoLastPaste()
    toast.info(isAr ? 'تم إرسال أمر التراجع (Undo)' : 'Undo triggered')
  }

  const handleRetranscribe = async (id: string) => {
    setBusyEntryId(id)
    try {
      const updated = await desktopApi.retranscribeEntry(id)
      setSnap(updated)
      toast.success(isAr ? 'تمت إعادة التفريغ من النسخة الصوتية' : 'Re-transcribed from audio backup')
    } catch (e) {
      toast.error(String(e))
    } finally {
      setBusyEntryId(null)
    }
  }

  return (
    <GlassSurfaceProvider key={theme} surface="hybrid">
      <div className="sawt-canvas-bg grid min-h-dvh grid-rows-[auto_minmax(0,1fr)] overflow-x-clip lg:h-dvh lg:overflow-hidden">
        {/* Top Bar — uniform 40px (md) controls */}
        <header className="flex flex-wrap items-center justify-between gap-2 px-4 py-2.5 sm:px-6 lg:h-16">
          <div className="flex items-center gap-3">
            <SawtMark />
            <div className="flex flex-col leading-tight">
              <div className="flex items-center gap-2">
                <span className="text-[15px] font-bold tracking-tight">
                  {isAr ? 'صَوت فلو' : 'Sawt Flow'}
                </span>
                <span className="inline-flex items-center gap-1.5 rounded-full border border-[var(--border-hairline)] bg-[var(--surface-panel)] px-2 py-0.5 text-[11px] font-medium text-[var(--ink-secondary)]">
                  <span
                    className={`h-1.5 w-1.5 rounded-full ${
                      snap.loadedModel ? 'bg-[#16795A]' : 'bg-[#C44D23]'
                    }`}
                  />
                  {snap.loadedModel
                    ? isAr
                      ? 'جاهز للإملاء'
                      : 'Ready to Dictate'
                    : isAr
                      ? 'بانتظار النموذج'
                      : 'Download Model'}
                </span>
              </div>
              <span className="text-[11.5px] text-[var(--ink-secondary)]">
                Cohere Transcribe 2.0 · {isAr ? 'إملاء محلي فوري' : 'Instant Local Dictation'}
              </span>
            </div>
          </div>

          <GlassTabs
            aria-label="Sawt Flow Sections"
            size="md"
            value={tab}
            onValueChange={(v) => setTab(v as NavTab)}
            options={[
              { value: 'home', label: isAr ? 'الرئيسية' : 'Flow' },
              { value: 'vault', label: isAr ? 'سجل الاستعادة' : 'Vault' },
              { value: 'models', label: isAr ? 'النماذج' : 'Models' },
              { value: 'settings', label: isAr ? 'الاختصارات' : 'Hotkeys' },
            ]}
          />

          <GlassButtonGroup size="md" aria-label="Preferences">
            <GlassButtonGroupItem
              aria-label="Switch language"
              onClick={() => void patchConfig({ uiLang: isAr ? 'en' : 'ar' })}
            >
              <span className="px-0.5 text-xs font-semibold">{isAr ? 'EN' : 'عربي'}</span>
            </GlassButtonGroupItem>
            <GlassButtonGroupSeparator />
            <GlassButtonGroupItem
              aria-label="Toggle theme"
              onClick={() => void patchConfig({ theme: theme === 'dark' ? 'light' : 'dark' })}
            >
              <HugeiconsIcon icon={theme === 'dark' ? Sun01Icon : Moon02Icon} />
            </GlassButtonGroupItem>
          </GlassButtonGroup>
        </header>

        {/* Main Scrollable Content */}
        <main className="sawt-scroll min-h-0 overflow-y-auto px-4 pb-6 sm:px-6">
          <div className="mx-auto flex w-full max-w-5xl flex-col gap-4">
            {/* TAB 1: HOME — Start inside the Wispr Flow dictation task */}
            {tab === 'home' && (
              <>
                {/* Hero Floating Glass Dictation Stage */}
                <section className="sawt-hero-field relative overflow-hidden rounded-[28px] border border-[var(--border-hairline)] p-5 sm:p-6">
                  <GlassCard
                    live={snap.isRecording}
                    surface="liquid"
                    blur={4}
                    className="relative z-10 flex w-full flex-col gap-4 rounded-[22px] p-5"
                  >
                    <div className="flex flex-wrap items-center justify-between gap-4">
                      <div className="flex flex-col gap-1">
                        <h1 className="text-lg font-bold tracking-tight sm:text-xl">
                          {isAr
                            ? 'اضغط الاختصار في أي تطبيق وتكلم مباشرة'
                            : 'Press your shortcut in any app and speak'}
                        </h1>
                        <p className="text-xs leading-relaxed opacity-80 sm:text-sm">
                          {isAr
                            ? `اضغط ${cfg.hotkey} مرة ليظهر الشريط العائم وتتكلم، واضغط ${cfg.hotkey} مرة ثانية ليلصق النص فوراً مكان المؤشر.`
                            : `Press ${cfg.hotkey} once to start dictating, and press ${cfg.hotkey} again to insert text right at your cursor.`}
                        </p>
                      </div>

                      <div className="flex items-center gap-2">
                        <GlassButton
                          size="md"
                          material="tinted"
                          className={
                            snap.isRecording
                              ? 'bg-[#C44D23] text-white'
                              : 'bg-[#1C1917] text-white dark:bg-[#C44D23] dark:text-white'
                          }
                          icon={<HugeiconsIcon icon={snap.isRecording ? StopIcon : Mic01Icon} />}
                          iconPosition="start"
                          onClick={() => void desktopApi.toggleDictation()}
                        >
                          {snap.isRecording
                            ? isAr
                              ? 'إيقاف وإدراج'
                              : 'Stop & Insert'
                            : isAr
                              ? 'تجربة الإملاء الآن'
                              : 'Test Dictation'}
                        </GlassButton>
                        <GlassButton
                          size="md"
                          onClick={() => void desktopApi.showOverlayPreview()}
                        >
                          {isAr ? 'معاينة الشريط العائم' : 'Preview Pill'}
                        </GlassButton>
                      </div>
                    </div>

                    {/* Shortcut & Active Model Spec Row */}
                    <div className="grid grid-cols-1 gap-2.5 sm:grid-cols-3">
                      <div className="rounded-2xl border border-current/10 bg-current/[0.04] px-3.5 py-2.5">
                        <span className="text-[11px] opacity-70">
                          {isAr ? 'اختصار الإملاء (Wispr)' : 'Dictation Shortcut'}
                        </span>
                        <div className="mt-1 flex items-center justify-between gap-2">
                          <span dir="ltr" className="sawt-mono text-sm font-bold">
                            {cfg.hotkey}
                          </span>
                          <span className="text-[11px] opacity-75">
                            {cfg.triggerMode === 'toggle'
                              ? isAr
                                ? 'ضغطتين'
                                : 'Toggle'
                              : isAr
                                ? 'ضغط مستمر'
                                : 'Hold'}
                          </span>
                        </div>
                      </div>

                      <div className="rounded-2xl border border-current/10 bg-current/[0.04] px-3.5 py-2.5">
                        <span className="text-[11px] opacity-70">
                          {isAr ? 'استعادة آخر نص / تراجع' : 'Safety Recovery'}
                        </span>
                        <div className="mt-1 flex items-center justify-between gap-2">
                          <span dir="ltr" className="sawt-mono text-sm font-bold">
                            Ctrl+Shift+V
                          </span>
                          <span dir="ltr" className="sawt-mono text-[11px] opacity-75">
                            Undo: Ctrl+Alt+Z
                          </span>
                        </div>
                      </div>

                      <div className="rounded-2xl border border-current/10 bg-current/[0.04] px-3.5 py-2.5">
                        <span className="text-[11px] opacity-70">
                          {isAr ? 'النموذج النشط محلياً' : 'Active Local Model'}
                        </span>
                        <div className="mt-1 flex items-center justify-between gap-2">
                          <span className="truncate text-xs font-bold">
                            {activeModelObj
                              ? isAr
                                ? activeModelObj.nameAr
                                : activeModelObj.nameEn
                              : 'Nano 450M'}
                          </span>
                          <span className="text-[11px] font-semibold text-[#16795A] dark:text-[#4AD1A3]">
                            {activeModelObj?.downloaded
                              ? isAr
                                ? 'جاهز'
                                : 'Ready'
                              : isAr
                                ? 'حمّله الآن'
                                : 'Download'}
                          </span>
                        </div>
                      </div>
                    </div>
                  </GlassCard>
                </section>

                {/* Quick Onboarding Banner if active model not yet downloaded */}
                {activeModelObj && !activeModelObj.downloaded && (
                  <section className="sawt-panel flex flex-wrap items-center justify-between gap-4 rounded-3xl p-5">
                    <div className="flex flex-col gap-1">
                      <h2 className="text-sm font-bold">
                        {isAr
                          ? 'خطوة واحدة فقط: حمّل نموذج Nano الخفيف (335 MB)'
                          : 'One quick step: download Nano 450M (335 MB)'}
                      </h2>
                      <p className="text-xs text-[var(--ink-secondary)]">
                        {isAr
                          ? 'يعمل أوفلاين بالكامل بدون Python ويدعم اللهجة السعودية + الإنجليزي + 14 لغة.'
                          : 'Runs 100% offline with zero Python — Saudi Arabic + English + 14 languages.'}
                      </p>
                    </div>
                    <div dir="ltr">
                      <GlassActionButton
                        size="md"
                        material="tinted"
                        className="bg-[#C44D23] text-white"
                        pendingLabel={
                          dlProgress ? `${Math.round(dlProgress.percent)}%` : isAr ? 'جاري التحميل…' : 'Downloading…'
                        }
                        successLabel={isAr ? 'جاهز!' : 'Ready!'}
                        onAction={() => handleDownloadModel(activeModelObj.id)}
                      >
                        <span dir={isAr ? 'rtl' : 'ltr'}>
                          {isAr ? 'تحميل النموذج الآن' : 'Download Model'}
                        </span>
                      </GlassActionButton>
                    </div>
                  </section>
                )}

                {/* Last Dictation Safety Recovery Card */}
                {latest && (
                  <section className="sawt-panel flex flex-col gap-3 rounded-3xl p-5">
                    <div className="flex flex-wrap items-center justify-between gap-2">
                      <div className="flex items-center gap-2">
                        <span className="text-xs font-semibold text-[var(--ink-secondary)]">
                          {isAr ? 'آخر إملاء محفوظ في شبكة الأمان' : 'Latest Dictation in Safety Vault'}
                        </span>
                        <span dir="ltr" className="sawt-mono text-[11px] text-[#16795A] dark:text-[#4AD1A3]">
                          {latest.durationSec.toFixed(1)}s → {latest.elapsedSec.toFixed(2)}s
                        </span>
                      </div>
                      <div className="flex items-center gap-2">
                        <GlassButton
                          size="sm"
                          icon={<HugeiconsIcon icon={Undo02Icon} />}
                          iconPosition="start"
                          onClick={() => void handleUndo()}
                        >
                          {isAr ? 'تراجع Undo' : 'Undo'}
                        </GlassButton>
                        <GlassButton
                          size="sm"
                          icon={<HugeiconsIcon icon={Copy01Icon} />}
                          iconPosition="start"
                          onClick={() => void handleCopy(latest.text)}
                        >
                          {isAr ? 'نسخ' : 'Copy'}
                        </GlassButton>
                        <GlassButton
                          size="sm"
                          material="tinted"
                          className="bg-[#16795A] text-white"
                          onClick={() => void handleRepaste(latest.text)}
                        >
                          {isAr ? 'إعادة لصق' : 'Re-Paste'}
                        </GlassButton>
                      </div>
                    </div>
                    <p
                      dir="auto"
                      className="rounded-2xl border border-[var(--border-hairline)] bg-[var(--surface-subtle)] p-4 text-[17px] leading-[1.9] font-medium"
                    >
                      {latest.text}
                    </p>
                  </section>
                )}
              </>
            )}

            {/* TAB 2: RECOVERY VAULT — Every dictation + audio backup saved safely */}
            {tab === 'vault' && (
              <section className="sawt-panel flex flex-col gap-4 rounded-3xl p-5">
                <div className="flex flex-wrap items-center justify-between gap-3">
                  <div>
                    <h2 className="text-base font-bold">
                      {isAr ? 'سجل الإملاء الآمن والاستعادة' : 'Dictation Safety & Undo Vault'}
                    </h2>
                    <p className="text-xs text-[var(--ink-secondary)]">
                      {isAr
                        ? 'كل جملة تتكلمها تُحفظ هنا مع تسجيلها الصوتي قبل اللصق — لو ضاع النص أو أخطأ التركيز ترجعه بضغطة.'
                        : 'Every dictation and its audio clip are saved locally before pasting so nothing is ever lost.'}
                    </p>
                  </div>
                  <GlassInput
                    size="md"
                    value={search}
                    onValueChange={setSearch}
                    start={<HugeiconsIcon icon={Search01Icon} />}
                    placeholder={isAr ? 'ابحث في السجل…' : 'Search vault…'}
                    className="w-60"
                  />
                </div>

                <div className="flex flex-col gap-2.5">
                  {filteredHistory.length === 0 ? (
                    <p className="py-10 text-center text-sm text-[var(--ink-muted)]">
                      {isAr ? 'لا توجد إملاءات محفوظة بعد' : 'No saved dictations yet'}
                    </p>
                  ) : (
                    filteredHistory.map((item) => (
                      <article
                        key={item.id}
                        className="flex flex-col gap-3 rounded-2xl border border-[var(--border-hairline)] bg-[var(--surface-subtle)] p-4"
                      >
                        <p dir="auto" className="text-[15.5px] leading-relaxed font-medium">
                          {item.text}
                        </p>
                        <div className="flex flex-wrap items-center justify-between gap-2 border-t border-[var(--border-hairline)] pt-2.5">
                          <span dir="ltr" className="sawt-mono text-[11px] text-[var(--ink-secondary)]">
                            {item.modelId} · {item.durationSec.toFixed(1)}s · {item.elapsedSec.toFixed(2)}s
                          </span>
                          <div className="flex flex-wrap items-center gap-2">
                            <GlassButton
                              size="sm"
                              icon={<HugeiconsIcon icon={Copy01Icon} />}
                              iconPosition="start"
                              onClick={() => void handleCopy(item.text)}
                            >
                              {isAr ? 'نسخ' : 'Copy'}
                            </GlassButton>
                            <GlassButton
                              size="sm"
                              onClick={() => void handleRepaste(item.text)}
                            >
                              {isAr ? 'إعادة لصق' : 'Re-Paste'}
                            </GlassButton>
                            {item.audioPath && (
                              <GlassButton
                                size="sm"
                                disabled={busyEntryId === item.id}
                                icon={<HugeiconsIcon icon={RefreshIcon} />}
                                iconPosition="start"
                                onClick={() => void handleRetranscribe(item.id)}
                              >
                                {busyEntryId === item.id
                                  ? isAr
                                    ? 'جاري…'
                                    : 'Running…'
                                  : isAr
                                    ? 'إعادة تفريغ الصوت'
                                    : 'Re-Transcribe'}
                              </GlassButton>
                            )}
                            <GlassButton
                              size="sm"
                              aria-label="Delete"
                              icon={<HugeiconsIcon icon={Delete02Icon} />}
                              className="w-8 !px-0"
                              onClick={() =>
                                void desktopApi.deleteEntry(item.id).then(setSnap)
                              }
                            />
                          </div>
                        </div>
                      </article>
                    ))
                  )}
                </div>
              </section>
            )}

            {/* TAB 3: MODELS MANAGER — 1-click download from aziz506 Hugging Face GGUF */}
            {tab === 'models' && (
              <section className="sawt-panel flex flex-col gap-4 rounded-3xl p-5">
                <div>
                  <h2 className="text-base font-bold">
                    {isAr ? 'إدارة النماذج المحلية (GGUF)' : 'Local GGUF Models Manager'}
                  </h2>
                  <p className="text-xs text-[var(--ink-secondary)]">
                    {isAr
                      ? 'حمّل النسخة المناسبة لجهازك مرة واحدة فقط من مستودعات aziz506 على Hugging Face واستخدمها بدون إنترنت.'
                      : 'Download once from aziz506 on Hugging Face — runs 100% offline with zero Python.'}
                  </p>
                </div>

                {dlProgress && (
                  <div className="rounded-2xl border border-[#C44D23]/30 bg-[#C44D23]/8 p-3.5">
                    <div className="flex items-center justify-between text-xs font-semibold">
                      <span>
                        {dlProgress.stage === 'runtime'
                          ? isAr
                            ? 'جاري تجهيز محرك التشغيل المحلي…'
                            : 'Installing native engine…'
                          : isAr
                            ? `جاري تحميل النموذج (${dlProgress.modelId})…`
                            : `Downloading ${dlProgress.modelId}…`}
                      </span>
                      <span dir="ltr" className="sawt-mono">
                        {Math.round(dlProgress.percent)}%
                      </span>
                    </div>
                    <div className="mt-2 h-2 w-full overflow-hidden rounded-full bg-black/10 dark:bg-white/10">
                      <div
                        className="h-full rounded-full bg-[#C44D23] transition-[width] duration-200"
                        style={{ width: `${Math.max(4, Math.min(100, dlProgress.percent))}%` }}
                      />
                    </div>
                  </div>
                )}

                <div className="grid grid-cols-1 gap-3 md:grid-cols-2">
                  {snap.models.map((m) => (
                    <div
                      key={m.id}
                      className={`flex flex-col justify-between gap-3 rounded-2xl border p-4 ${
                        m.loaded
                          ? 'border-[#16795A]/45 bg-[#16795A]/6'
                          : 'border-[var(--border-hairline)] bg-[var(--surface-subtle)]'
                      }`}
                    >
                      <div className="flex flex-col gap-1.5">
                        <div className="flex items-center justify-between gap-2">
                          <h3 className="text-sm font-bold">{isAr ? m.nameAr : m.nameEn}</h3>
                          <span dir="ltr" className="sawt-mono rounded-full bg-black/6 px-2 py-0.5 text-[11px] font-semibold dark:bg-white/10">
                            {m.sizeMb >= 1000 ? `${(m.sizeMb / 1024).toFixed(2)} GB` : `${m.sizeMb} MB`}
                          </span>
                        </div>
                        <p className="text-xs leading-relaxed text-[var(--ink-secondary)]">
                          {isAr ? m.descAr : m.descEn}
                        </p>
                      </div>

                      <div className="flex items-center justify-between gap-2 pt-1">
                        {m.loaded ? (
                          <span className="inline-flex items-center gap-1.5 text-xs font-bold text-[#16795A] dark:text-[#4AD1A3]">
                            <HugeiconsIcon icon={CheckmarkCircle02Icon} size={16} />
                            {isAr ? 'نشط ومحمّل' : 'Active & Loaded'}
                          </span>
                        ) : m.downloaded ? (
                          <GlassButton
                            size="md"
                            material="tinted"
                            className="bg-[#1C1917] text-white dark:bg-[#C44D23] dark:text-white"
                            onClick={() => void handleActivateModel(m.id)}
                          >
                            {isAr ? 'تفعيل هذا النموذج' : 'Use Model'}
                          </GlassButton>
                        ) : (
                          <GlassButton
                            size="md"
                            material="tinted"
                            className="bg-[#C44D23] text-white"
                            disabled={dlProgress !== null}
                            icon={<HugeiconsIcon icon={Download01Icon} />}
                            iconPosition="start"
                            onClick={() => void handleDownloadModel(m.id)}
                          >
                            {isAr ? 'تحميل النموذج' : 'Download'}
                          </GlassButton>
                        )}

                        {m.downloaded && (
                          <GlassButton
                            size="sm"
                            aria-label="Delete model"
                            icon={<HugeiconsIcon icon={Delete02Icon} />}
                            className="w-8 !px-0"
                            onClick={() =>
                              void desktopApi.deleteModel(m.id).then((u) => {
                                setSnap(u)
                                toast.info(isAr ? 'تم حذف ملف النموذج' : 'Model file removed')
                              })
                            }
                          />
                        )}
                      </div>
                    </div>
                  ))}
                </div>
              </section>
            )}

            {/* TAB 4: HOTKEYS & SAFETY SETTINGS */}
            {tab === 'settings' && (
              <section className="sawt-panel flex flex-col gap-5 rounded-3xl p-5">
                <div>
                  <h2 className="text-base font-bold">
                    {isAr ? 'إعدادات الاختصارات والإملاء' : 'Shortcuts & Dictation Settings'}
                  </h2>
                  <p className="text-xs text-[var(--ink-secondary)]">
                    {isAr
                      ? 'خصّص اختصار الزرّين، أسلوب التشغيل (ضغطتين أو ضغط مستمر)، واللغة التلقائية.'
                      : 'Customize your 2-key hotkey, trigger mode (Toggle or Hold), and auto-paste safety net.'}
                  </p>
                </div>

                <div className="grid grid-cols-1 gap-4 md:grid-cols-2">
                  <div className="flex flex-col gap-2">
                    <span className="text-xs font-semibold text-[var(--ink-secondary)]">
                      {isAr ? 'اختصار الزرّين الرئيسي' : 'Primary 2-Key Hotkey'}
                    </span>
                    <div className="w-fit">
                      <GlassTabs
                        aria-label="Primary hotkey"
                        size="md"
                        value={cfg.hotkey}
                        onValueChange={(v) => void patchConfig({ hotkey: v })}
                        options={[
                          { value: 'Ctrl+Win', label: 'Ctrl + Win' },
                          { value: 'Ctrl+Space', label: 'Ctrl + Space' },
                          { value: 'Alt+Space', label: 'Alt + Space' },
                        ]}
                      />
                    </div>
                  </div>

                  <div className="flex flex-col gap-2">
                    <span className="text-xs font-semibold text-[var(--ink-secondary)]">
                      {isAr ? 'طريقة عمل الاختصار' : 'Trigger Behavior'}
                    </span>
                    <div className="w-fit">
                      <GlassTabs
                        aria-label="Trigger mode"
                        size="md"
                        value={cfg.triggerMode}
                        onValueChange={(v) =>
                          void patchConfig({ triggerMode: v === 'hold' ? 'hold' : 'toggle' })
                        }
                        options={[
                          { value: 'toggle', label: isAr ? 'ضغطتين (ابدأ / أنهِ)' : 'Toggle (Press twice)' },
                          { value: 'hold', label: isAr ? 'ضغط مستمر' : 'Hold to Talk' },
                        ]}
                      />
                    </div>
                  </div>

                  <div className="flex flex-col gap-2">
                    <GlassSelect
                      label={isAr ? 'لغة الإملاء' : 'Dictation Language'}
                      value={cfg.language}
                      onValueChange={(v) => void patchConfig({ language: v || 'auto' })}
                      options={LANGUAGES.map((l) => ({
                        value: l.value,
                        label: isAr ? l.ar : l.en,
                      }))}
                      className="w-full"
                    />
                  </div>

                  <div className="flex flex-col gap-2">
                    <span className="text-xs font-semibold text-[var(--ink-secondary)]">
                      {isAr ? 'أسلوب النص' : 'Transcript Style'}
                    </span>
                    <div className="w-fit">
                      <GlassTabs
                        aria-label="Transcript style"
                        size="md"
                        value={cfg.style}
                        onValueChange={(v) =>
                          void patchConfig({ style: v === 'verbatim' ? 'verbatim' : 'clean' })
                        }
                        options={[
                          { value: 'clean', label: isAr ? 'نظيف (مثل Wispr)' : 'Clean (Wispr)' },
                          { value: 'verbatim', label: isAr ? 'حرفي' : 'Verbatim' },
                        ]}
                      />
                    </div>
                  </div>
                </div>

                <div className="grid grid-cols-1 gap-2.5 md:grid-cols-3">
                  <div className="flex items-center justify-between gap-3 rounded-2xl border border-[var(--border-hairline)] bg-[var(--surface-subtle)] px-4 py-3">
                    <span className="text-xs font-medium">
                      {isAr ? 'لصق تلقائي مكان المؤشر' : 'Auto-paste at cursor'}
                    </span>
                    <div dir="ltr" className="shrink-0">
                      <Switch
                        checked={cfg.autoPaste}
                        onChange={(v) => void patchConfig({ autoPaste: v })}
                        label=""
                        size="sm"
                        color="#16795A"
                        theme={theme}
                      />
                    </div>
                  </div>

                  <div className="flex items-center justify-between gap-3 rounded-2xl border border-[var(--border-hairline)] bg-[var(--surface-subtle)] px-4 py-3">
                    <span className="text-xs font-medium">
                      {isAr ? 'الحفاظ على الحافظة الأصلية' : 'Preserve original clipboard'}
                    </span>
                    <div dir="ltr" className="shrink-0">
                      <Switch
                        checked={cfg.restoreClipboard}
                        onChange={(v) => void patchConfig({ restoreClipboard: v })}
                        label=""
                        size="sm"
                        color="#16795A"
                        theme={theme}
                      />
                    </div>
                  </div>

                  <div className="flex items-center justify-between gap-3 rounded-2xl border border-[var(--border-hairline)] bg-[var(--surface-subtle)] px-4 py-3">
                    <span className="text-xs font-medium">
                      {isAr ? 'حفظ نسخة صوتية للاستعادة' : 'Save WAV backup for recovery'}
                    </span>
                    <div dir="ltr" className="shrink-0">
                      <Switch
                        checked={cfg.saveAudioBackup}
                        onChange={(v) => void patchConfig({ saveAudioBackup: v })}
                        label=""
                        size="sm"
                        color="#16795A"
                        theme={theme}
                      />
                    </div>
                  </div>
                </div>
              </section>
            )}
          </div>
        </main>

        <GlassToaster side="bottom" align="end" />
      </div>
    </GlassSurfaceProvider>
  )
}

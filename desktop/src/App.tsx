import { useEffect, useMemo, useState } from 'react'
import { HugeiconsIcon } from '@hugeicons/react'
import {
  CheckmarkCircle02Icon,
  Copy01Icon,
  Delete02Icon,
  Download01Icon,
  Mic01Icon,
  RefreshIcon,
  Search01Icon,
  StopIcon,
  Undo02Icon,
} from '@hugeicons/core-free-icons'
import {
  GlassBadge,
  GlassButton,
  GlassButtonGroup,
  GlassButtonGroupItem,
  GlassCard,
  GlassStyles,
  GlassSurfaceProvider,
  GlassTabs,
} from '@/components/liquid-glass'
import { Switch } from '@/components/liquid-glass/controls/Switch'
import { GlassToaster, toast } from '@/components/liquid-glass/glass-toast'
import { SawtMascot } from '@/SawtMascot'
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
]

const HOTKEYS = [
  { value: 'Ctrl+Win', ar: 'Ctrl + Win (مثل Wispr Flow)', en: 'Ctrl + Win (Wispr Flow default)' },
  { value: 'Ctrl+Space', ar: 'Ctrl + Space', en: 'Ctrl + Space' },
  { value: 'Alt+Space', ar: 'Alt + Space', en: 'Alt + Space' },
  { value: 'Ctrl+Shift+Space', ar: 'Ctrl + Shift + Space', en: 'Ctrl + Shift + Space' },
]

export default function App() {
  const [snap, setSnap] = useState<AppSnapshot>(PREVIEW_SNAPSHOT)
  const [tab, setTab] = useState<NavTab>('home')
  const [search, setSearch] = useState('')
  const [dlProgress, setDlProgress] = useState<DownloadProgressPayload | null>(null)
  const [busyEntryId, setBusyEntryId] = useState<string | null>(null)

  const cfg = snap.config
  const isAr = cfg.uiLang === 'ar'

  useEffect(() => {
    document.documentElement.lang = cfg.uiLang
    document.documentElement.dir = isAr ? 'rtl' : 'ltr'
    document.documentElement.classList.add('dark')
  }, [cfg.uiLang, isAr])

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

  const handleDownloadModel = async (id: string) => {
    try {
      toast.info(isAr ? 'بدأ التحميل من Hugging Face…' : 'Downloading model from Hugging Face…')
      const next = await desktopApi.downloadModel(id)
      setSnap(next)
      setDlProgress(null)
      toast.success(isAr ? 'تم تحميل وتفعيل النموذج بنجاح ✓' : 'Model downloaded and loaded ✓')
    } catch (e) {
      setDlProgress(null)
      toast.error(String(e))
    }
  }

  const handleToggleDictation = async () => {
    try {
      await desktopApi.toggleDictation()
    } catch (e) {
      toast.error(String(e))
    }
  }

  const handleCopy = async (text: string) => {
    await desktopApi.copyText(text)
    toast.success(isAr ? 'تم نسخ النص ✓' : 'Copied ✓')
  }

  const handleRePaste = async (text: string) => {
    await desktopApi.repasteText(text)
    toast.success(isAr ? 'تمت إعادة اللصق ✓' : 'Re-pasted ✓')
  }

  const handleUndo = async () => {
    await desktopApi.undoLastPaste()
    toast.success(isAr ? 'تم تنفيذ التراجع (Undo) ✓' : 'Undo sent ✓')
  }

  const handleRetranscribe = async (id: string) => {
    setBusyEntryId(id)
    try {
      const next = await desktopApi.retranscribeEntry(id)
      setSnap(next)
      toast.success(isAr ? 'تمت إعادة التفريغ ✓' : 'Re-transcribed ✓')
    } catch (e) {
      toast.error(String(e))
    } finally {
      setBusyEntryId(null)
    }
  }

  const isRecording = snap.isRecording
  const isTranscribing = snap.isTranscribing

  return (
    <GlassSurfaceProvider surface="liquid">
      <GlassStyles />
      <GlassToaster side="bottom" align="center" />

      <div className="relative min-h-screen overflow-x-clip bg-[#0E0B0A] text-white">
        {/* Vibrant Vermilion Ambient Backdrop so Liquid Glass bends rich colour */}
        <div
          aria-hidden="true"
          className="pointer-events-none fixed inset-0 z-0"
          style={{
            background:
              'radial-gradient(60% 45% at 18% 10%, rgba(255,66,28,0.40) 0%, rgba(255,96,54,0.12) 48%, rgba(14,11,10,0) 75%), radial-gradient(50% 44% at 86% 32%, rgba(255,112,72,0.28) 0%, rgba(14,11,10,0) 70%)',
          }}
        />

        <div className="relative z-10">
          {/* Top Navigation Bar with Real WebGL2 GlassTabs */}
          <header className="sticky top-0 z-20 border-b border-white/10 bg-[#0E0B0A]/70 px-6 py-3 backdrop-blur-xl">
            <div className="mx-auto flex max-w-5xl items-center justify-between gap-4">
              <div className="flex items-center gap-3">
                <SawtMascot
                  mood={isRecording ? 'listening' : isTranscribing ? 'thinking' : 'idle'}
                  amplitude={isRecording ? 0.72 : 0.22}
                  size={38}
                  rounded={11}
                />
                <div className="flex items-center gap-2">
                  <span className="text-base font-extrabold leading-tight text-white">
                    {isAr ? 'صَوت فلو' : 'Sawt Flow'}
                  </span>
                  <GlassBadge>v1.5</GlassBadge>
                </div>
              </div>

              <GlassTabs
                aria-label={isAr ? 'التنقل الرئيسي' : 'Main Navigation'}
                size="md"
                value={tab}
                onValueChange={(v) => setTab(v as NavTab)}
                highlightClassName="bg-[#FF421C] text-white"
                options={[
                  { value: 'home', label: isAr ? 'الرئيسية' : 'Home' },
                  { value: 'vault', label: isAr ? `السجل (${snap.history.length})` : `Vault (${snap.history.length})` },
                  { value: 'models', label: isAr ? 'النماذج' : 'Models' },
                  { value: 'settings', label: isAr ? 'الإعدادات' : 'Settings' },
                ]}
              />

              <GlassButton
                size="md"
                material="clear"
                onClick={() => void patchConfig({ uiLang: isAr ? 'en' : 'ar' })}
              >
                {isAr ? 'EN' : 'عربي'}
              </GlassButton>
            </div>
          </header>

          <main className="mx-auto max-w-5xl px-6 py-7">
            {tab === 'home' && (
              <div className="space-y-6">
                {/* Signature Vermilion Hero Stage with Real Liquid Glass Controls */}
                <section
                  className="relative overflow-hidden rounded-[30px] border border-white/20 p-6 text-white sm:p-7"
                  style={{
                    background: 'linear-gradient(135deg, #FF421C 0%, #E03512 52%, #24110D 100%)',
                  }}
                >
                  <div className="flex flex-col items-start justify-between gap-6 sm:flex-row sm:items-center">
                    <div className="flex items-center gap-5">
                      <SawtMascot
                        mood={isRecording ? 'listening' : isTranscribing ? 'thinking' : 'idle'}
                        amplitude={isRecording ? 0.78 : 0.25}
                        size={92}
                        rounded={24}
                        trackCursor
                        className="shrink-0 ring-2 ring-white/35"
                      />
                      <div>
                        <h1 className="text-2xl font-extrabold leading-tight text-white">
                          {isAr ? 'اضغط الاختصار في أي تطبيق وتكلّم مباشرة' : 'Press shortcut in any app and speak'}
                        </h1>
                        <p className="mt-1.5 max-w-lg text-sm text-white/90">
                          {isAr
                            ? 'اضغط الاختصار مرة للبدء، ومرة ثانية للإدراج التلقائي مكان المؤشر — مع حفظ حافظتك الأصلية وزر تراجع Undo فوري.'
                            : 'Press once to talk, press again to insert straight at your cursor — with automatic clipboard protection & instant Undo.'}
                        </p>
                      </div>
                    </div>

                    <div className="flex shrink-0 items-center gap-3">
                      <GlassButton
                        size="lg"
                        material="clear"
                        icon={<HugeiconsIcon icon={isRecording ? StopIcon : Mic01Icon} />}
                        onClick={() => void handleToggleDictation()}
                      >
                        {isRecording
                          ? isAr ? 'إيقاف وإدراج' : 'Stop & Insert'
                          : isAr ? 'تجربة الإملاء' : 'Test Dictation'}
                      </GlassButton>
                      <GlassButton
                        size="lg"
                        material="tinted"
                        className="bg-neutral-950/85 text-white"
                        onClick={() => void desktopApi.showOverlayPreview()}
                      >
                        {isAr ? 'معاينة الشريط' : 'Preview Pill'}
                      </GlassButton>
                    </div>
                  </div>

                  {/* 3 Glass Cards over Vermilion gradient */}
                  <div className="mt-6 grid grid-cols-1 gap-3 sm:grid-cols-3">
                    <GlassCard className="rounded-2xl px-4 py-3 text-white">
                      <div className="text-[11px] font-semibold text-white/80">
                        {isAr ? 'اختصار الزرّين العالمي' : 'Global Hotkey'}
                      </div>
                      <div dir="ltr" className="sawt-mono mt-1 text-base font-bold text-white">
                        {cfg.hotkey}
                      </div>
                    </GlassCard>
                    <GlassCard className="rounded-2xl px-4 py-3 text-white">
                      <div className="text-[11px] font-semibold text-white/80">
                        {isAr ? 'استعادة وإعادة لصق' : 'Undo & Re-Paste'}
                      </div>
                      <div dir="ltr" className="sawt-mono mt-1 text-sm font-bold text-white">
                        Ctrl+Alt+Z · Ctrl+Shift+V
                      </div>
                    </GlassCard>
                    <GlassCard className="rounded-2xl px-4 py-3 text-white">
                      <div className="text-[11px] font-semibold text-white/80">
                        {isAr ? 'النموذج النشط (أوفلاين)' : 'Active Offline Model'}
                      </div>
                      <div className="mt-1 text-sm font-bold text-white">
                        {activeModelObj
                          ? (isAr ? activeModelObj.nameAr : activeModelObj.nameEn)
                          : 'Nano 450M'}
                      </div>
                    </GlassCard>
                  </div>
                </section>

                {/* Download Model Prompt if Not Downloaded */}
                {activeModelObj && !activeModelObj.downloaded && (
                  <section className="flex flex-col items-start justify-between gap-4 rounded-3xl border border-[#FF421C]/60 bg-[#171211]/85 p-5 backdrop-blur-md sm:flex-row sm:items-center">
                    <div>
                      <h2 className="text-base font-extrabold text-white">
                        {isAr ? 'حمّل نموذج Cohere Transcribe 2.0 Nano (335 MB)' : 'Download Cohere Transcribe 2.0 Nano (335 MB)'}
                      </h2>
                      <p className="mt-1 text-xs text-[#C2B6B1]">
                        {isAr
                          ? 'يُحمَّل مرة واحدة فقط من Hugging Face ويعمل محلياً 100% بسرعة 6.5x على CPU.'
                          : 'One-time download from Hugging Face — runs 100% offline at 6.5x real-time on CPU.'}
                      </p>
                      {dlProgress && (
                        <div className="mt-3 w-72">
                          <div className="h-2 overflow-hidden rounded-full bg-white/10">
                            <div className="h-full bg-[#FF421C] transition-all" style={{ width: `${dlProgress.percent}%` }} />
                          </div>
                          <div className="mt-1 text-[11px] text-[#C2B6B1]">
                            {dlProgress.percent.toFixed(0)}% · {dlProgress.stage}
                          </div>
                        </div>
                      )}
                    </div>
                    <GlassButton
                      size="md"
                      material="tinted"
                      className="bg-[#FF421C] text-white"
                      disabled={dlProgress !== null}
                      icon={<HugeiconsIcon icon={Download01Icon} />}
                      onClick={() => void handleDownloadModel(activeModelObj.id)}
                    >
                      {isAr ? 'تحميل الآن' : 'Download Now'}
                    </GlassButton>
                  </section>
                )}

                {/* Latest Dictation Quick Safety Card */}
                {snap.history.length > 0 && (
                  <section className="rounded-3xl border border-white/10 bg-[#171211]/85 p-5 backdrop-blur-md">
                    <div className="flex flex-wrap items-center justify-between gap-3">
                      <span className="text-xs font-bold text-[#FF7B61]">
                        {isAr ? 'آخر إملاء محفوظ في سجل الأمان' : 'Latest Protected Dictation'}
                      </span>
                      <div className="flex items-center gap-2">
                        <GlassButtonGroup aria-label="Quick actions" size="sm" material="tinted" className="bg-[#231B19] text-white">
                          <GlassButtonGroupItem aria-label={isAr ? 'تراجع' : 'Undo'} onClick={() => void handleUndo()}>
                            <HugeiconsIcon icon={Undo02Icon} size={15} />
                          </GlassButtonGroupItem>
                          <GlassButtonGroupItem aria-label={isAr ? 'نسخ' : 'Copy'} onClick={() => void handleCopy(snap.history[0].text)}>
                            <HugeiconsIcon icon={Copy01Icon} size={15} />
                          </GlassButtonGroupItem>
                        </GlassButtonGroup>
                        <GlassButton
                          size="sm"
                          material="tinted"
                          className="bg-[#FF421C] text-white"
                          icon={<HugeiconsIcon icon={CheckmarkCircle02Icon} />}
                          onClick={() => void handleRePaste(snap.history[0].text)}
                        >
                          {isAr ? 'إعادة لصق' : 'Re-Paste'}
                        </GlassButton>
                      </div>
                    </div>
                    <p dir="auto" className="mt-3 rounded-2xl border border-white/8 bg-[#0E0B0A]/90 p-4 text-base font-medium leading-relaxed text-white">
                      {snap.history[0].text}
                    </p>
                  </section>
                )}
              </div>
            )}

            {tab === 'vault' && (
              <div className="space-y-4">
                <div className="relative">
                  <HugeiconsIcon
                    icon={Search01Icon}
                    size={16}
                    className="pointer-events-none absolute top-1/2 right-4 -translate-y-1/2 text-[#A69C98]"
                  />
                  <input
                    type="text"
                    value={search}
                    onChange={(e) => setSearch(e.target.value)}
                    placeholder={isAr ? 'ابحث في سجل الإملاء…' : 'Search dictation history…'}
                    className="w-full rounded-2xl border border-white/12 bg-[#171211]/85 py-3 pr-11 pl-4 text-sm text-white placeholder:text-[#8E837F] backdrop-blur-md focus:border-[#FF421C] focus:outline-none"
                  />
                </div>

                {filteredHistory.length === 0 ? (
                  <div className="rounded-3xl border border-white/10 bg-[#171211]/85 p-10 text-center text-sm text-[#A69C98]">
                    {isAr ? 'لا توجد تسجيلات مطابقة بعد.' : 'No dictations saved yet.'}
                  </div>
                ) : (
                  filteredHistory.map((item) => (
                    <div key={item.id} className="rounded-3xl border border-white/10 bg-[#171211]/85 p-5 backdrop-blur-md">
                      <p dir="auto" className="text-base font-medium leading-relaxed text-white">
                        {item.text}
                      </p>
                      <div className="mt-4 flex flex-wrap items-center justify-between gap-2 border-t border-white/8 pt-3">
                        <span dir="ltr" className="sawt-mono text-xs text-[#9E938E]">
                          {item.durationSec.toFixed(1)}s · {item.modelId}
                        </span>
                        <div className="flex items-center gap-2">
                          <GlassButtonGroup aria-label="Entry tools" size="sm" material="tinted" className="bg-[#231B19] text-white">
                            <GlassButtonGroupItem aria-label={isAr ? 'نسخ' : 'Copy'} onClick={() => void handleCopy(item.text)}>
                              <HugeiconsIcon icon={Copy01Icon} size={14} />
                            </GlassButtonGroupItem>
                            {item.audioPath && (
                              <GlassButtonGroupItem
                                aria-label={isAr ? 'إعادة تفريغ' : 'Re-run'}
                                disabled={busyEntryId === item.id}
                                onClick={() => void handleRetranscribe(item.id)}
                              >
                                <HugeiconsIcon icon={RefreshIcon} size={14} />
                              </GlassButtonGroupItem>
                            )}
                            <GlassButtonGroupItem
                              aria-label={isAr ? 'حذف' : 'Delete'}
                              onClick={() => void desktopApi.deleteEntry(item.id).then(setSnap)}
                            >
                              <HugeiconsIcon icon={Delete02Icon} size={14} />
                            </GlassButtonGroupItem>
                          </GlassButtonGroup>
                          <GlassButton
                            size="sm"
                            material="tinted"
                            className="bg-[#FF421C] text-white"
                            onClick={() => void handleRePaste(item.text)}
                          >
                            {isAr ? 'لصق' : 'Paste'}
                          </GlassButton>
                        </div>
                      </div>
                    </div>
                  ))
                )}
              </div>
            )}

            {tab === 'models' && (
              <div className="grid grid-cols-1 gap-4 md:grid-cols-2">
                {snap.models.map((m) => (
                  <div
                    key={m.id}
                    className={`rounded-3xl border p-5 backdrop-blur-md ${
                      m.loaded ? 'border-[#FF421C]/75 bg-[#1B1210]/90' : 'border-white/10 bg-[#171211]/85'
                    }`}
                  >
                    <div className="flex items-start justify-between gap-2">
                      <div>
                        <h3 className="text-base font-extrabold text-white">
                          {isAr ? m.nameAr : m.nameEn}
                        </h3>
                        <p className="mt-1 text-xs text-[#C2B6B1]">{isAr ? m.descAr : m.descEn}</p>
                      </div>
                      <span dir="ltr" className="sawt-mono shrink-0 rounded-full bg-[#FF421C]/18 px-2.5 py-1 text-xs font-bold text-[#FF8C72]">
                        {m.sizeMb} MB
                      </span>
                    </div>

                    {dlProgress?.modelId === m.id && (
                      <div className="mt-4">
                        <div className="h-2 overflow-hidden rounded-full bg-white/10">
                          <div className="h-full bg-[#FF421C]" style={{ width: `${dlProgress.percent}%` }} />
                        </div>
                        <div className="mt-1 text-xs text-[#C2B6B1]">{dlProgress.percent.toFixed(0)}%</div>
                      </div>
                    )}

                    <div className="mt-4 flex items-center gap-2">
                      {m.loaded ? (
                        <span className="rounded-full border border-[#FF421C]/50 bg-[#FF421C]/20 px-3.5 py-1.5 text-xs font-bold text-[#FF8C72]">
                          {isAr ? 'نشط وجاهز ✓' : 'Active ✓'}
                        </span>
                      ) : m.downloaded ? (
                        <GlassButton
                          size="sm"
                          material="tinted"
                          className="bg-white text-[#0E0B0A]"
                          onClick={() => void desktopApi.loadModel(m.id).then(setSnap)}
                        >
                          {isAr ? 'تفعيل' : 'Activate'}
                        </GlassButton>
                      ) : (
                        <GlassButton
                          size="sm"
                          material="tinted"
                          className="bg-[#FF421C] text-white"
                          disabled={dlProgress !== null}
                          onClick={() => void handleDownloadModel(m.id)}
                        >
                          {isAr ? 'تحميل النموذج' : 'Download'}
                        </GlassButton>
                      )}
                      {m.downloaded && (
                        <GlassButton
                          size="sm"
                          material="tinted"
                          className="bg-[#231B19] text-white"
                          onClick={() => void desktopApi.deleteModel(m.id).then(setSnap)}
                        >
                          {isAr ? 'حذف' : 'Delete'}
                        </GlassButton>
                      )}
                    </div>
                  </div>
                ))}
              </div>
            )}

            {tab === 'settings' && (
              <div className="space-y-4">
                <div className="space-y-5 rounded-3xl border border-white/10 bg-[#171211]/85 p-6 backdrop-blur-md">
                  <div>
                    <label className="mb-2.5 block text-xs font-bold text-[#C8BDB8]">
                      {isAr ? 'اختصار الإملاء العالمي' : 'Global Dictation Hotkey'}
                    </label>
                    <GlassTabs
                      aria-label="Global Hotkey"
                      size="md"
                      value={cfg.hotkey}
                      onValueChange={(v) => void patchConfig({ hotkey: v })}
                      highlightClassName="bg-[#FF421C] text-white"
                      options={HOTKEYS.map((hk) => ({
                        value: hk.value,
                        label: <span dir="ltr" className="sawt-mono text-xs">{hk.value}</span>,
                      }))}
                    />
                  </div>

                  <div>
                    <label className="mb-2.5 block text-xs font-bold text-[#C8BDB8]">
                      {isAr ? 'طريقة التفعيل' : 'Trigger Mode'}
                    </label>
                    <GlassTabs
                      aria-label="Trigger Mode"
                      size="md"
                      value={cfg.triggerMode}
                      onValueChange={(v) => void patchConfig({ triggerMode: v as 'toggle' | 'hold' })}
                      highlightClassName="bg-[#FF421C] text-white"
                      options={[
                        { value: 'toggle', label: isAr ? 'ضغطتان (اضغط للتحدث واضغط للإدراج)' : 'Toggle (2 presses)' },
                        { value: 'hold', label: isAr ? 'ضغط مستمر (Hold-to-Talk)' : 'Hold-to-Talk' },
                      ]}
                    />
                  </div>

                  <div>
                    <label className="mb-2 block text-xs font-bold text-[#C8BDB8]">
                      {isAr ? 'لغة التفريغ' : 'Transcription Language'}
                    </label>
                    <select
                      value={cfg.language}
                      onChange={(e) => void patchConfig({ language: e.target.value })}
                      className="w-full rounded-xl border border-white/15 bg-[#0E0B0A] px-3.5 py-2.5 text-sm text-white focus:border-[#FF421C] focus:outline-none"
                    >
                      {LANGUAGES.map((l) => (
                        <option key={l.value} value={l.value}>
                          {isAr ? l.ar : l.en}
                        </option>
                      ))}
                    </select>
                  </div>

                  <div className="space-y-4 border-t border-white/10 pt-5">
                    <div className="flex items-center justify-between gap-4">
                      <span className="text-sm text-white">
                        {isAr ? 'اللصق التلقائي مكان المؤشر في أي تطبيق' : 'Auto-paste at active cursor'}
                      </span>
                      <Switch
                        checked={cfg.autoPaste}
                        onChange={(v) => void patchConfig({ autoPaste: v })}
                        color="#FF421C"
                        label=""
                      />
                    </div>
                    <div className="flex items-center justify-between gap-4">
                      <span className="text-sm text-white">
                        {isAr ? 'الحفاظ على محتوى الحافظة (Clipboard) الأصلي' : 'Preserve original clipboard after paste'}
                      </span>
                      <Switch
                        checked={cfg.restoreClipboard}
                        onChange={(v) => void patchConfig({ restoreClipboard: v })}
                        color="#FF421C"
                        label=""
                      />
                    </div>
                    <div className="flex items-center justify-between gap-4">
                      <span className="text-sm text-white">
                        {isAr ? 'الأسلوب النظيف (إزالة الحشو والتأتأة)' : 'Clean dictation (remove fillers)'}
                      </span>
                      <Switch
                        checked={cfg.style === 'clean'}
                        onChange={(v) => void patchConfig({ style: v ? 'clean' : 'verbatim' })}
                        color="#FF421C"
                        label=""
                      />
                    </div>
                  </div>
                </div>
              </div>
            )}
          </main>
        </div>
      </div>
    </GlassSurfaceProvider>
  )
}

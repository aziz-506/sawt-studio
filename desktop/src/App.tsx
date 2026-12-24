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
  const [notice, setNotice] = useState<string | null>(null)

  const cfg = snap.config
  const isAr = cfg.uiLang === 'ar'

  const flashNotice = (msg: string) => {
    setNotice(msg)
    window.setTimeout(() => setNotice((curr) => (curr === msg ? null : curr)), 2600)
  }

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
      flashNotice(isAr ? 'تعذر حفظ الإعدادات' : 'Failed to save settings')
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
      flashNotice(isAr ? 'بدأ التحميل من Hugging Face…' : 'Downloading model from Hugging Face…')
      const next = await desktopApi.downloadModel(id)
      setSnap(next)
      setDlProgress(null)
      flashNotice(isAr ? 'تم تحميل وتفعيل النموذج بنجاح ✓' : 'Model downloaded and loaded ✓')
    } catch (e) {
      setDlProgress(null)
      flashNotice(String(e))
    }
  }

  const handleToggleDictation = async () => {
    try {
      await desktopApi.toggleDictation()
    } catch (e) {
      flashNotice(String(e))
    }
  }

  const handleCopy = async (text: string) => {
    await desktopApi.copyText(text)
    flashNotice(isAr ? 'تم نسخ النص ✓' : 'Copied ✓')
  }

  const handleRePaste = async (text: string) => {
    await desktopApi.repasteText(text)
    flashNotice(isAr ? 'تمت إعادة اللصق ✓' : 'Re-pasted ✓')
  }

  const handleUndo = async () => {
    await desktopApi.undoLastPaste()
    flashNotice(isAr ? 'تم تنفيذ التراجع (Undo) ✓' : 'Undo sent ✓')
  }

  const handleRetranscribe = async (id: string) => {
    setBusyEntryId(id)
    try {
      const next = await desktopApi.retranscribeEntry(id)
      setSnap(next)
      flashNotice(isAr ? 'تمت إعادة التفريغ ✓' : 'Re-transcribed ✓')
    } catch (e) {
      flashNotice(String(e))
    } finally {
      setBusyEntryId(null)
    }
  }

  const isRecording = snap.isRecording
  const isTranscribing = snap.isTranscribing

  return (
    <div className="min-h-screen bg-[#0E0B0A] text-white">
      {/* Crisp Top Header */}
      <header className="sticky top-0 z-20 border-b border-[#251E1C] bg-[#0E0B0A]/95 px-6 py-3.5 backdrop-blur-sm">
        <div className="mx-auto flex max-w-5xl items-center justify-between gap-4">
          <div className="flex items-center gap-3">
            <SawtMascot
              mood={isRecording ? 'listening' : isTranscribing ? 'thinking' : 'idle'}
              amplitude={isRecording ? 0.7 : 0.22}
              size={38}
              rounded={11}
            />
            <div>
              <div className="text-base font-extrabold leading-tight text-white">
                {isAr ? 'صَوت فلو' : 'Sawt Flow'}
              </div>
              <div className="text-[11px] text-[#A69C98]">
                {isAr ? 'بديل Wispr Flow المحلي · Cohere Transcribe 2.0' : 'Local Wispr Flow · Cohere Transcribe 2.0'}
              </div>
            </div>
          </div>

          {/* Crisp Segmented Tabs */}
          <nav className="flex items-center gap-1 rounded-full border border-[#2B2320] bg-[#171312] p-1">
            {(
              [
                ['home', isAr ? 'الرئيسية' : 'Home'],
                ['vault', isAr ? `السجل (${snap.history.length})` : `Vault (${snap.history.length})`],
                ['models', isAr ? 'النماذج' : 'Models'],
                ['settings', isAr ? 'الإعدادات' : 'Settings'],
              ] as const
            ).map(([id, label]) => (
              <button
                key={id}
                type="button"
                onClick={() => setTab(id)}
                className={`cursor-pointer rounded-full px-4 py-1.5 text-xs font-bold transition-colors ${
                  tab === id
                    ? 'bg-[#FF421C] text-white'
                    : 'text-[#B2A7A2] hover:text-white'
                }`}
              >
                {label}
              </button>
            ))}
          </nav>

          <button
            type="button"
            onClick={() => void patchConfig({ uiLang: isAr ? 'en' : 'ar' })}
            className="cursor-pointer rounded-full border border-[#2E2523] bg-[#171312] px-3.5 py-1.5 text-xs font-bold text-white hover:border-[#FF421C]"
          >
            {isAr ? 'EN' : 'عربي'}
          </button>
        </div>
      </header>

      {notice && (
        <div className="fixed bottom-5 left-1/2 z-50 -translate-x-1/2 rounded-full border border-[#FF421C] bg-[#171312] px-5 py-2.5 text-xs font-bold text-white shadow-xl">
          {notice}
        </div>
      )}

      <main className="mx-auto max-w-5xl px-6 py-7">
        {tab === 'home' && (
          <div className="space-y-6">
            {/* Signature Bold #FF421C Vermilion Hero Card */}
            <section className="rounded-[28px] bg-[#FF421C] p-6 text-white sm:p-7">
              <div className="flex flex-col items-start justify-between gap-6 sm:flex-row sm:items-center">
                <div className="flex items-center gap-5">
                  <SawtMascot
                    mood={isRecording ? 'listening' : isTranscribing ? 'thinking' : 'idle'}
                    amplitude={isRecording ? 0.78 : 0.25}
                    size={92}
                    rounded={24}
                    trackCursor
                    className="shrink-0 ring-2 ring-white/30"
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

                <div className="flex shrink-0 items-center gap-2.5">
                  <button
                    type="button"
                    onClick={() => void handleToggleDictation()}
                    className="inline-flex cursor-pointer items-center gap-2 rounded-full bg-white px-5 py-3 text-sm font-extrabold text-[#FF421C] transition-colors hover:bg-[#F7EFEA]"
                  >
                    <HugeiconsIcon icon={isRecording ? StopIcon : Mic01Icon} size={18} />
                    <span>
                      {isRecording
                        ? isAr ? 'إيقاف وإدراج' : 'Stop & Insert'
                        : isAr ? 'تجربة الإملاء الآن' : 'Test Dictation'}
                    </span>
                  </button>
                  <button
                    type="button"
                    onClick={() => void desktopApi.showOverlayPreview()}
                    className="cursor-pointer rounded-full border border-white/35 bg-black/18 px-4 py-3 text-xs font-bold text-white transition-colors hover:bg-black/30"
                  >
                    {isAr ? 'معاينة الشريط العائم' : 'Preview Pill'}
                  </button>
                </div>
              </div>

              {/* 3 Clean Status Pills */}
              <div className="mt-6 grid grid-cols-1 gap-3 sm:grid-cols-3">
                <div className="rounded-2xl bg-black/18 px-4 py-3">
                  <div className="text-[11px] font-semibold text-white/75">
                    {isAr ? 'اختصار الزرّين العالمي' : 'Global Hotkey'}
                  </div>
                  <div dir="ltr" className="sawt-mono mt-1 text-base font-bold text-white">
                    {cfg.hotkey}
                  </div>
                </div>
                <div className="rounded-2xl bg-black/18 px-4 py-3">
                  <div className="text-[11px] font-semibold text-white/75">
                    {isAr ? 'استعادة وإعادة لصق' : 'Undo & Re-Paste'}
                  </div>
                  <div dir="ltr" className="sawt-mono mt-1 text-sm font-bold text-white">
                    Ctrl+Alt+Z · Ctrl+Shift+V
                  </div>
                </div>
                <div className="rounded-2xl bg-black/18 px-4 py-3">
                  <div className="text-[11px] font-semibold text-white/75">
                    {isAr ? 'النموذج النشط (أوفلاين)' : 'Active Offline Model'}
                  </div>
                  <div className="mt-1 text-sm font-bold text-white">
                    {activeModelObj
                      ? (isAr ? activeModelObj.nameAr : activeModelObj.nameEn)
                      : 'Nano 450M'}
                  </div>
                </div>
              </div>
            </section>

            {/* Download Model Prompt if Not Downloaded */}
            {activeModelObj && !activeModelObj.downloaded && (
              <section className="flex flex-col items-start justify-between gap-4 rounded-3xl border border-[#FF421C] bg-[#171312] p-5 sm:flex-row sm:items-center">
                <div>
                  <h2 className="text-base font-extrabold text-white">
                    {isAr ? 'حمّل نموذج Cohere Transcribe 2.0 Nano (335 MB)' : 'Download Cohere Transcribe 2.0 Nano (335 MB)'}
                  </h2>
                  <p className="mt-1 text-xs text-[#A89E9A]">
                    {isAr
                      ? 'يُحمَّل مرة واحدة فقط من Hugging Face ويعمل محلياً 100% بسرعة 6.5x على CPU.'
                      : 'One-time download from Hugging Face — runs 100% offline at 6.5x real-time on CPU.'}
                  </p>
                  {dlProgress && (
                    <div className="mt-3 w-72">
                      <div className="h-2 overflow-hidden rounded-full bg-[#2B2320]">
                        <div className="h-full bg-[#FF421C] transition-all" style={{ width: `${dlProgress.percent}%` }} />
                      </div>
                      <div className="mt-1 text-[11px] text-[#B8ADA8]">
                        {dlProgress.percent.toFixed(0)}% · {dlProgress.stage}
                      </div>
                    </div>
                  )}
                </div>
                <button
                  type="button"
                  disabled={dlProgress !== null}
                  onClick={() => void handleDownloadModel(activeModelObj.id)}
                  className="inline-flex shrink-0 cursor-pointer items-center gap-2 rounded-full bg-[#FF421C] px-5 py-2.5 text-sm font-bold text-white hover:bg-[#E63612] disabled:opacity-50"
                >
                  <HugeiconsIcon icon={Download01Icon} size={17} />
                  <span>{isAr ? 'تحميل الآن' : 'Download Now'}</span>
                </button>
              </section>
            )}

            {/* Latest Dictation Quick Safety Card */}
            {snap.history.length > 0 && (
              <section className="rounded-3xl border border-[#2A2220] bg-[#171312] p-5">
                <div className="flex flex-wrap items-center justify-between gap-3">
                  <span className="text-xs font-bold text-[#FF7B61]">
                    {isAr ? 'آخر إملاء محفوظ في سجل الأمان' : 'Latest Protected Dictation'}
                  </span>
                  <div className="flex items-center gap-2">
                    <button
                      type="button"
                      onClick={() => void handleUndo()}
                      className="inline-flex cursor-pointer items-center gap-1.5 rounded-full border border-[#322825] bg-[#0E0B0A] px-3 py-1.5 text-xs font-bold text-white hover:border-[#FF421C]"
                    >
                      <HugeiconsIcon icon={Undo02Icon} size={14} />
                      <span>{isAr ? 'تراجع Undo' : 'Undo'}</span>
                    </button>
                    <button
                      type="button"
                      onClick={() => void handleCopy(snap.history[0].text)}
                      className="inline-flex cursor-pointer items-center gap-1.5 rounded-full border border-[#322825] bg-[#0E0B0A] px-3 py-1.5 text-xs font-bold text-white hover:border-[#FF421C]"
                    >
                      <HugeiconsIcon icon={Copy01Icon} size={14} />
                      <span>{isAr ? 'نسخ' : 'Copy'}</span>
                    </button>
                    <button
                      type="button"
                      onClick={() => void handleRePaste(snap.history[0].text)}
                      className="inline-flex cursor-pointer items-center gap-1.5 rounded-full bg-[#FF421C] px-3.5 py-1.5 text-xs font-bold text-white hover:bg-[#E63612]"
                    >
                      <HugeiconsIcon icon={CheckmarkCircle02Icon} size={14} />
                      <span>{isAr ? 'إعادة لصق' : 'Re-Paste'}</span>
                    </button>
                  </div>
                </div>
                <p dir="auto" className="mt-3 rounded-2xl bg-[#0E0B0A] p-4 text-base font-medium leading-relaxed text-white">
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
                className="w-full rounded-2xl border border-[#2C2421] bg-[#171312] py-3 pr-11 pl-4 text-sm text-white placeholder:text-[#8E837F] focus:border-[#FF421C] focus:outline-none"
              />
            </div>

            {filteredHistory.length === 0 ? (
              <div className="rounded-3xl border border-[#2A2220] bg-[#171312] p-10 text-center text-sm text-[#A69C98]">
                {isAr ? 'لا توجد تسجيلات مطابقة بعد.' : 'No dictations saved yet.'}
              </div>
            ) : (
              filteredHistory.map((item) => (
                <div key={item.id} className="rounded-3xl border border-[#2A2220] bg-[#171312] p-5">
                  <p dir="auto" className="text-base font-medium leading-relaxed text-white">
                    {item.text}
                  </p>
                  <div className="mt-4 flex flex-wrap items-center justify-between gap-2 border-t border-[#241D1B] pt-3">
                    <span dir="ltr" className="sawt-mono text-xs text-[#9E938E]">
                      {item.durationSec.toFixed(1)}s · {item.modelId}
                    </span>
                    <div className="flex items-center gap-2">
                      <button
                        type="button"
                        onClick={() => void handleCopy(item.text)}
                        className="inline-flex cursor-pointer items-center gap-1 rounded-full bg-[#241D1B] px-3 py-1.5 text-xs font-bold text-white hover:bg-[#322825]"
                      >
                        <HugeiconsIcon icon={Copy01Icon} size={13} />
                        <span>{isAr ? 'نسخ' : 'Copy'}</span>
                      </button>
                      <button
                        type="button"
                        onClick={() => void handleRePaste(item.text)}
                        className="inline-flex cursor-pointer items-center gap-1 rounded-full bg-[#FF421C] px-3 py-1.5 text-xs font-bold text-white hover:bg-[#E63612]"
                      >
                        <span>{isAr ? 'لصق' : 'Paste'}</span>
                      </button>
                      {item.audioPath && (
                        <button
                          type="button"
                          disabled={busyEntryId === item.id}
                          onClick={() => void handleRetranscribe(item.id)}
                          className="inline-flex cursor-pointer items-center gap-1 rounded-full border border-[#322825] px-3 py-1.5 text-xs font-semibold text-[#D6CBC7] hover:border-[#FF421C]"
                        >
                          <HugeiconsIcon icon={RefreshIcon} size={13} />
                          <span>{isAr ? 'إعادة تفريغ' : 'Re-run'}</span>
                        </button>
                      )}
                      <button
                        type="button"
                        onClick={() => void desktopApi.deleteEntry(item.id).then(setSnap)}
                        className="cursor-pointer rounded-full p-1.5 text-[#9E938E] hover:bg-white/8 hover:text-white"
                      >
                        <HugeiconsIcon icon={Delete02Icon} size={15} />
                      </button>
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
                className={`rounded-3xl border p-5 ${
                  m.loaded ? 'border-[#FF421C] bg-[#1A1413]' : 'border-[#2A2220] bg-[#171312]'
                }`}
              >
                <div className="flex items-start justify-between gap-2">
                  <div>
                    <h3 className="text-base font-extrabold text-white">
                      {isAr ? m.nameAr : m.nameEn}
                    </h3>
                    <p className="mt-1 text-xs text-[#A89E9A]">{isAr ? m.descAr : m.descEn}</p>
                  </div>
                  <span dir="ltr" className="sawt-mono shrink-0 rounded-full bg-[#FF421C]/15 px-2.5 py-1 text-xs font-bold text-[#FF7B61]">
                    {m.sizeMb} MB
                  </span>
                </div>

                {dlProgress?.modelId === m.id && (
                  <div className="mt-4">
                    <div className="h-2 overflow-hidden rounded-full bg-[#2B2320]">
                      <div className="h-full bg-[#FF421C]" style={{ width: `${dlProgress.percent}%` }} />
                    </div>
                    <div className="mt-1 text-xs text-[#B8ADA8]">{dlProgress.percent.toFixed(0)}%</div>
                  </div>
                )}

                <div className="mt-4 flex items-center gap-2">
                  {m.loaded ? (
                    <span className="rounded-full bg-[#FF421C]/18 px-3.5 py-1.5 text-xs font-bold text-[#FF7B61]">
                      {isAr ? 'نشط وجاهز ✓' : 'Active ✓'}
                    </span>
                  ) : m.downloaded ? (
                    <button
                      type="button"
                      onClick={() => void desktopApi.loadModel(m.id).then(setSnap)}
                      className="cursor-pointer rounded-full bg-white px-4 py-1.5 text-xs font-bold text-[#0E0B0A] hover:bg-[#F2ECE9]"
                    >
                      {isAr ? 'تفعيل' : 'Activate'}
                    </button>
                  ) : (
                    <button
                      type="button"
                      disabled={dlProgress !== null}
                      onClick={() => void handleDownloadModel(m.id)}
                      className="cursor-pointer rounded-full bg-[#FF421C] px-4 py-1.5 text-xs font-bold text-white hover:bg-[#E63612] disabled:opacity-50"
                    >
                      {isAr ? 'تحميل النموذج' : 'Download'}
                    </button>
                  )}
                  {m.downloaded && (
                    <button
                      type="button"
                      onClick={() => void desktopApi.deleteModel(m.id).then(setSnap)}
                      className="cursor-pointer rounded-full border border-[#322825] px-3.5 py-1.5 text-xs font-semibold text-[#A69C98] hover:text-white"
                    >
                      {isAr ? 'حذف' : 'Delete'}
                    </button>
                  )}
                </div>
              </div>
            ))}
          </div>
        )}

        {tab === 'settings' && (
          <div className="space-y-4">
            <div className="rounded-3xl border border-[#2A2220] bg-[#171312] p-6 space-y-5">
              <div>
                <label className="mb-2 block text-xs font-bold text-[#C8BDB8]">
                  {isAr ? 'اختصار الإملاء العالمي' : 'Global Dictation Hotkey'}
                </label>
                <div className="grid grid-cols-2 gap-2 sm:grid-cols-4">
                  {HOTKEYS.map((hk) => (
                    <button
                      key={hk.value}
                      type="button"
                      onClick={() => void patchConfig({ hotkey: hk.value })}
                      className={`cursor-pointer rounded-xl border px-3 py-2.5 text-xs font-bold transition-colors ${
                        cfg.hotkey === hk.value
                          ? 'border-[#FF421C] bg-[#FF421C] text-white'
                          : 'border-[#2E2523] bg-[#0E0B0A] text-[#C8BDB8] hover:border-white/30'
                      }`}
                    >
                      <span dir="ltr" className="sawt-mono">{hk.value}</span>
                    </button>
                  ))}
                </div>
              </div>

              <div>
                <label className="mb-2 block text-xs font-bold text-[#C8BDB8]">
                  {isAr ? 'طريقة التفعيل' : 'Trigger Mode'}
                </label>
                <div className="flex gap-2">
                  {(
                    [
                      ['toggle', isAr ? 'ضغطتان (اضغط للتحدث واضغط للإدراج)' : 'Toggle (2 presses)'],
                      ['hold', isAr ? 'ضغط مستمر (Hold-to-Talk)' : 'Hold-to-Talk'],
                    ] as const
                  ).map(([val, lbl]) => (
                    <button
                      key={val}
                      type="button"
                      onClick={() => void patchConfig({ triggerMode: val })}
                      className={`cursor-pointer rounded-xl border px-4 py-2 text-xs font-bold ${
                        cfg.triggerMode === val
                          ? 'border-[#FF421C] bg-[#FF421C] text-white'
                          : 'border-[#2E2523] bg-[#0E0B0A] text-[#C8BDB8]'
                      }`}
                    >
                      {lbl}
                    </button>
                  ))}
                </div>
              </div>

              <div>
                <label className="mb-2 block text-xs font-bold text-[#C8BDB8]">
                  {isAr ? 'لغة التفريغ' : 'Transcription Language'}
                </label>
                <select
                  value={cfg.language}
                  onChange={(e) => void patchConfig({ language: e.target.value })}
                  className="w-full rounded-xl border border-[#2E2523] bg-[#0E0B0A] px-3.5 py-2.5 text-sm text-white focus:border-[#FF421C] focus:outline-none"
                >
                  {LANGUAGES.map((l) => (
                    <option key={l.value} value={l.value}>
                      {isAr ? l.ar : l.en}
                    </option>
                  ))}
                </select>
              </div>

              <div className="space-y-3 border-t border-[#261F1D] pt-4">
                <label className="flex cursor-pointer items-center justify-between gap-4">
                  <span className="text-sm text-white">
                    {isAr ? 'اللصق التلقائي مكان المؤشر في أي تطبيق' : 'Auto-paste at active cursor'}
                  </span>
                  <input
                    type="checkbox"
                    checked={cfg.autoPaste}
                    onChange={(e) => void patchConfig({ autoPaste: e.target.checked })}
                    className="h-5 w-5 accent-[#FF421C]"
                  />
                </label>
                <label className="flex cursor-pointer items-center justify-between gap-4">
                  <span className="text-sm text-white">
                    {isAr ? 'الحفاظ على محتوى الحافظة (Clipboard) الأصلي' : 'Preserve original clipboard after paste'}
                  </span>
                  <input
                    type="checkbox"
                    checked={cfg.restoreClipboard}
                    onChange={(e) => void patchConfig({ restoreClipboard: e.target.checked })}
                    className="h-5 w-5 accent-[#FF421C]"
                  />
                </label>
                <label className="flex cursor-pointer items-center justify-between gap-4">
                  <span className="text-sm text-white">
                    {isAr ? 'الأسلوب النظيف (إزالة الحشو والتأتأة)' : 'Clean dictation (remove fillers)'}
                  </span>
                  <input
                    type="checkbox"
                    checked={cfg.style === 'clean'}
                    onChange={(e) => void patchConfig({ style: e.target.checked ? 'clean' : 'verbatim' })}
                    className="h-5 w-5 accent-[#FF421C]"
                  />
                </label>
              </div>
            </div>
          </div>
        )}
      </main>
    </div>
  )
}

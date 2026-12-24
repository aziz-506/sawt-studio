import React, { useEffect, useRef, useState } from 'react';
import { SawtMascot, type MascotMood } from './components/SawtMascot';

interface DemoWord {
  text: string;
  start: number;
  end: number;
}

const DEMO_TEXT =
  'كان في الصالات اللي موجودة وجايبين معاهم أعتقد United States Sports Academy مدربين في كل أنواع';

const DEMO_WORDS: DemoWord[] = [
  { text: 'كان', start: 0.77, end: 0.97 },
  { text: 'في', start: 0.97, end: 1.12 },
  { text: 'الصالات', start: 1.12, end: 1.76 },
  { text: 'اللي', start: 1.76, end: 1.93 },
  { text: 'موجودة', start: 1.93, end: 2.43 },
  { text: 'وجايبين', start: 2.43, end: 3.04 },
  { text: 'معاهم', start: 3.04, end: 3.67 },
  { text: 'أعتقد', start: 4.03, end: 4.59 },
  { text: 'United', start: 4.7, end: 5.0 },
  { text: 'States', start: 5.0, end: 5.36 },
  { text: 'Sports', start: 5.36, end: 5.7 },
  { text: 'Academy', start: 5.7, end: 6.23 },
  { text: 'مدربين', start: 6.33, end: 6.87 },
  { text: 'في', start: 6.87, end: 7.07 },
  { text: 'كل', start: 7.07, end: 7.24 },
  { text: 'أنواع', start: 7.24, end: 7.6 },
];

const RELEASE_VERSION = 'v1.4.0';
const GITHUB_REPO = 'https://github.com/aziz-506/sawt-studio';
const GITHUB_RELEASES = `${GITHUB_REPO}/releases/latest`;
const WIN_DOWNLOAD_URL = `${GITHUB_REPO}/releases/download/${RELEASE_VERSION}/Sawt-Flow_1.4.0_x64-setup.exe`;
const ANDROID_DOWNLOAD_URL = `${GITHUB_REPO}/releases/download/${RELEASE_VERSION}/SawtFlow-android-arm64.apk`;
const HF_NANO_URL = 'https://huggingface.co/aziz506/sawt-transcribe-2.0-nano';
const HF_FULL_URL = 'https://huggingface.co/aziz506/sawt-transcribe-2.0';
const FULL_DEMO_VIDEO_URL = 'https://huggingface.co/aziz506/sawt-transcribe-2.0-nano/resolve/main/assets/demo.mp4';

const MOOD_CYCLE: MascotMood[] = ['idle', 'listening', 'thinking', 'happy'];

export default function App() {
  const [lang, setLang] = useState<'ar' | 'en'>('ar');
  const isAr = lang === 'ar';

  // Interactive mascot vs video stage switcher
  const [stageTab, setStageTab] = useState<'mascot' | 'video'>('mascot');
  const [mood, setMood] = useState<MascotMood>('listening');
  const [copiedId, setCopiedId] = useState<string | null>(null);

  // Compact 10ms Saudi + English sample proof audio player
  const audioRef = useRef<HTMLAudioElement | null>(null);
  const [isPlaying, setIsPlaying] = useState(false);
  const [currentTime, setCurrentTime] = useState(0);

  useEffect(() => {
    document.documentElement.lang = lang;
    document.documentElement.dir = isAr ? 'rtl' : 'ltr';
  }, [lang, isAr]);

  useEffect(() => {
    const el = audioRef.current;
    if (!el) return;
    const onTime = () => setCurrentTime(el.currentTime);
    const onPlay = () => setIsPlaying(true);
    const onPause = () => setIsPlaying(false);
    el.addEventListener('timeupdate', onTime);
    el.addEventListener('play', onPlay);
    el.addEventListener('pause', onPause);
    el.addEventListener('ended', onPause);
    return () => {
      el.removeEventListener('timeupdate', onTime);
      el.removeEventListener('play', onPlay);
      el.removeEventListener('pause', onPause);
      el.removeEventListener('ended', onPause);
    };
  }, []);

  const togglePlay = () => {
    const el = audioRef.current;
    if (!el) return;
    if (el.paused) {
      el.play().catch(() => {});
    } else {
      el.pause();
    }
  };

  const seekToWord = (startSec: number) => {
    const el = audioRef.current;
    if (!el) return;
    el.currentTime = startSec + 0.005;
    setCurrentTime(startSec + 0.005);
    el.play().catch(() => {});
  };

  const copyText = (id: string, value: string) => {
    navigator.clipboard?.writeText(value).catch(() => {});
    setCopiedId(id);
    setTimeout(() => setCopiedId(null), 1800);
  };

  const words = DEMO_WORDS;
  const activeIdx = words.findIndex(
    (w, i) => currentTime >= w.start && (currentTime < w.end || (i === words.length - 1 && currentTime <= w.end + 0.15))
  );

  const cycleMood = () => {
    setMood((m) => MOOD_CYCLE[(MOOD_CYCLE.indexOf(m) + 1) % MOOD_CYCLE.length]);
  };

  const moodLabels: Record<MascotMood, { ar: string; en: string }> = {
    idle: { ar: 'جاهز', en: 'Idle' },
    listening: { ar: 'يستمع لصوتك', en: 'Listening' },
    thinking: { ar: 'يحوّل الكلام', en: 'Transcribing' },
    happy: { ar: 'تم الإدراج ✓', en: 'Inserted ✓' },
  };

  return (
    <div className="min-h-screen bg-[#0E0B0A] text-white">
      {/* Crisp Top Navigation */}
      <header className="sticky top-0 z-30 border-b border-[#251E1C] bg-[#0E0B0A]/92 backdrop-blur-md">
        <div className="mx-auto flex max-w-6xl items-center justify-between px-5 py-3.5">
          <div className="flex items-center gap-3">
            <SawtMascot mood="idle" size={38} rounded={11} />
            <div>
              <div className="text-base font-bold leading-tight text-white">
                {isAr ? 'صَوت فلو' : 'Sawt Flow'}
              </div>
              <div className="text-[11px] font-medium text-[#A69C98] font-en">
                Cohere Transcribe 2.0 · Apache 2.0
              </div>
            </div>
          </div>

          <div className="flex items-center gap-2.5">
            <a
              href={GITHUB_REPO}
              target="_blank"
              rel="noreferrer"
              className="rounded-full border border-[#2E2523] bg-[#181312] px-3.5 py-1.5 text-xs font-semibold text-[#E8E0DD] transition-colors hover:border-[#FF421C] hover:text-white"
            >
              GitHub
            </a>
            <button
              type="button"
              onClick={() => setLang(isAr ? 'en' : 'ar')}
              className="cursor-pointer rounded-full border border-[#2E2523] bg-[#181312] px-3.5 py-1.5 text-xs font-semibold text-white transition-colors hover:border-white/40"
            >
              {isAr ? 'EN' : 'عربي'}
            </button>
          </div>
        </div>
      </header>

      <main className="mx-auto max-w-6xl px-5 pb-20 pt-10 md:pt-14">
        {/* HERO — Direct, Distraction-Free App Download + Living Character Stage */}
        <section className="grid grid-cols-1 items-center gap-10 lg:grid-cols-12">
          {/* Copy & Download CTA Column */}
          <div className="space-y-6 lg:col-span-6">
            <div className="inline-flex items-center gap-2 rounded-full border border-[#FF421C]/40 bg-[#FF421C]/12 px-3.5 py-1.5 text-xs font-semibold text-[#FF7B61]">
              <span className="h-2 w-2 rounded-full bg-[#FF421C]" />
              {isAr
                ? 'أوفلاين 100% على جهازك · مجاني ومفتوح المصدر · بدون Python'
                : '100% Offline On-Device · Open Source · Zero Python'}
            </div>

            <h1 className="text-4xl font-extrabold leading-[1.18] tracking-tight text-white sm:text-5xl">
              {isAr ? (
                <>
                  تكلّم بطبيعتك،
                  <br />
                  <span className="text-[#FF421C]">وينكتب كلامك فوراً</span> في أي تطبيق.
                </>
              ) : (
                <>
                  Speak naturally,
                  <br />
                  <span className="text-[#FF421C]">flow straight into</span> any app.
                </>
              )}
            </h1>

            <p className="max-w-xl text-base leading-relaxed text-[#B9AEA9] sm:text-lg">
              {isAr
                ? 'بديل Wispr Flow المحلي للويندوز والأندرويد. يفهم اللهجة السعودية والخليجية والتبديل عربي–إنجليزي و14 لغة تلقائياً — نزّل التطبيق، حمّل النموذج داخله بضغطة زر، وابدأ فوراً.'
                : 'A local open-source Wispr Flow alternative for Windows and Android. Understands Saudi/Gulf Arabic, Arabic–English code-switching, and 14 languages offline — install the app, download the model inside, and dictate anywhere.'}
            </p>

            {/* Primary Download Buttons */}
            <div className="flex flex-col gap-3 pt-1 sm:flex-row sm:flex-wrap">
              <a
                href={WIN_DOWNLOAD_URL}
                className="inline-flex items-center justify-center gap-2.5 rounded-2xl bg-[#FF421C] px-6 py-3.5 text-sm font-bold text-white transition-colors hover:bg-[#E63612] active:bg-[#CC2E0E]"
              >
                <svg className="h-4 w-4 shrink-0" viewBox="0 0 24 24" fill="currentColor" aria-hidden="true">
                  <path d="M3 5.55 10.35 4.5v7.1H3V5.55Zm8.4-1.2L21 3v8.6h-9.6V4.35ZM3 12.6h7.35v7.05L3 18.6v-6Zm8.4 0H21V21l-9.6-1.35V12.6Z" />
                </svg>
                <span>{isAr ? 'تحميل للويندوز (.exe)' : 'Download for Windows (.exe)'}</span>
                <span className="rounded-md bg-black/20 px-1.5 py-0.5 text-[11px] font-en font-semibold">2.2 MB</span>
              </a>

              <a
                href={ANDROID_DOWNLOAD_URL}
                className="inline-flex items-center justify-center gap-2.5 rounded-2xl border border-[#352B28] bg-white px-6 py-3.5 text-sm font-bold text-[#0E0B0A] transition-colors hover:bg-[#F2ECE9]"
              >
                <svg className="h-4 w-4 shrink-0 text-[#FF421C]" viewBox="0 0 24 24" fill="currentColor" aria-hidden="true">
                  <path d="M17.6 9.48 19.44 6.3a.5.5 0 0 0-.87-.5l-1.88 3.24a11.4 11.4 0 0 0-9.38 0L5.43 5.8a.5.5 0 1 0-.87.5l1.84 3.18A10.6 10.6 0 0 0 1 18h22a10.6 10.6 0 0 0-5.4-8.52ZM7 14.5a1.25 1.25 0 1 1 0-2.5 1.25 1.25 0 0 1 0 2.5Zm10 0a1.25 1.25 0 1 1 0-2.5 1.25 1.25 0 0 1 0 2.5Z" />
                </svg>
                <span>{isAr ? 'تحميل للأندرويد (.apk)' : 'Download for Android (.apk)'}</span>
                <span className="rounded-md bg-[#0E0B0A]/10 px-1.5 py-0.5 text-[11px] font-en font-semibold">15 MB</span>
              </a>
            </div>

            <div className="flex flex-wrap items-center gap-x-5 gap-y-2 text-xs text-[#9C918D]">
              <a href={GITHUB_RELEASES} target="_blank" rel="noreferrer" className="underline decoration-[#4A3C38] underline-offset-4 hover:text-white">
                {isAr ? 'نسخ macOS · Linux (.AppImage / .deb) · MSI' : 'macOS · Linux (.AppImage / .deb) · MSI'}
              </a>
              <span>·</span>
              <a href={HF_NANO_URL} target="_blank" rel="noreferrer" className="hover:text-white">
                {isAr ? 'نموذج Nano 450M (335 MB)' : 'Nano 450M (335 MB)'}
              </a>
              <span>·</span>
              <a href={HF_FULL_URL} target="_blank" rel="noreferrer" className="hover:text-white">
                {isAr ? 'نموذج Full 2B (1.40 GB)' : 'Full 2B (1.40 GB)'}
              </a>
            </div>
          </div>

          {/* Vermilion Character & Video Stage Column */}
          <div className="lg:col-span-6">
            <div className="overflow-hidden rounded-[28px] border border-[#2C2421] bg-[#161211]">
              {/* Clean Stage Switcher */}
              <div className="flex items-center justify-between border-b border-[#261F1D] px-4 py-3">
                <div className="flex items-center gap-1.5 rounded-full bg-[#0E0B0A] p-1">
                  <button
                    type="button"
                    onClick={() => setStageTab('mascot')}
                    className={`cursor-pointer rounded-full px-3.5 py-1.5 text-xs font-bold transition-colors ${
                      stageTab === 'mascot'
                        ? 'bg-[#FF421C] text-white'
                        : 'text-[#A69C98] hover:text-white'
                    }`}
                  >
                    {isAr ? 'شخصية صَوت التفاعلية' : 'Live Mascot'}
                  </button>
                  <button
                    type="button"
                    onClick={() => setStageTab('video')}
                    className={`cursor-pointer rounded-full px-3.5 py-1.5 text-xs font-bold transition-colors ${
                      stageTab === 'video'
                        ? 'bg-[#FF421C] text-white'
                        : 'text-[#A69C98] hover:text-white'
                    }`}
                  >
                    {isAr ? 'فيديو الإطلاق (HD)' : 'Launch Film (HD)'}
                  </button>
                </div>

                {stageTab === 'mascot' && (
                  <span className="text-xs font-semibold text-[#FF7B61]">
                    {isAr ? moodLabels[mood].ar : moodLabels[mood].en}
                  </span>
                )}
              </div>

              {stageTab === 'mascot' ? (
                <div className="flex flex-col items-center bg-[#FF421C] px-6 pb-6 pt-8">
                  <SawtMascot
                    mood={mood}
                    amplitude={mood === 'listening' ? 0.72 : 0.25}
                    size={220}
                    rounded={34}
                    trackCursor
                    onClick={cycleMood}
                    className="shadow-[0_24px_60px_rgba(0,0,0,0.22)]"
                  />

                  {/* Simulated Wispr Pill Mood Controls */}
                  <div className="mt-6 flex flex-wrap items-center justify-center gap-2 rounded-2xl bg-[#120E0D] p-2">
                    {MOOD_CYCLE.map((m) => (
                      <button
                        key={m}
                        type="button"
                        onClick={() => setMood(m)}
                        className={`cursor-pointer rounded-xl px-3.5 py-2 text-xs font-bold transition-colors ${
                          mood === m
                            ? 'bg-[#FF421C] text-white'
                            : 'text-[#B5AAA5] hover:bg-white/8 hover:text-white'
                        }`}
                      >
                        {isAr ? moodLabels[m].ar : moodLabels[m].en}
                      </button>
                    ))}
                  </div>
                </div>
              ) : (
                <div className="bg-black">
                  <video
                    src={FULL_DEMO_VIDEO_URL}
                    poster="./brand/logo.png"
                    controls
                    playsInline
                    className="aspect-video w-full bg-black"
                  />
                  <div className="flex items-center justify-between border-t border-[#261F1D] bg-[#161211] px-4 py-2.5 text-xs text-[#A69C98]">
                    <span>{isAr ? 'عرض تطبيق الويندوز والأندرويد والنماذج الأوفلاين' : 'Desktop, Android & offline GGUF showcase'}</span>
                    <a href="./brand/mascot.mp4" target="_blank" rel="noreferrer" className="font-semibold text-[#FF7B61] hover:underline">
                      {isAr ? 'أنيميشن الشخصية ↗' : 'Mascot clip ↗'}
                    </a>
                  </div>
                </div>
              )}
            </div>
          </div>
        </section>

        {/* 3 CRYSTAL-CLEAR STEPS */}
        <section className="mt-16">
          <div className="mb-6 flex items-end justify-between">
            <h2 className="text-2xl font-extrabold text-white">
              {isAr ? 'كيف يشتغل في 3 خطوات بسيطة؟' : 'Up and running in 3 steps'}
            </h2>
          </div>

          <div className="grid grid-cols-1 gap-4 md:grid-cols-3">
            {[
              {
                num: '01',
                titleAr: 'نزّل التطبيق بدون تعقيد',
                titleEn: 'Install with zero dependencies',
                descAr: 'ثبّت تطبيق الويندوز (.exe) أو الأندرويد (.apk) مباشرة — بدون Python ولا إعدادات سحابية ولا اشتراكات.',
                descEn: 'Install the native Windows (.exe) or Android (.apk) app — no Python, no accounts, no cloud subscription.',
              },
              {
                num: '02',
                titleAr: 'حمّل النموذج من داخل التطبيق',
                titleEn: 'Download model inside the app',
                descAr: 'بضغطة زر اختر Nano (335 MB) للأجهزة العادية والجوال (أسرع 6.5x على CPU) أو Full 2B (1.40 GB) لأعلى دقة.',
                descEn: 'Pick Nano (335 MB, 6.5x real-time on CPU & Android) or Full 2B (1.40 GB) with one click inside the app.',
              },
              {
                num: '03',
                titleAr: 'اضغط وتكلّم في أي مكان',
                titleEn: 'Dictate inside any app',
                descAr: 'على الويندوز اضغط Ctrl + Win، وعلى الأندرويد تظهر شخصية صَوت العائمة تلقائياً فوق الكيبورد عند أي خانة بحث أو كتابة مع زر تراجع Undo.',
                descEn: 'Press Ctrl + Win on Windows, or tap the floating Sawt buddy that pops up automatically above your Android keyboard — with 1-tap Undo.',
              },
            ].map((step) => (
              <div
                key={step.num}
                className="rounded-3xl border border-[#2A2220] bg-[#171312] p-6"
              >
                <div className="mb-4 inline-flex h-10 w-10 items-center justify-center rounded-xl bg-[#FF421C] text-sm font-extrabold text-white font-en">
                  {step.num}
                </div>
                <h3 className="text-lg font-bold text-white">
                  {isAr ? step.titleAr : step.titleEn}
                </h3>
                <p className="mt-2 text-sm leading-relaxed text-[#A89E9A]">
                  {isAr ? step.descAr : step.descEn}
                </p>
              </div>
            ))}
          </div>
        </section>

        {/* PLATFORM HIGHLIGHTS (DESKTOP vs ANDROID) */}
        <section className="mt-14 grid grid-cols-1 gap-5 md:grid-cols-2">
          <div className="rounded-3xl border border-[#2A2220] bg-[#171312] p-6 sm:p-7">
            <div className="flex items-center justify-between">
              <span className="rounded-full bg-[#FF421C]/15 px-3 py-1 text-xs font-bold text-[#FF7B61]">
                Windows · macOS · Linux
              </span>
              <span dir="ltr" className="rounded-lg border border-[#322825] bg-[#0E0B0A] px-2.5 py-1 text-xs font-bold text-white font-mono-code">
                Ctrl + Win
              </span>
            </div>
            <h3 className="mt-4 text-xl font-extrabold text-white">
              {isAr ? 'تطبيق الكمبيوتر (مثل Wispr Flow)' : 'Desktop App (Wispr Flow Style)'}
            </h3>
            <ul className="mt-3 space-y-2.5 text-sm text-[#B8ADA8]">
              <li>• {isAr ? 'يدعم وضع الضغطتين الافتراضي أو الضغط المستمر (Hold-to-Talk).' : 'Supports 2-press toggle (default) or hold-to-talk.'}</li>
              <li>• {isAr ? 'يلصق النص تلقائياً مكان المؤشر حتى لو الكيبورد عربي مع حفظ حافظتك الأصلية.' : 'Auto-pastes at cursor even under Arabic keyboard layout while preserving clipboard.'}</li>
              <li>• {isAr ? 'سجل أمان (Undo Vault) يحفظ كلامك والصوت مع Ctrl+Alt+Z للتراجع و Ctrl+Shift+V لإعادة اللصق.' : 'Safety Vault saves every dictation + 16kHz WAV with global Undo & Re-Paste hotkeys.'}</li>
            </ul>
          </div>

          <div className="rounded-3xl border border-[#2A2220] bg-[#171312] p-6 sm:p-7">
            <div className="flex items-center justify-between">
              <span className="rounded-full bg-[#FF421C]/15 px-3 py-1 text-xs font-bold text-[#FF7B61]">
                Android ARM64 · Offline
              </span>
              <span className="rounded-lg border border-[#322825] bg-[#0E0B0A] px-2.5 py-1 text-xs font-bold text-white font-mono-code">
                335 MB GGUF
              </span>
            </div>
            <h3 className="mt-4 text-xl font-extrabold text-white">
              {isAr ? 'تطبيق الأندرويد الأوفلاين' : 'Offline Android App'}
            </h3>
            <ul className="mt-3 space-y-2.5 text-sm text-[#B8ADA8]">
              <li>• {isAr ? 'تظهر شخصية صَوت العائمة تلقائياً فوق الكيبورد عند فتح أي خانة بحث أو كتابة.' : 'Floating Sawt mascot pops up automatically above your keyboard in any text/search field.'}</li>
              <li>• {isAr ? 'تنجذب مغناطيسياً لـ 6 مواضع على أطراف الشاشة ولا تعلق بنص الشاشة أبداً.' : 'Magnetically snaps to 6 clean edge slots — never blocks the center of your screen.'}</li>
              <li>• {isAr ? 'إدراج فوري مع زر تراجع Undo، أو بطاقة نسخ عائمة مؤقتة لو كنت خارج خانة كتابة.' : 'Instant field insertion with 1-tap Undo, or temporary floating Copy card outside text fields.'}</li>
            </ul>
          </div>
        </section>

        {/* COMPACT INTERACTIVE 10MS SAUDI + ENGLISH PROOF */}
        <section className="mt-14 rounded-3xl border border-[#2A2220] bg-[#171312] p-6 sm:p-7">
          <div className="flex flex-wrap items-center justify-between gap-4 border-b border-[#261F1D] pb-4">
            <div>
              <h2 className="text-lg font-extrabold text-white">
                {isAr ? 'جرّب دقة اللهجة السعودية + الإنجليزي (توقيت 10ms لكل كلمة)' : 'Hear real Saudi Arabic + English accuracy (10ms timestamps)'}
              </h2>
              <p className="mt-1 text-xs text-[#A69C98]">
                {isAr ? 'اضغط تشغيل أو انقر على أي كلمة للانتقال مباشرة لموضعها في الصوت.' : 'Press play or click any word to jump straight to its timestamp.'}
              </p>
            </div>
            <div className="flex items-center gap-2">
              <button
                type="button"
                onClick={togglePlay}
                className="cursor-pointer rounded-full bg-[#FF421C] px-5 py-2 text-xs font-bold text-white transition-colors hover:bg-[#E63612]"
              >
                {isPlaying ? (isAr ? 'إيقاف مؤقت' : 'Pause') : (isAr ? 'تشغيل العينة ▸' : 'Play Sample ▸')}
              </button>
              <button
                type="button"
                onClick={() => copyText('sample', DEMO_TEXT)}
                className="cursor-pointer rounded-full border border-[#322825] bg-[#0E0B0A] px-4 py-2 text-xs font-semibold text-white hover:border-[#FF421C]"
              >
                {copiedId === 'sample' ? (isAr ? 'تم النسخ ✓' : 'Copied ✓') : (isAr ? 'نسخ النص' : 'Copy')}
              </button>
            </div>
          </div>

          <audio ref={audioRef} src="./sample/saudi_podcast_sample.wav" preload="metadata" className="hidden" />

          <div className="mt-5 flex flex-wrap items-center gap-2 text-lg font-semibold leading-loose sm:text-xl" dir="rtl">
            {words.map((w, idx) => {
              const isEn = /^[A-Za-z0-9]/.test(w.text);
              const isActive = idx === activeIdx;
              return (
                <button
                  key={`${w.start}-${idx}`}
                  type="button"
                  dir={isEn ? 'ltr' : 'rtl'}
                  onClick={() => seekToWord(w.start)}
                  className={`cursor-pointer rounded-xl px-2.5 py-0.5 transition-colors ${
                    isActive
                      ? 'bg-[#FF421C] text-white'
                      : isEn
                        ? 'bg-[#261E1C] text-[#FF8C73] font-en hover:bg-[#332724]'
                        : 'text-[#F3ECE9] hover:bg-[#241D1B]'
                  }`}
                >
                  {w.text}
                </button>
              );
            })}
          </div>
        </section>

        {/* CLI / DEVELOPER FOOTER BAR */}
        <section className="mt-10 flex flex-col items-start justify-between gap-4 rounded-2xl border border-[#261F1D] bg-[#14100F] px-5 py-4 sm:flex-row sm:items-center">
          <div className="text-xs text-[#A69C98]">
            <span className="font-bold text-white">{isAr ? 'للمطورين (مثل Whisper CLI): ' : 'Whisper-style CLI: '}</span>
            <code dir="ltr" className="rounded bg-[#0E0B0A] px-2 py-1 text-[#FF8C73] font-mono-code">
              sawt podcast.mp3 --model auto --format srt
            </code>
          </div>
          <div className="flex items-center gap-4 text-xs text-[#A69C98]">
            <a href={GITHUB_REPO} target="_blank" rel="noreferrer" className="hover:text-white">
              github.com/aziz-506/sawt-studio
            </a>
            <a href={HF_NANO_URL} target="_blank" rel="noreferrer" className="hover:text-white">
              huggingface.co/aziz506
            </a>
          </div>
        </section>
      </main>
    </div>
  );
}

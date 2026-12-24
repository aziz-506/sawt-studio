import { useEffect, useRef, useState } from 'react';
import { HugeiconsIcon } from '@hugeicons/react';
import {
  CheckmarkCircle02Icon,
  Download01Icon,
  PauseIcon,
  PlayIcon,
  SmartPhone01Icon,
  SparklesIcon,
  LaptopIcon,
} from '@hugeicons/core-free-icons';
import {
  GlassBadge,
  GlassButton,
  GlassButtonGroup,
  GlassButtonGroupItem,
  GlassCard,
  GlassStyles,
  GlassSurfaceProvider,
  GlassTabs,
} from '@/components/liquid-glass';
import { SawtMascot, type MascotMood } from '@/components/SawtMascot';

const SAMPLE_WORDS = [
  { text: 'كان', start: 0.48, end: 0.69 },
  { text: 'في', start: 0.69, end: 0.92 },
  { text: 'الصالات', start: 0.92, end: 1.54 },
  { text: 'اللي', start: 1.54, end: 1.88 },
  { text: 'موجودة', start: 1.88, end: 2.34 },
  { text: 'و', start: 2.42, end: 2.58 },
  { text: 'جايبين', start: 2.58, end: 3.12 },
  { text: 'معاهم', start: 3.12, end: 3.62 },
  { text: 'أعتقد', start: 3.68, end: 4.18 },
  { text: 'United', start: 4.42, end: 4.86 },
  { text: 'States', start: 4.86, end: 5.24 },
  { text: 'Sports', start: 5.24, end: 5.7 },
  { text: 'Academy', start: 5.7, end: 6.23 },
  { text: 'مدربين', start: 6.33, end: 6.87 },
  { text: 'في', start: 6.87, end: 7.07 },
  { text: 'كل', start: 7.07, end: 7.24 },
  { text: 'أنواع', start: 7.24, end: 7.6 },
];

const RELEASE_VERSION = 'v1.5.0';
const GITHUB_REPO = 'https://github.com/aziz-506/sawt-studio';
const GITHUB_RELEASES = `${GITHUB_REPO}/releases/latest`;
const WIN_DOWNLOAD_URL = `${GITHUB_REPO}/releases/download/${RELEASE_VERSION}/Sawt-Flow_1.5.0_x64-setup.exe`;
const ANDROID_DOWNLOAD_URL = `${GITHUB_REPO}/releases/download/${RELEASE_VERSION}/SawtFlow-android-arm64.apk`;
const HF_NANO_URL = 'https://huggingface.co/aziz506/sawt-transcribe-2.0-nano';
const HF_FULL_URL = 'https://huggingface.co/aziz506/sawt-transcribe-2.0';
const FULL_DEMO_VIDEO_URL = 'https://huggingface.co/aziz506/sawt-transcribe-2.0-nano/resolve/main/assets/demo.mp4';

const MOOD_CYCLE: MascotMood[] = ['idle', 'listening', 'thinking', 'happy'];

export default function App() {
  const [lang, setLang] = useState<'ar' | 'en'>('ar');
  const isAr = lang === 'ar';

  const [stageTab, setStageTab] = useState<'mascot' | 'video'>('mascot');
  const [mood, setMood] = useState<MascotMood>('listening');

  const audioRef = useRef<HTMLAudioElement | null>(null);
  const [isPlaying, setIsPlaying] = useState(false);
  const [currentTime, setCurrentTime] = useState(0);

  useEffect(() => {
    document.documentElement.lang = lang;
    document.documentElement.dir = isAr ? 'rtl' : 'ltr';
    document.documentElement.classList.add('dark');
  }, [lang, isAr]);

  const toggleSample = () => {
    const el = audioRef.current;
    if (!el) return;
    if (el.paused) {
      void el.play();
      setIsPlaying(true);
      setMood('listening');
    } else {
      el.pause();
      setIsPlaying(false);
    }
  };

  const seekWord = (startSec: number) => {
    const el = audioRef.current;
    if (!el) return;
    el.currentTime = startSec;
    void el.play();
    setIsPlaying(true);
    setMood('listening');
  };

  const cycleMood = () => {
    setMood((prev) => MOOD_CYCLE[(MOOD_CYCLE.indexOf(prev) + 1) % MOOD_CYCLE.length]);
  };

  return (
    <GlassSurfaceProvider surface="liquid">
      <GlassStyles />
      <div className="relative min-h-screen overflow-x-clip bg-[#0E0B0A] text-white">
        {/* Vibrant Vermilion + Coral Ambient Art Backdrop so clear Liquid Glass bends real color & light */}
        <div
          aria-hidden="true"
          className="pointer-events-none fixed inset-0 z-0"
          style={{
            background:
              'radial-gradient(62% 48% at 18% 12%, rgba(255,66,28,0.44) 0%, rgba(255,96,54,0.14) 48%, rgba(14,11,10,0) 76%), radial-gradient(54% 46% at 84% 26%, rgba(255,112,72,0.34) 0%, rgba(255,66,28,0.10) 46%, rgba(14,11,10,0) 74%), radial-gradient(60% 44% at 50% 94%, rgba(255,66,28,0.30) 0%, rgba(14,11,10,0) 70%)',
          }}
        />

        <div className="relative z-10">
          {/* Top Bar */}
          <header className="sticky top-0 z-30 border-b border-white/10 bg-[#0E0B0A]/65 backdrop-blur-xl">
            <div className="mx-auto flex h-16 max-w-6xl items-center justify-between gap-4 px-5 sm:px-8">
              <div className="flex items-center gap-3">
                <SawtMascot mood={isPlaying ? 'listening' : 'idle'} size={38} rounded={12} />
                <div className="flex items-center gap-2.5">
                  <span className="text-base font-extrabold tracking-tight text-white">
                    {isAr ? 'صَوت فلو' : 'Sawt Flow'}
                  </span>
                  <GlassBadge>{RELEASE_VERSION}</GlassBadge>
                </div>
              </div>

              <div className="flex items-center gap-2">
                <GlassButton
                  size="md"
                  material="clear"
                  onClick={() => setLang((prev) => (prev === 'ar' ? 'en' : 'ar'))}
                >
                  {isAr ? 'EN' : 'عربي'}
                </GlassButton>
                <GlassButton
                  asChild
                  size="md"
                  material="tinted"
                  className="bg-[#FF421C] text-white"
                  icon={<HugeiconsIcon icon={Download01Icon} />}
                >
                  <a href="#download">{isAr ? 'تحميل التطبيق' : 'Download'}</a>
                </GlassButton>
              </div>
            </div>
          </header>

          {/* Hero — Vivid Vermilion Canvas with True WebGL2 Liquid Glass Controls */}
          <section className="mx-auto max-w-6xl px-5 pt-10 pb-14 sm:px-8 sm:pt-14">
            <div
              className="relative overflow-hidden rounded-[36px] border border-white/20 p-6 sm:p-10"
              style={{
                background:
                  'linear-gradient(135deg, #FF421C 0%, #E03512 46%, #1D0F0C 100%)',
              }}
            >
              {/* Luminous geometric circles behind glass for rich refraction */}
              <div
                aria-hidden="true"
                className="pointer-events-none absolute -top-20 -right-16 h-72 w-72 rounded-full opacity-55"
                style={{ background: 'radial-gradient(circle, #FFB299 0%, #FF421C 58%, transparent 72%)' }}
              />
              <div
                aria-hidden="true"
                className="pointer-events-none absolute -bottom-24 left-1/3 h-80 w-80 rounded-full opacity-45"
                style={{ background: 'radial-gradient(circle, #FF7954 0%, #FF421C 45%, transparent 72%)' }}
              />

              <div className="relative z-10 grid items-center gap-10 lg:grid-cols-[1.12fr_0.88fr]">
                <div className="space-y-6">
                  <div className="inline-flex items-center gap-2 rounded-full border border-white/25 bg-black/25 px-3.5 py-1.5 text-xs font-semibold text-white">
                    <span className="h-2 w-2 rounded-full bg-white" />
                    <span>
                      {isAr
                        ? 'بديل Wispr Flow الأوفلاين · Liquid Glass · سعودي + إنجليزي + 14 لغة'
                        : '100% Offline Wispr Flow · Liquid Glass · Saudi Arabic, English & 14 Languages'}
                    </span>
                  </div>

                  <h1 className="text-4xl font-extrabold leading-[1.16] tracking-tight text-white sm:text-5xl">
                    {isAr ? (
                      <>
                        تكلّم بطبيعتك…
                        <br />
                        <span className="text-white/95">وصَوت يكتب عنك في كل تطبيق</span>
                      </>
                    ) : (
                      <>
                        Speak naturally.
                        <br />
                        <span className="text-white/95">Type instantly in any app.</span>
                      </>
                    )}
                  </h1>

                  <p className="max-w-xl text-base leading-relaxed text-white/90 sm:text-lg">
                    {isAr
                      ? 'حمّل التطبيق للويندوز أو الأندرويد، ومن داخل التطبيق ينزل نموذج Cohere Transcribe 2.0 الأوفلاين تلقائياً. في الكمبيوتر اضغط Ctrl+Win، وفي الجوال تظهر الفقاعة الزجاجية تلقائياً فوق الكيبورد.'
                      : 'Download Sawt Flow for Windows or Android. The offline Cohere Transcribe 2.0 model downloads inside the app once — press Ctrl+Win on PC or tap the Liquid Glass bubble above your phone keyboard.'}
                  </p>

                  {/* Primary Liquid Glass Download Row (48px uniform row, gap-3 >= 8px) */}
                  <div id="download" className="flex flex-wrap items-center gap-3 pt-1">
                    <GlassButton
                      asChild
                      size="lg"
                      material="clear"
                      icon={<HugeiconsIcon icon={LaptopIcon} />}
                    >
                      <a href={WIN_DOWNLOAD_URL}>
                        {isAr ? 'تحميل للويندوز (.exe)' : 'Download Windows (.exe)'}
                      </a>
                    </GlassButton>

                    <GlassButton
                      asChild
                      size="lg"
                      material="tinted"
                      className="bg-neutral-950/90 text-white"
                      icon={<HugeiconsIcon icon={SmartPhone01Icon} />}
                    >
                      <a href={ANDROID_DOWNLOAD_URL}>
                        {isAr ? 'تحميل للأندرويد (.apk)' : 'Download Android (.apk)'}
                      </a>
                    </GlassButton>
                  </div>

                  <div className="flex flex-wrap items-center gap-4 text-xs text-white/85">
                    <span>{isAr ? 'مجاني ومفتوح المصدر' : 'Free & Open Source'}</span>
                    <span>•</span>
                    <span>{isAr ? 'يعمل 100% بدون إنترنت' : '100% Offline Private'}</span>
                    <span>•</span>
                    <a
                      href={GITHUB_RELEASES}
                      target="_blank"
                      rel="noreferrer"
                      className="font-semibold text-white underline underline-offset-4 hover:text-white/80"
                    >
                      {isAr ? 'نسخ macOS و Linux (.dmg / .AppImage)' : 'macOS & Linux (.dmg / .AppImage)'}
                    </a>
                  </div>
                </div>

                {/* Right: Live Refracting GlassCard Mascot & Video Stage */}
                <GlassCard live className="w-full rounded-[30px] p-5 text-white">
                  <div className="mb-4 flex items-center justify-between gap-3">
                    <GlassTabs
                      aria-label={isAr ? 'معاينة صَوت' : 'Sawt Preview'}
                      size="sm"
                      value={stageTab}
                      onValueChange={(v) => setStageTab(v as 'mascot' | 'video')}
                      highlightClassName="bg-[#FF421C] text-white"
                      options={[
                        { value: 'mascot', label: isAr ? 'الشخصية الحية' : 'Live Mascot' },
                        { value: 'video', label: isAr ? 'فيديو الإطلاق' : 'Launch Film' },
                      ]}
                    />

                    {stageTab === 'mascot' && (
                      <GlassButton
                        size="sm"
                        material="clear"
                        icon={<HugeiconsIcon icon={SparklesIcon} />}
                        onClick={cycleMood}
                      >
                        {isAr ? 'حرّكها' : 'Animate'}
                      </GlassButton>
                    )}
                  </div>

                  {stageTab === 'mascot' ? (
                    <div className="flex flex-col items-center justify-center rounded-[22px] bg-[#FF421C] px-6 py-9 shadow-inner">
                      <button
                        type="button"
                        onClick={cycleMood}
                        aria-label="Animate Sawt Mascot"
                        className="cursor-pointer transition-transform duration-150 hover:scale-[1.03] active:scale-[0.97]"
                      >
                        <SawtMascot
                          mood={mood}
                          amplitude={mood === 'listening' ? 0.72 : 0.28}
                          size={190}
                          rounded={44}
                          trackCursor
                        />
                      </button>

                      <div className="mt-6">
                        <GlassButtonGroup aria-label="Mascot Moods" size="sm" material="clear">
                          {(['idle', 'listening', 'thinking', 'happy'] as const).map((m) => (
                            <GlassButtonGroupItem
                              key={m}
                              onClick={() => setMood(m)}
                              aria-pressed={mood === m}
                              className={mood === m ? 'font-extrabold text-white' : 'text-white/75'}
                            >
                              {isAr
                                ? m === 'idle'
                                  ? 'هادئ'
                                  : m === 'listening'
                                    ? 'يسمعك'
                                    : m === 'thinking'
                                      ? 'يفكّر'
                                      : 'تم ✓'
                                : m}
                            </GlassButtonGroupItem>
                          ))}
                        </GlassButtonGroup>
                      </div>
                    </div>
                  ) : (
                    <div className="overflow-hidden rounded-[22px] bg-black">
                      <video
                        src={FULL_DEMO_VIDEO_URL}
                        poster="./brand/favicon.png"
                        controls
                        playsInline
                        preload="metadata"
                        className="aspect-video w-full object-cover"
                      />
                    </div>
                  )}

                  <div className="mt-3.5 flex items-center justify-between px-1 text-xs text-white/85">
                    <span>
                      {stageTab === 'mascot'
                        ? isAr
                          ? 'حرّك الماوس — العيون تتابعك وتومض!'
                          : 'Move cursor — eyes track & blink!'
                        : isAr
                          ? 'عرض إطلاق صَوت فلو بدقة HD'
                          : 'Sawt Flow HD launch film'}
                    </span>
                    <a
                      href="./brand/mascot.mp4"
                      target="_blank"
                      rel="noreferrer"
                      className="font-bold text-white underline underline-offset-4 hover:opacity-80"
                    >
                      {isAr ? 'مقطع الشخصية ↗' : 'Mascot clip ↗'}
                    </a>
                  </div>
                </GlassCard>
              </div>
            </div>
          </section>

          {/* 3 Simple Steps */}
          <section className="mx-auto max-w-6xl px-5 py-10 sm:px-8">
            <div className="grid gap-4 md:grid-cols-3">
              {[
                {
                  num: '01',
                  titleAr: 'نزّل التطبيق لجهازك',
                  titleEn: 'Install Sawt Flow',
                  descAr: 'ملف تثبيت واحد للويندوز أو APK للأندرويد — بدون بايثون وبدون أي إعدادات معقدة.',
                  descEn: 'One Windows installer or Android APK — zero Python, zero terminal setup.',
                },
                {
                  num: '02',
                  titleAr: 'حمّل النموذج بضغطة داخل التطبيق',
                  titleEn: '1-Click Offline Model',
                  descAr: 'ينزل Cohere Transcribe 2.0 Nano (335 MB) مرة واحدة ويعمل أوفلاين 100% بسرعة 6.5x.',
                  descEn: 'Download Nano (335 MB) once inside the app — runs 100% offline at 6.5x real-time.',
                },
                {
                  num: '03',
                  titleAr: 'اضغط وتكلّم… ويكتب فوراً',
                  titleEn: 'Speak & Insert Anywhere',
                  descAr: 'تظهر فقاعة Liquid Glass تلقائياً فوق الكيبورد، تدرج النص مباشرة مع Undo أو بطاقة نسخ فورية.',
                  descEn: 'Liquid Glass bubble pops up above your keyboard — inserts directly with Undo or auto-copy.',
                },
              ].map((step) => (
                <div
                  key={step.num}
                  className="rounded-3xl border border-white/10 bg-[#171211]/85 p-6 backdrop-blur-md"
                >
                  <div className="mb-3 inline-flex h-9 w-9 items-center justify-center rounded-xl bg-[#FF421C] font-mono text-xs font-extrabold text-white">
                    {step.num}
                  </div>
                  <h2 className="text-lg font-extrabold text-white">
                    {isAr ? step.titleAr : step.titleEn}
                  </h2>
                  <p className="mt-2 text-sm leading-relaxed text-[#C2B6B1]">
                    {isAr ? step.descAr : step.descEn}
                  </p>
                </div>
              ))}
            </div>
          </section>

          {/* Compact 10ms Saudi + English Proof Strip */}
          <section className="mx-auto max-w-6xl px-5 py-8 sm:px-8">
            <div className="rounded-[30px] border border-white/12 bg-[#171211]/85 p-6 sm:p-7 backdrop-blur-md">
              <div className="flex flex-wrap items-center justify-between gap-4">
                <div>
                  <div className="flex items-center gap-2 text-xs font-bold text-[#FF7B61]">
                    <HugeiconsIcon icon={CheckmarkCircle02Icon} size={15} />
                    <span>{isAr ? 'اختبار حي لدقة اللهجة السعودية + الإنجليزية' : 'Live Saudi Arabic + English Benchmark'}</span>
                  </div>
                  <h3 className="mt-1 text-lg font-extrabold text-white">
                    {isAr ? 'اضغط أي كلمة لتقفز لصوتها بدقة 10ms' : 'Click any word to jump with 10ms alignment'}
                  </h3>
                </div>

                <GlassButton
                  size="md"
                  material="tinted"
                  className="bg-[#FF421C] text-white"
                  onClick={toggleSample}
                  icon={<HugeiconsIcon icon={isPlaying ? PauseIcon : PlayIcon} />}
                >
                  {isPlaying ? (isAr ? 'إيقاف' : 'Pause') : isAr ? 'اسمع العينة' : 'Play Sample'}
                </GlassButton>
              </div>

              <audio
                ref={audioRef}
                src="./sample/saudi_podcast_sample.wav"
                onTimeUpdate={(e) => setCurrentTime(e.currentTarget.currentTime)}
                onEnded={() => setIsPlaying(false)}
              />

              <div className="mt-5 flex flex-wrap gap-2 rounded-2xl border border-white/8 bg-[#0E0B0A]/90 p-4 leading-loose">
                {SAMPLE_WORDS.map((w, idx) => {
                  const active = currentTime >= w.start && currentTime <= w.end + 0.14;
                  const isEn = /^[A-Za-z]+$/.test(w.text);
                  return (
                    <button
                      key={`${w.text}-${idx}`}
                      type="button"
                      dir={isEn ? 'ltr' : 'rtl'}
                      onClick={() => seekWord(w.start)}
                      className={`cursor-pointer rounded-xl px-2.5 py-1 text-base font-semibold transition-all ${
                        active
                          ? 'bg-[#FF421C] text-white shadow-[0_6px_20px_rgba(255,66,28,0.45)]'
                          : 'text-[#EAE2DF] hover:bg-white/10'
                      }`}
                    >
                      {w.text}
                    </button>
                  );
                })}
              </div>
            </div>
          </section>

          {/* Footer */}
          <footer className="mx-auto mt-8 max-w-6xl border-t border-white/10 px-5 py-8 text-xs text-[#A89D99] sm:px-8">
            <div className="flex flex-wrap items-center justify-between gap-4">
              <div className="flex items-center gap-2.5">
                <SawtMascot mood="idle" size={26} rounded={7} />
                <span className="font-bold text-white">Sawt Flow · صَوت فلو {RELEASE_VERSION}</span>
              </div>
              <div className="flex flex-wrap items-center gap-5">
                <a href={HF_NANO_URL} target="_blank" rel="noreferrer" className="hover:text-white">
                  Nano 450M GGUF
                </a>
                <a href={HF_FULL_URL} target="_blank" rel="noreferrer" className="hover:text-white">
                  Transcribe 2.0 (2B)
                </a>
                <a href={GITHUB_REPO} target="_blank" rel="noreferrer" className="hover:text-white">
                  GitHub
                </a>
              </div>
            </div>
          </footer>
        </div>
      </div>
    </GlassSurfaceProvider>
  );
}

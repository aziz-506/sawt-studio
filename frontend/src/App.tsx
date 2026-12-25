import { useEffect, useMemo, useRef, useState } from 'react';
import { HugeiconsIcon } from '@hugeicons/react';
import {
  ArrowUpRight01Icon,
  CheckmarkCircle02Icon,
  Download01Icon,
  LaptopIcon,
  Moon02Icon,
  PauseIcon,
  PlayIcon,
  Shield01Icon,
  SmartPhone01Icon,
  SparklesIcon,
  Sun02Icon,
  ZapIcon,
} from '@hugeicons/core-free-icons';
import {
  GlassButton,
  GlassButtonGroup,
  GlassButtonGroupItem,
  GlassStyles,
  GlassSurfaceProvider,
  GlassTabs,
} from '@/components/liquid-glass';
import { GlassToaster } from '@/components/liquid-glass/glass-toast';
import { FloatingPillPlayground } from '@/components/FloatingPillPlayground';
import { SawtMascot, type MascotMood } from '@/components/SawtMascot';

interface TimedWord {
  text: string;
  start: number;
  end: number;
}

const SAMPLE_WORDS: TimedWord[] = [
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

interface WordRun {
  isLatin: boolean;
  words: Array<TimedWord & { idx: number }>;
}

/**
 * Groups consecutive Latin words ("United States Sports Academy") into a single LTR run
 * so multi-word English phrases read Left-to-Right cleanly inside Arabic RTL layout.
 */
function groupBidiWordRuns(words: TimedWord[]): WordRun[] {
  const runs: WordRun[] = [];
  words.forEach((word, idx) => {
    const isLatin = /^[A-Za-z0-9][A-Za-z0-9'-]*$/.test(word.text);
    const prev = runs[runs.length - 1];
    if (prev && prev.isLatin === isLatin) {
      prev.words.push({ ...word, idx });
    } else {
      runs.push({ isLatin, words: [{ ...word, idx }] });
    }
  });
  return runs;
}

const RELEASE_NUM = '1.9.0-beta';
const RELEASE_VERSION = `v${RELEASE_NUM}`;
const GITHUB_REPO = 'https://github.com/aziz-506/sawt-studio';
const WIN_DOWNLOAD_URL =
  'https://drive.google.com/file/d/10AHqoNyCbYXxPFvq6AgYFAcjPxpqpG-7/view';
const ANDROID_DOWNLOAD_URL =
  'https://drive.google.com/file/d/1sUZ2uAvPwupecZ9KV-aQX9HG0xih1Wc5/view';
const HF_NANO_URL = 'https://huggingface.co/aziz506/sawt-transcribe-2.0-nano';
const HF_FULL_URL = 'https://huggingface.co/aziz506/sawt-transcribe-2.0';
const FULL_DEMO_VIDEO_URL =
  'https://huggingface.co/aziz506/sawt-transcribe-2.0-nano/resolve/main/assets/demo.mp4';

const MOOD_CYCLE: MascotMood[] = ['idle', 'listening', 'thinking', 'happy'];

export default function App() {
  const [lang, setLang] = useState<'ar' | 'en'>('ar');
  const [theme, setTheme] = useState<'dark' | 'light'>('dark');
  const isAr = lang === 'ar';

  const [stageTab, setStageTab] = useState<'mascot' | 'video'>('mascot');
  const [mood, setMood] = useState<MascotMood>('listening');

  const audioRef = useRef<HTMLAudioElement | null>(null);
  const [isPlaying, setIsPlaying] = useState(false);
  const [currentTime, setCurrentTime] = useState(0);

  const wordRuns = useMemo(() => groupBidiWordRuns(SAMPLE_WORDS), []);

  useEffect(() => {
    const html = document.documentElement;
    html.lang = lang;
    html.dir = isAr ? 'rtl' : 'ltr';
    html.classList.toggle('dark', theme === 'dark');
    html.dataset.theme = theme;
  }, [lang, isAr, theme]);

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
    <GlassSurfaceProvider surface="hybrid">
      <GlassStyles />
      <GlassToaster
        side="bottom"
        align="end"
        gather={false}
        title="Sawt Flow"
        labels={isAr ? { less: 'إظهار أقل', clear: 'مسح' } : undefined}
      />

      <div className="relative min-h-screen overflow-x-clip bg-[var(--sawt-bg)] text-[var(--sawt-text)] transition-colors duration-200">
        {/* Ambient Vermilion Glow Stage */}
        <div
          aria-hidden="true"
          className="pointer-events-none fixed inset-0 z-0"
          style={{
            background:
              theme === 'dark'
                ? 'radial-gradient(60% 42% at 18% 8%, rgba(255,66,28,0.28) 0%, rgba(255,96,54,0.07) 48%, rgba(14,11,10,0) 76%), radial-gradient(48% 42% at 86% 24%, rgba(255,112,72,0.18) 0%, rgba(255,66,28,0.05) 46%, rgba(14,11,10,0) 74%)'
                : 'radial-gradient(56% 38% at 18% 8%, rgba(255,66,28,0.13) 0%, rgba(255,122,69,0.05) 50%, rgba(250,248,247,0) 76%), radial-gradient(48% 36% at 86% 22%, rgba(255,112,72,0.10) 0%, rgba(250,248,247,0) 72%)',
          }}
        />

        <div className="relative z-10">
          {/* Top Bar — Plain Matte Editorial Header (uniform 40px controls, crisp non-stretchy glass) */}
          <header className="sticky top-0 z-30 border-b border-[var(--sawt-border)] bg-[var(--sawt-bg)]">
            <div className="mx-auto flex h-16 max-w-6xl items-center justify-between gap-4 px-5 sm:px-8">
              <div className="flex items-center gap-3">
                <SawtMascot mood={isPlaying ? 'listening' : 'idle'} size={38} rounded={12} />
                <div className="flex items-center gap-2.5">
                  <span className="font-en text-base font-extrabold tracking-tight text-[var(--sawt-text)]">
                    Sawt Flow
                  </span>
                  <span className="font-mono-code inline-flex items-center rounded-full bg-[#FF421C] px-2.5 py-0.5 text-[11px] font-bold tracking-tight text-white">
                    v1.9 beta
                  </span>
                </div>
              </div>

              <nav
                aria-label={isAr ? 'التنقل الرئيسي' : 'Primary Navigation'}
                className="hidden items-center gap-6 text-sm font-semibold text-[var(--sawt-muted)] md:flex"
              >
                <a href="#playground" className="transition-colors hover:text-[var(--sawt-text)]">
                  {isAr ? 'مختبر الزجاج' : 'Glass Lab'}
                </a>
                <a href="#how-it-works" className="transition-colors hover:text-[var(--sawt-text)]">
                  {isAr ? 'كيف يعمل' : 'How it works'}
                </a>
                <a href="#benchmark" className="transition-colors hover:text-[var(--sawt-text)]">
                  {isAr ? 'دقة 10ms' : '10ms Proof'}
                </a>
              </nav>

              <div className="flex items-center gap-2">
                <GlassButton
                  size="md"
                  material="tinted"
                  pull={false}
                  tempo="quick"
                  data-testid="theme-toggle"
                  aria-label={
                    theme === 'dark'
                      ? isAr
                        ? 'التبديل للوضع الفاتح'
                        : 'Switch to light theme'
                      : isAr
                        ? 'التبديل للوضع الداكن'
                        : 'Switch to dark theme'
                  }
                  className="w-10 !px-0 bg-[#EAE4E1] text-[#161210] dark:bg-[#231D1B] dark:text-white"
                  icon={<HugeiconsIcon icon={theme === 'dark' ? Sun02Icon : Moon02Icon} />}
                  onClick={() => setTheme((prev) => (prev === 'dark' ? 'light' : 'dark'))}
                />

                <GlassButton
                  size="md"
                  material="tinted"
                  pull={false}
                  tempo="quick"
                  data-testid="lang-toggle"
                  className="bg-[#EAE4E1] text-[#161210] dark:bg-[#231D1B] dark:text-white"
                  onClick={() => setLang((prev) => (prev === 'ar' ? 'en' : 'ar'))}
                >
                  {isAr ? 'EN' : 'عربي'}
                </GlassButton>

                <GlassButton
                  asChild
                  size="md"
                  material="tinted"
                  pull={false}
                  tempo="quick"
                  className="bg-[#FF421C] text-white"
                  icon={<HugeiconsIcon icon={Download01Icon} />}
                >
                  <a href="#download">{isAr ? 'تحميل النسخة' : 'Download'}</a>
                </GlassButton>
              </div>
            </div>
          </header>

          {/* Hero — Vivid Vermilion-to-Obsidian Stage with Real WebGL2 Liquid Glass Controls */}
          <section className="mx-auto max-w-6xl px-5 pt-9 pb-10 sm:px-8 sm:pt-12">
            <div
              className="relative overflow-hidden rounded-[36px] border border-white/15 p-6 text-white sm:p-10"
              style={{
                background: 'linear-gradient(135deg, #FF421C 0%, #D93010 44%, #1A0E0C 100%)',
              }}
            >
              {/* Luminous Pure-DOM Multi-Tone Radial Orbs + Inline SVG Curves for Clear Glass Refraction */}
              <div
                aria-hidden="true"
                className="pointer-events-none absolute -top-24 -right-16 h-80 w-80 rounded-full opacity-60"
                style={{
                  background: 'radial-gradient(circle, #FFC2AA 0%, #FF421C 56%, transparent 74%)',
                }}
              />
              <div
                aria-hidden="true"
                className="pointer-events-none absolute -bottom-28 left-1/4 h-80 w-80 rounded-full opacity-50"
                style={{
                  background: 'radial-gradient(circle, #FF8E66 0%, #FF421C 44%, transparent 72%)',
                }}
              />
              <div
                aria-hidden="true"
                className="pointer-events-none absolute -bottom-16 -left-12 h-72 w-72 rounded-full opacity-45"
                style={{
                  background: 'radial-gradient(circle, #F59E0B 0%, #D93010 48%, transparent 72%)',
                }}
              />
              <svg
                aria-hidden="true"
                className="pointer-events-none absolute inset-0 h-full w-full opacity-20"
                viewBox="0 0 1120 520"
                preserveAspectRatio="none"
              >
                <path
                  d="M 0 380 Q 260 280 540 350 T 1120 300"
                  fill="none"
                  stroke="#FFFFFF"
                  strokeWidth="2"
                />
                <path
                  d="M 0 430 Q 320 340 620 405 T 1120 360"
                  fill="none"
                  stroke="#FFD2C4"
                  strokeWidth="1.5"
                />
              </svg>

              <div className="relative z-10 grid items-center gap-10 lg:grid-cols-[1.12fr_0.88fr]">
                <div className="space-y-6">
                  <p className="font-mono-code text-xs font-semibold tracking-wide text-white/80">
                    {isAr
                      ? 'نسخة خاصة للتجربة · أوفلاين 100% · عربي سعودي + إنجليزي + 14 لغة'
                      : 'PRIVATE BETA · 100% OFFLINE · SAUDI ARABIC, ENGLISH & 14 LANGUAGES'}
                  </p>

                  <h1 className="text-4xl font-extrabold leading-[1.16] tracking-tight text-white sm:text-5xl">
                    {isAr ? (
                      <>
                        تكلّم بطبيعتك…
                        <br />
                        <span className="text-white/95">و Sawt Flow يكتب عنك في كل تطبيق</span>
                      </>
                    ) : (
                      <>
                        Speak naturally.
                        <br />
                        <span className="text-white/95">Sawt Flow types in any app.</span>
                      </>
                    )}
                  </h1>

                  <p className="max-w-xl text-base leading-relaxed text-white/90 sm:text-lg">
                    {isAr
                      ? 'حمّل التطبيق للأندرويد أو الويندوز، ومن داخل التطبيق ينزل نموذج Cohere Transcribe 2.0 الأوفلاين بضغطة واحدة. في الكمبيوتر اضغط Ctrl+Win، وفي الجوال تظهر الفقاعة الزجاجية تلقائياً فوق الكيبورد.'
                      : 'Download Sawt Flow for Android or Windows. The offline Cohere Transcribe 2.0 model downloads inside the app once — press Ctrl+Win on PC or tap the Liquid Glass bubble above your keyboard.'}
                  </p>

                  {/* Primary 48px Uniform Download Row (crisp pull=false WebGL2 Liquid Glass) */}
                  <div id="download" className="flex flex-wrap items-center gap-3 pt-1">
                    <GlassButton
                      asChild
                      size="lg"
                      material="clear"
                      pull={false}
                      tempo="quick"
                      icon={<HugeiconsIcon icon={SmartPhone01Icon} />}
                    >
                      <a href={ANDROID_DOWNLOAD_URL} target="_blank" rel="noreferrer">
                        {isAr ? 'أندرويد APK (1.9.0-beta)' : 'Android APK (1.9.0-beta)'}
                      </a>
                    </GlassButton>

                    <GlassButton
                      asChild
                      size="lg"
                      material="tinted"
                      pull={false}
                      tempo="quick"
                      className="bg-[#161110] text-white"
                      icon={<HugeiconsIcon icon={LaptopIcon} />}
                    >
                      <a href={WIN_DOWNLOAD_URL} target="_blank" rel="noreferrer">
                        {isAr ? 'ويندوز (.exe)' : 'Windows (.exe)'}
                      </a>
                    </GlassButton>
                  </div>

                  <div className="flex flex-wrap items-center gap-4 text-xs text-white/85">
                    <span className="inline-flex items-center gap-1.5">
                      <HugeiconsIcon icon={Shield01Icon} size={14} />
                      {isAr ? 'خصوصية كاملة على جهازك' : '100% On-Device Private'}
                    </span>
                    <span>•</span>
                    <span className="inline-flex items-center gap-1.5">
                      <HugeiconsIcon icon={ZapIcon} size={14} />
                      {isAr ? 'يعمل بدون إنترنت أو اشتراك' : 'Zero Cloud · Zero Subscription'}
                    </span>
                    <span>•</span>
                    <a
                      href={HF_NANO_URL}
                      target="_blank"
                      rel="noreferrer"
                      className="font-semibold text-white underline underline-offset-4 hover:text-white/80"
                    >
                      {isAr ? 'نموذج Nano 450M GGUF' : 'Nano 450M GGUF Model'}
                    </a>
                  </div>
                </div>

                {/* Right: Plain Matte Obsidian Showcase Frame (ZERO GlassCard wrapper -> 0 glass-on-glass!) */}
                <div className="w-full rounded-[30px] border border-white/16 bg-[#161110] p-5 text-white">
                  {/* Uniform 40px (size="md") Control Row — GlassTabs md + GlassButton md */}
                  <div className="mb-4 flex items-center justify-between gap-2">
                    <GlassTabs
                      key={lang}
                      aria-label={isAr ? 'معاينة Sawt Flow' : 'Sawt Flow Preview'}
                      size="md"
                      value={stageTab}
                      onValueChange={(v) => setStageTab(v as 'mascot' | 'video')}
                      highlightClassName="bg-[#FF421C] text-white"
                      className="bg-white/10"
                      options={[
                        {
                          value: 'mascot',
                          label: (
                            <span
                              className={
                                stageTab === 'mascot' ? 'text-white' : 'text-white/75'
                              }
                            >
                              {isAr ? 'الشخصية الحية' : 'Live Mascot'}
                            </span>
                          ),
                        },
                        {
                          value: 'video',
                          label: (
                            <span
                              className={
                                stageTab === 'video' ? 'text-white' : 'text-white/75'
                              }
                            >
                              {isAr ? 'فيديو الإطلاق' : 'Launch Film'}
                            </span>
                          ),
                        },
                      ]}
                    />

                    {stageTab === 'mascot' && (
                      <GlassButton
                        size="md"
                        material="tinted"
                        pull={false}
                        tempo="quick"
                        className="bg-[#28201E] text-white"
                        icon={<HugeiconsIcon icon={SparklesIcon} />}
                        onClick={cycleMood}
                      >
                        {isAr ? 'حرّكها' : 'Animate'}
                      </GlassButton>
                    )}
                  </div>

                  {stageTab === 'mascot' ? (
                    <div
                      className="relative flex flex-col items-center justify-center overflow-hidden rounded-[22px] px-6 py-8"
                      style={{
                        background:
                          'radial-gradient(circle at 30% 20%, #FF6B47 0%, #FF421C 52%, #B8240A 100%)',
                      }}
                    >
                      {/* Subtle acoustic rings behind mascot so stage has genuine depth */}
                      <svg
                        aria-hidden="true"
                        className="pointer-events-none absolute inset-0 h-full w-full opacity-25"
                        viewBox="0 0 360 320"
                        preserveAspectRatio="xMidYMid slice"
                      >
                        <circle cx="180" cy="135" r="88" fill="none" stroke="#FFFFFF" strokeWidth="1.2" />
                        <circle cx="180" cy="135" r="126" fill="none" stroke="#FFD6CC" strokeWidth="1" />
                        <circle cx="180" cy="135" r="164" fill="none" stroke="#FFFFFF" strokeWidth="0.8" />
                      </svg>

                      <button
                        type="button"
                        onClick={cycleMood}
                        aria-label="Animate Sawt Flow Mascot"
                        className="relative z-10 cursor-pointer transition-transform duration-150 hover:scale-[1.03] active:scale-[0.97]"
                      >
                        <SawtMascot
                          mood={mood}
                          amplitude={mood === 'listening' ? 0.72 : 0.28}
                          size={184}
                          rounded={44}
                          trackCursor
                        />
                      </button>

                      <div className="relative z-10 mt-6">
                        <GlassButtonGroup
                          aria-label="Mascot Moods"
                          size="md"
                          material="tinted"
                          className="bg-[#181211]/92 text-white"
                        >
                          {(['idle', 'listening', 'thinking', 'happy'] as const).map((m) => (
                            <GlassButtonGroupItem
                              key={m}
                              onClick={() => setMood(m)}
                              aria-pressed={mood === m}
                              className={
                                mood === m
                                  ? 'font-extrabold text-[#FF6B47]'
                                  : 'text-white/80'
                              }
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
                    <div className="overflow-hidden rounded-[22px] bg-[#FF421C]">
                      <video
                        src="./brand/mascot.mp4"
                        poster="./brand/logo.png"
                        controls
                        playsInline
                        preload="metadata"
                        className="aspect-video w-full bg-[#FF421C] object-contain"
                      />
                    </div>
                  )}

                  <div className="mt-3.5 flex items-center justify-between gap-2 px-1 text-xs text-white/80">
                    <span>
                      {stageTab === 'mascot'
                        ? isAr
                          ? 'حرّك الماوس — العيون تتابعك وتومض!'
                          : 'Move cursor — eyes track & blink!'
                        : isAr
                          ? 'عرض إطلاق Sawt Flow الرسمي'
                          : 'Official Sawt Flow launch clip'}
                    </span>
                    <a
                      href={stageTab === 'video' ? FULL_DEMO_VIDEO_URL : './brand/mascot.mp4'}
                      target="_blank"
                      rel="noreferrer"
                      className="inline-flex items-center gap-1 font-bold text-white underline underline-offset-4 hover:opacity-80"
                    >
                      <span>
                        {stageTab === 'video'
                          ? isAr
                            ? 'العرض الكامل HD'
                            : 'Full HD demo'
                          : isAr
                            ? 'مقطع الشخصية'
                            : 'Mascot clip'}
                      </span>
                      <HugeiconsIcon icon={ArrowUpRight01Icon} size={13} />
                    </a>
                  </div>
                </div>
              </div>
            </div>
          </section>

          {/* Interactive Wispr-Flow Floating Pill & Real WebGL2 Liquid Glass Playground */}
          <FloatingPillPlayground isAr={isAr} pageTheme={theme} />

          {/* 3 Simple Steps — Plain Matte Editorial Cards */}
          <section id="how-it-works" className="mx-auto max-w-6xl scroll-mt-20 px-5 py-8 sm:px-8">
            <div className="grid gap-4 md:grid-cols-3">
              {[
                {
                  num: '01',
                  titleAr: 'نزّل التطبيق لجهازك',
                  titleEn: 'Install Sawt Flow',
                  descAr:
                    'ملف تثبيت واحد للويندوز أو APK للأندرويد — بدون بايثون وبدون أي إعدادات معقدة.',
                  descEn:
                    'One Windows installer or Android APK — zero Python, zero terminal setup.',
                },
                {
                  num: '02',
                  titleAr: 'حمّل النموذج بضغطة داخل التطبيق',
                  titleEn: '1-Click Offline Model',
                  descAr:
                    'ينزل Cohere Transcribe 2.0 Nano (335 MB) مرة واحدة ويعمل أوفلاين 100% بسرعة 6.5x.',
                  descEn:
                    'Download Nano (335 MB) once inside the app — runs 100% offline at 6.5x real-time.',
                },
                {
                  num: '03',
                  titleAr: 'اضغط وتكلّم… ويكتب فوراً',
                  titleEn: 'Speak & Insert Anywhere',
                  descAr:
                    'تظهر فقاعة Liquid Glass المضغوطة فوق الكيبورد، تدرج النص مباشرة مع Undo أو نوم 15 دقيقة بسحبة واحدة.',
                  descEn:
                    'Compact Liquid Glass bubble floats above your keyboard — inserts directly with Undo or a 1-drag 15-min snooze.',
                },
              ].map((step) => (
                <div
                  key={step.num}
                  className="rounded-3xl border border-[var(--sawt-border)] bg-[var(--sawt-surface)] p-6"
                >
                  <div className="mb-3 inline-flex h-9 w-9 items-center justify-center rounded-xl bg-[#FF421C] font-mono-code text-xs font-extrabold text-white">
                    {step.num}
                  </div>
                  <h2 className="text-lg font-extrabold text-[var(--sawt-text)]">
                    {isAr ? step.titleAr : step.titleEn}
                  </h2>
                  <p className="mt-2 text-sm leading-relaxed text-[var(--sawt-muted)]">
                    {isAr ? step.descAr : step.descEn}
                  </p>
                </div>
              ))}
            </div>
          </section>

          {/* Compact 10ms Saudi + English Alignment Proof Strip (Plain Matte Card, Bidi-Safe Runs) */}
          <section id="benchmark" className="mx-auto max-w-6xl scroll-mt-20 px-5 py-8 sm:px-8">
            <div className="rounded-[30px] border border-[var(--sawt-border)] bg-[var(--sawt-surface)] p-6 sm:p-7">
              <div className="flex flex-wrap items-center justify-between gap-4">
                <div>
                  <div className="flex items-center gap-2 text-xs font-bold text-[#FF421C]">
                    <HugeiconsIcon icon={CheckmarkCircle02Icon} size={15} />
                    <span>
                      {isAr
                        ? 'اختبار حي لدقة اللهجة السعودية + الإنجليزية'
                        : 'Live Saudi Arabic + English Benchmark'}
                    </span>
                  </div>
                  <h3 className="mt-1 text-lg font-extrabold text-[var(--sawt-text)]">
                    {isAr
                      ? 'اضغط أي كلمة لتقفز لصوتها بدقة 10ms'
                      : 'Click any word to jump with 10ms alignment'}
                  </h3>
                </div>

                <GlassButton
                  size="md"
                  material="tinted"
                  pull={false}
                  tempo="quick"
                  className="bg-[#FF421C] text-white"
                  onClick={toggleSample}
                  icon={<HugeiconsIcon icon={isPlaying ? PauseIcon : PlayIcon} />}
                >
                  {isPlaying
                    ? isAr
                      ? 'إيقاف'
                      : 'Pause'
                    : isAr
                      ? 'اسمع العينة'
                      : 'Play Sample'}
                </GlassButton>
              </div>

              <audio
                ref={audioRef}
                src="./sample/saudi_podcast_sample.wav"
                onTimeUpdate={(e) => setCurrentTime(e.currentTarget.currentTime)}
                onEnded={() => setIsPlaying(false)}
              />

              <div
                dir="rtl"
                className="mt-5 flex flex-wrap items-baseline gap-2 rounded-2xl border border-[var(--sawt-border)] bg-[var(--sawt-bg)] p-4 leading-loose"
              >
                {wordRuns.map((run, runIdx) =>
                  run.isLatin ? (
                    <span
                      key={`latin-${runIdx}`}
                      dir="ltr"
                      className="inline-flex flex-wrap items-baseline gap-1.5"
                    >
                      {run.words.map((w) => {
                        const active = currentTime >= w.start && currentTime <= w.end + 0.14;
                        return (
                          <button
                            key={`${w.text}-${w.idx}`}
                            type="button"
                            onClick={() => seekWord(w.start)}
                            className={`font-en cursor-pointer rounded-xl px-2.5 py-1 text-base font-semibold transition-all ${
                              active
                                ? 'bg-[#FF421C] text-white shadow-[0_6px_20px_rgba(255,66,28,0.45)]'
                                : 'text-[var(--sawt-text)] hover:bg-[#FF421C]/12'
                            }`}
                          >
                            {w.text}
                          </button>
                        );
                      })}
                    </span>
                  ) : (
                    run.words.map((w) => {
                      const active = currentTime >= w.start && currentTime <= w.end + 0.14;
                      return (
                        <button
                          key={`${w.text}-${w.idx}`}
                          type="button"
                          onClick={() => seekWord(w.start)}
                          className={`cursor-pointer rounded-xl px-2.5 py-1 text-base font-semibold transition-all ${
                            active
                              ? 'bg-[#FF421C] text-white shadow-[0_6px_20px_rgba(255,66,28,0.45)]'
                              : 'text-[var(--sawt-text)] hover:bg-[#FF421C]/12'
                          }`}
                        >
                          {w.text}
                        </button>
                      );
                    })
                  ),
                )}
              </div>
            </div>
          </section>

          {/* Footer */}
          <footer className="mx-auto mt-6 max-w-6xl border-t border-[var(--sawt-border)] px-5 py-8 text-xs text-[var(--sawt-muted)] sm:px-8">
            <div className="flex flex-wrap items-center justify-between gap-4">
              <div className="flex items-center gap-2.5">
                <SawtMascot mood="idle" size={26} rounded={7} />
                <span className="font-bold text-[var(--sawt-text)]">
                  Sawt Flow {RELEASE_VERSION}
                </span>
              </div>
              <div className="flex flex-wrap items-center gap-5">
                <a
                  href={HF_NANO_URL}
                  target="_blank"
                  rel="noreferrer"
                  className="transition-colors hover:text-[var(--sawt-text)]"
                >
                  Nano 450M GGUF
                </a>
                <a
                  href={HF_FULL_URL}
                  target="_blank"
                  rel="noreferrer"
                  className="transition-colors hover:text-[var(--sawt-text)]"
                >
                  Transcribe 2.0 (2B)
                </a>
                <a
                  href={GITHUB_REPO}
                  target="_blank"
                  rel="noreferrer"
                  className="transition-colors hover:text-[var(--sawt-text)]"
                >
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

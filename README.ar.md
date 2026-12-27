<div align="center">

[English](README.md) | **العربية**

# صَوت فلو — Sawt Flow & Sawt Studio

**بديل Wispr Flow و Whisper المحلي والمفتوح المصدر — للويندوز وماك ولينكس والأندرويد، بدعم اللهجة السعودية والخليجية والتبديل عربي–إنجليزي و14 لغة تلقائياً (Cohere Transcribe 2.0)**

[![License: Apache 2.0](https://img.shields.io/badge/License-Apache_2.0-c44d23.svg)](https://opensource.org/licenses/Apache-2.0)
[![GitHub Releases](https://img.shields.io/badge/Downloads-Windows_%7C_Linux_%7C_Android-16795a.svg)](https://github.com/aziz-506/sawt-studio/releases)
[![Hugging Face Space](https://img.shields.io/badge/🤗_Interactive_Demo-Hugging_Face_Space-16795a.svg)](https://huggingface.co/spaces/aziz506/sawt-studio)
[![Model Nano](https://img.shields.io/badge/🤗_Nano_(450M)-335MB_GGUF-3b82f6.svg)](https://huggingface.co/aziz506/sawt-transcribe-2.0-nano)
[![Model 2B](https://img.shields.io/badge/🤗_Full_(2B)-1.40GB_GGUF-c44d23.svg)](https://huggingface.co/aziz506/sawt-transcribe-2.0)

<br />

![Sawt Flow Animated Demo](assets/demo.gif)

*(شاهد الفيديو الكامل بالصوت وجودة HD 1080p في [`assets/demo.mp4`](assets/demo.mp4))*

</div>

---

## ماذا يقدّم لك صَوت فلو (Sawt Flow)؟

### 1. تطبيق الكمبيوتر (`desktop/` — مثل Wispr Flow على Windows و macOS و Linux)
- **بدون Python نهائياً:** ثبّت التطبيق من [GitHub Releases](https://github.com/aziz-506/sawt-studio/releases) ← حمّل نموذج `Nano 450M (335 MB)` أو `Full 2B (1.40 GB)` من داخل التطبيق بضغطة زر ← جاهز فوراً!
- **اختصار الزرّين العالمي (`Ctrl + Win` على ويندوز، قابل للتخصيص):**
  - **وضع الضغطتين (الافتراضي):** اضغط `Ctrl + Win` يظهر **شريط Liquid Glass عائم** فوق أي تطبيق (واتساب، وورد، كروم، VS Code، Slack…) وتتكلم ← اضغط `Ctrl + Win` مرة ثانية ليدرج النص فوراً مكان المؤشر.
  - **وضع الضغط المستمر (Hold-to-Talk):** متاح بضغطة زر من الإعدادات.
- **شبكة الأمان والاستعادة (Undo & Recovery Vault):**
  - كل إملاء وتسجيله الصوتي (`16kHz WAV`) يُحفظ محلياً **قبل اللصق** لحمايتك لو ضاع التركيز أو أخطأت.
  - شريط استعادة فوري داخل الفقاعة (`تراجع Undo` · `نسخ` · `إعادة لصق`) + اختصار عالمي **`Ctrl + Shift + V`** لإعادة لصق آخر نص و **`Ctrl + Alt + Z`** للتراجع + إمكانية **إعادة تفريغ الصوت** من السجل.
  - يحافظ تلقائياً على محتوى الحافظة (Clipboard) الأصلي لديك.
- **هوية صَوت فلو الجديدة (`#FF421C` + شخصية صَوت التفاعلية):** واجهة نظيفة وسريعة بدون بهرجة زائدة، مبنية بـ React 19 + Tauri v2 (Rust) + محرك `transcribe.cpp` الأصلي بسرعة **6.5x على CPU فقط**.

### 2. تطبيق الأندرويد (`android/` — `.apk` أوفلاين بالكامل)
- **ظهور تلقائي مثل Wispr Flow فوق الكيبورد:** تظهر شخصية صَوت العائمة تلقائياً فوق الكيبورد عند فتح أي خانة بحث أو كتابة (تيك توك، واتساب، تويتر، تيليجرام، كروم) وتختفي بهدوء عند الإغلاق!
- **تثبيت مغناطيسي على 6 مواضع بأطراف الشاشة + أصوات تفاعل:** لا تعلق بنص الشاشة أبداً، ومع صوت ناعم عند البدء والإنهاء وزر **`✓`** لإدراج النص فوراً — ولو كنت خارج خانة كتابة تظهر **بطاقة نسخ عائمة مؤقتة** مع عدّ تنازلي.
- **يعمل 100% أوفلاين على الجوال:** يحمّل نموذج `Nano 450M Q4_K_M (335 MB)` داخل التطبيق ويعمل محلياً عبر محرك `transcribe.cpp` المترجم أصلياً لـ `ARM64 (arm64-v8a)` بدون إنترنت، مع زر **`تراجع Undo`** وسجل استعادة كامل.

### 3. استوديو الملفات وسطر الأوامر (`sawt/` + `web/` — مثل Whisper CLI + API)
- واجهة **Sawt Flow** النظيفة على الويب ([Hugging Face Space](https://huggingface.co/spaces/aziz506/sawt-studio)) لتحميل التطبيقات وتجربة النقر على أي كلمة بتوقيت **10ms**، وتصدير ترجمة **SRT / VTT / TXT / JSON**.
- سطر أوامر **`sawt`** شبيه Whisper + خادم متوافق مع **OpenAI Whisper API** (`/v1/audio/transcriptions`).

---

## النماذج المتوفرة (عامة على Hugging Face — Apache 2.0)

| الفئة | المستودع على Hugging Face | حجم GGUF (Q4 / Q8) | حجم PyTorch | الأنسب لـ |
| --- | --- | :---: | :---: | --- |
| **متوسط + أندرويد** | [`aziz506/sawt-transcribe-2.0-nano`](https://huggingface.co/aziz506/sawt-transcribe-2.0-nano) (`450M`) | **335 MB** / 528 MB | 0.91 GB | هواتف أندرويد، CPU فقط (**6.5x**)، لابتوبات |
| **كمبيوتر قوي** | [`aziz506/sawt-transcribe-2.0`](https://huggingface.co/aziz506/sawt-transcribe-2.0) (`2B`) | **1.40 GB** / 2.35 GB | 4.30 GB | كروت شاشة 8GB+ أو Mac بذاكرة 16GB+ (**16–25x**) |

*(مبني على أوزان [`CohereLabs/cohere-transcribe-2.0`](https://huggingface.co/CohereLabs/cohere-transcribe-2.0) و [`CohereLabs/cohere-transcribe-2.0-nano`](https://huggingface.co/CohereLabs/cohere-transcribe-2.0-nano) ومحرك [`handy-computer/transcribe.cpp`](https://github.com/handy-computer/transcribe.cpp) بترخيص Apache 2.0).*

---

## التشغيل السريع

### تطبيق الكمبيوتر (`Sawt Flow Desktop`)
1. نزّل مثبّت نظامك من صفحة **[Releases](https://github.com/aziz-506/sawt-studio/releases)** (`Windows .exe / .msi` · `Linux .AppImage / .deb` · `Android .apk`). لا يتوفر حالياً ملف `.dmg` لماك؛ يبني مستخدمو macOS من المصدر مؤقتاً (`cd desktop && npm install && npm run tauri build`).
2. افتح التطبيق ← اضغط **«تحميل النموذج الآن»** (`Nano 335 MB`).
3. اضغط **`Ctrl + Win`** في أي برنامج وتكلم!

*(للبناء من المصدر: `cd desktop && npm install && npm run tauri build`)*

### تطبيق الأندرويد (`Sawt Flow Android`)
1. نزّل `SawtFlow-android-arm64.apk` من **[Releases](https://github.com/aziz-506/sawt-studio/releases)** وثبّته على هاتفك.
2. امنح أذونات المايكروفون والظهور فوق التطبيقات والإدراج التلقائي، وحمّل نموذج `Nano (335 MB)`.
3. فعّل **«تشغيل المربع العائم»** واستخدمه فوق أي تطبيق!

### استوديو الملفات + Whisper CLI + OpenAI API
```bash
# تشغيل الواجهة الرسومية بضغطة زر
# Windows: launchers\start_windows.bat
# macOS:   launchers/start_mac.command
# Linux:   ./launchers/start_linux.sh

# سطر الأوامر (مثل Whisper)
sawt podcast.mp3 --model auto --language auto --format txt,srt

# OpenAI Whisper-Compatible API
curl -X POST http://127.0.0.1:7860/v1/audio/transcriptions \
  -F "file=@samples/saudi_podcast_sample.wav" -F "model=nano" -F "response_format=srt"
```

---

## نتائج الاختبار المرجعي (270 مقطع سعودي + تبديل إنجليزي)

| الاختبار | **Transcribe 2.0 (2B)** | **Transcribe 2.0 Nano (450M)** |
| --- | :---: | :---: |
| **SCC22 بودكاست سعودي + إنجليزي (`Auto`)** | **32.37% WER** | 34.50% WER |
| **إنجليزي صافي (`Auto`)** | **3.21% WER** | 3.69% WER |
| **السرعة عبر `transcribe.cpp` GGUF Q4 (CPU 4 أنوية)** | — | **6.48x real-time** (51.7 MB RAM) |
| **السرعة على Tesla T4 GPU** | 16–25x | **42–72x** |
| **توقيت الكلمات (10ms) + SRT** | ✅ مدعوم | ✅ مدعوم |

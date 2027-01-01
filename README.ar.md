[English](README.md) · **العربية**

# Sawt Flow

![معاينة Sawt Flow على أندرويد وويندوز](docs/showcase/cover.png)

**تكلّم واكتب في نفس الخانة.** يحوّل Sawt Flow صوتك إلى نص على جهازك. استخدم لوحة مفاتيحك المعتادة على أندرويد أو اختصارًا على ويندوز.

[الإصدارات العامة](https://github.com/aziz-506/sawt-studio/releases) · [تُساهم في المشروع؟](CONTRIBUTING.md)

## نظرة على Beta 16

الصور من نسخة اختبار خاصة. التنزيلات العامة والكود في الفرع الرئيسي تخصّ الإصدارات السابقة. تأكّد من رقم النسخة قبل التثبيت.

| الجهاز | بداية الإملاء | نهاية الإملاء |
| --- | --- | --- |
| **أندرويد** | افتح خانة الكتابة واضغط الشخصية العائمة. | اضغط ✓ للإدراج عند المؤشر. إذا تعذّر الإدراج يظهر زر النسخ لمدة ٤٥ ثانية. |
| **ويندوز** | استمر بالضغط على <kbd>Ctrl</kbd> + <kbd>Win</kbd> وتكلّم. | أفلت للإدراج. للإملاء الحر اضغطهما مرتين ثم مرة أخرى للإنهاء. اضغط <kbd>Esc</kbd> للإلغاء. |

- **الإملاء على الجهاز.** تستخدم النسختان محرّك Rust مع [Telegram TinyASR](https://huggingface.co/TelegramMessenger/TinyASR) المضمّن. راجع أسماء المنتجات والمصطلحات عند مزج العربي والإنجليزي.
- **قاموسك.** تقدر تفعّل ترجيح الكلمات المتكررة من السجل على أندرويد وتحفظ تصحيحاتك اليدوية.
- **جهازان وقاموس واحد.** أنشئ ملف مزامنة من «قاموسي» على أندرويد وافتحه من «قاموسي» على ويندوز. زامن الجهاز الذي عدّلت فيه أولًا ثم الجهاز الثاني. احفظ الملف في مكان خاص لأنه يحتوي على كلماتك واختصاراتك بنص مقروء. يبقى الصوت والسجل على الجهاز الأصلي.

للإدراج المباشر على أندرويد، تحتاج إلى تفعيل الخدمة في تسهيل الاستخدام. يسمح الإذن بقراءة خانة الكتابة وتعديلها. يمكنك الاكتفاء بالنسخ اليدوي. إذا تأخّر التطبيق في تأكيد الإدراج راجع الخانة قبل اللصق.

## Sawt Studio

لتحويل الملفات الصوتية إلى TXT وSRT وVTT وJSON استخدم الاستوديو أو سطر الأوامر أو واجهة البرمجة. يخصّ نموذجا [Nano](https://huggingface.co/aziz506/sawt-transcribe-2.0-nano) و[Full](https://huggingface.co/aziz506/sawt-transcribe-2.0) معالجة الملفات في الاستوديو.

[دليل واجهات الإصدار السابق](https://github.com/aziz-506/sawt-studio/blob/8f6bc25892e1df523327c0bc7ae5be340b2d1b37/README.ar.md) · [شاهد العرض السابق](assets/demo.mp4)

<details>
<summary>دليل الإصدارات السابقة وتشغيل الاستوديو</summary>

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

</details>

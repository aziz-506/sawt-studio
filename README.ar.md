[English](README.md) · **العربية**

# Sawt Flow

![صوتك، مكان المؤشّر. شريط الإملاء في Sawt Flow على أندرويد Beta 22 وويندوز Beta 18](docs/showcase/cover.png)

**صوتك، مكان المؤشّر.** أملِ نصّك بلوحة مفاتيحك المعتادة على أندرويد، أو استخدم اختصار <kbd>Ctrl</kbd> + <kbd>Win</kbd> على ويندوز. يحوّل Sawt Flow كلامك إلى نص على جهازك باستخدام [Telegram TinyASR](https://huggingface.co/TelegramMessenger/TinyASR).

[الإصدار العام v1.6.0](https://github.com/aziz-506/sawt-studio/releases/tag/v1.6.0) · [تحويل الملفات الصوتية](#sawt-studio) · [دليل المساهمة](CONTRIBUTING.md)

> نسختا أندرويد Beta 22 وويندوز Beta 18 للتجربة الخاصة. التنزيلات العامة والكود في هذا الفرع تخصّ إصدارات أقدم.

## أضف كلامك وسط جملة

ضع المؤشر بعد «بكرة» في جملة «موعدنا بكرة في المكتب». قل **الساعة تسع** واضغط ✓. تصبح الجملة «موعدنا بكرة **الساعة تسع** في المكتب». وإذا أردت استبدال عبارة، حدّدها قبل الإملاء.

### أندرويد ٨ فأحدث · ARM64 · Beta 22

1. من «الإعدادات» ثم «مع الكيبورد»، فعّل **الإدراج عند المؤشر**. يسمح إذن تسهيل الاستخدام بقراءة خانة الكتابة وتعديلها. يمكنك اختيار النسخ اليدوي دون منح هذا الإذن.
2. اضغط الزر العائم وانتظر ظهور الموجة ثم تكلّم. تقدر تنتقل لتطبيق آخر أثناء الإملاء. افتح خانة الكتابة المطلوبة واضغط ✓ ولوحة المفاتيح ظاهرة. للإلغاء اضغط ×.
3. إذا تعذّر تأكيد الإدراج، يظهر خيار **النسخ لمدة ١٥ ثانية**. راجع الخانة قبل اللصق حتى ما يتكرر النص.

**بعد فترة خمول** · إذا فعّلت **التشغيل في الخلفية**، افتح خانة كتابة وأظهر لوحة المفاتيح. إذا أوقف أندرويد خدمة الإملاء وبقي «تسهيل الاستخدام» متصلًا، يمكن أن يعود الزر. اضغطه وانتظر إشارة الاستماع. يظل الميكروفون مغلقًا حتى تضغط الزر.

إذا بقي الزر مخفيًا، افتح Sawt Flow وراجع «تسهيل الاستخدام» و«إعدادات البطارية». بعد الإيقاف الإجباري، افتح التطبيق من جديد.

اسحب الزر لأعلى أو لأسفل على أيّ من حافتي الشاشة. تقدر تغيّر حجم الزر وشريط التسجيل كلّ واحد على حدة. عند تشغيل السجل، تظهر آخر عبارة محفوظة وعدد كلمات آخر سبعة أيام في الرئيسية.

<details>
<summary>شاهد الرئيسية وإعدادات الإدراج وقاموسي</summary>

<p>
  <img src="docs/showcase/android.png" width="30%" alt="آخر إملاء وعدد كلمات الأسبوع">
  <img src="docs/showcase/settings.png" width="30%" alt="الإدراج عند المؤشر وحجم الزر وشفافيته">
  <img src="docs/showcase/words.png" width="30%" alt="مزامنة القاموس والتعلّم من السجل">
</p>

</details>

### ويندوز ١٠ و١١ · x64 · Beta 18

| الاستخدام | الاختصار |
| --- | --- |
| إملاء عبارة قصيرة | استمر بالضغط على <kbd>Ctrl</kbd> + <kbd>Win</kbd> وأفلت للإدراج |
| إملاء حر | اضغط الزرّين مرتين خلال نصف ثانية، ثم مرة واحدة للإنهاء |
| إلغاء | <kbd>Esc</kbd> |

عند تفعيل حفظ الإملاءات، تعرض الصفحة الرئيسية آخر إملاء وعدد كلمات آخر سبعة أيام. لحفظ تهجئة كلمة للإملاءات القادمة، حدّدها في السجل واختر **صحّح المحدد**.

[شاهد واجهة ويندوز](docs/showcase/windows.png)

### قاموس واحد على الجهازين

احفظ التصحيحات والاختصارات في «قاموسي». أنشئ ملف المزامنة على أندرويد وافتحه على ويندوز. زامن الجهاز الذي عدّلت فيه أولًا، وانتظر وصول الملف ثم زامن الجهاز الثاني. احفظ الملف في مكان خاص لأن الكلمات والاختصارات فيه قابلة للقراءة.

حفظ الصوت اختياري. يبقى السجل والتسجيلات على الجهاز الأصلي. يمكنك تفعيل ترجيح الكلمات المتكررة من السجل على أندرويد وويندوز. تبقى قائمة الكلمات المتكررة على كل جهاز ولا تنتقل مع مزامنة القاموس. مزج العربي والإنجليزي تجريبي، فراجع الأسماء والأرقام والمصطلحات قبل الإرسال.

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

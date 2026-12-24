<div align="center">

# صَوت ستوديو — Sawt Studio

**بديل Whisper المحلي لتحويل الصوت والفيديو إلى نص وترجمة SRT — بدعم اللهجة السعودية والخليجية والتبديل عربي–إنجليزي وتحديد اللغة تلقائياً**

[![License: Apache 2.0](https://img.shields.io/badge/License-Apache_2.0-c44d23.svg)](https://opensource.org/licenses/Apache-2.0)
[![Hugging Face Space](https://img.shields.io/badge/🤗_Live_Demo-Hugging_Face_Space-1d7a55.svg)](https://huggingface.co/spaces/aziz506/sawt-studio)
[![Model Nano](https://img.shields.io/badge/🤗_Nano_(450M)-Mid--Range_PC-3b82f6.svg)](https://huggingface.co/aziz506/sawt-transcribe-2.0-nano)
[![Model 2B](https://img.shields.io/badge/🤗_Full_(2B)-Powerful_PC-e06d3f.svg)](https://huggingface.co/aziz506/sawt-transcribe-2.0)

<br />

![Sawt Studio Animated Demo](assets/demo.gif)

*(يتوفر الفيديو أيضاً بجودة HD في [`assets/demo.mp4`](assets/demo.mp4))*

</div>

---

## الميزات الرئيسية

- **تحديد تلقائي لـ 14 لغة (`Auto`)**: العربية (الفصحى واللهجات السعودية والخليجية)، الإنجليزية، الفرنسية، الألمانية، الإسبانية، الإيطالية، البرتغالية، الهولندية، البولندية، اليونانية، الصينية، اليابانية، الكورية، والفيتنامية.
- **ممتاز في التبديل عربي–إنجليزي (Code-Switching)**: يحافظ على الكلمات والعبارات الإنجليزية داخل الكلام السعودي بدون تعريب مشوّه.
- **نسختان حسب قوة جهازك** (بصيغة PyTorch + ملفات **GGUF** المضغوطة لـ `llama.cpp` و `transcribe.cpp`).
- **توقيت دقيق لكل كلمة (10ms)**: انقر على أي كلمة في الواجهة للانتقال إليها مباشرة في مشغّل الصوت، مع تصدير ترجمة **SRT / VTT / TXT / JSON**.
- **الوضع الحرفي (Verbatim) والنظيف (Clean)** + **تسجيل مباشر من المايكروفون** + **خادم متوافق مع OpenAI Whisper API** (`/v1/audio/transcriptions`).
- **يعمل محلياً 100%** على **Windows و macOS و Linux**.

---

## النسختان المتوفرتان

| الفئة | النموذج | حجم PyTorch (HF) | حجم GGUF (Q4 / Q8) | الأنسب لـ |
| --- | --- | :---: | :---: | --- |
| **كمبيوتر متوسط** | [`aziz506/sawt-transcribe-2.0-nano`](https://huggingface.co/aziz506/sawt-transcribe-2.0-nano) (`450M`) | ~0.91 GB | ~335 MB / ~528 MB | CPU فقط، اللابتوبات، كروت 4–8 GB |
| **كمبيوتر قوي** | [`aziz506/sawt-transcribe-2.0`](https://huggingface.co/aziz506/sawt-transcribe-2.0) (`2B`) | ~4.30 GB | ~1.40 GB / ~2.35 GB | كروت NVIDIA 8GB+ أو Mac بذاكرة 16GB+ |

*(مبني على أوزان [`CohereLabs/cohere-transcribe-2.0`](https://huggingface.co/CohereLabs/cohere-transcribe-2.0) و [`CohereLabs/cohere-transcribe-2.0-nano`](https://huggingface.co/CohereLabs/cohere-transcribe-2.0-nano) بترخيص Apache 2.0).*

---

## التشغيل السريع (بضغطة زر)

1. تأكد من وجود **Python 3.11+** أو **[uv](https://docs.astral.sh/uv/)** (مستحسن).
2. نزّل المستودع وشغّل ملف نظامك داخل `launchers/`:
   - **Windows:** اضغط مرتين على `launchers\start_windows.bat`
   - **macOS:** اضغط مرتين على `launchers/start_mac.command`
   - **Linux:** شغّل `./launchers/start_linux.sh`
3. سيفتح المتصفح تلقائياً على `http://127.0.0.1:7860`.

*(لتسريع GPU على Windows بكرت NVIDIA بعد إنشاء `.venv`: شغّل `uv pip install --python .venv\Scripts\python.exe torch torchaudio --index-url https://download.pytorch.org/whl/cu126`.)*

---

## الاستخدام من سطر الأوامر (مثل Whisper CLI)

```bash
# فحص الجهاز والنسخ المتاحة وروابط GGUF
sawt --info

# تفريغ ملف صوتي أو فيديو مع تحديد تلقائي للغة (يحفظ .txt و .srt)
sawt podcast.mp3 --model auto --language auto --format txt,srt

# اختيار نسخة الكمبيوترات القوية (2B) بالوضع النظيف (بدون حشو وتأتأة)
sawt interview.mp4 --model full --language auto --mode clean --format txt,srt,vtt,json

# فتح الواجهة الرسومية مباشرة
sawt --ui
```

---

## التشغيل الخفيف عبر GGUF (`llama.cpp` أو `transcribe.cpp`)

- **عبر `llama.cpp`** (يتصل مباشرة بخيار GGUF داخل واجهة Sawt Studio):
  ```bash
  # نسخة Nano للكمبيوترات المتوسطة
  llama serve -hf ggml-org/cohere-transcribe-2.0-nano-GGUF --port 8080

  # أو نسخة 2B للكمبيوترات القوية
  llama serve -hf ggml-org/cohere-transcribe-2.0-GGUF --port 8080
  ```
- **ملفات GGUF بملف واحد (مع توقيت 10ms لـ `transcribe.cpp` / Handy):** مرفوعة أيضاً داخل مجلد `gguf/` في مستودعي النماذج على Hugging Face (`aziz506/sawt-transcribe-2.0-nano` و `aziz506/sawt-transcribe-2.0`).

---

## OpenAI Whisper-Compatible API

أثناء تشغيل **صَوت ستوديو**، يتوفر تلقائياً مسار متوافق مع Whisper API على `/v1/audio/transcriptions`:

```bash
curl -X POST http://127.0.0.1:7860/v1/audio/transcriptions \
  -F "file=@samples/saudi_podcast_sample.wav" \
  -F "model=nano" \
  -F "language=auto" \
  -F "response_format=srt"
```

---

## نتائج الاختبار المرجعي (سعودي + تبديل إنجليزي — 270 مقطع)

| الاختبار (WER — أقل = أفضل) | **Transcribe 2.0 (2B)** | **Transcribe 2.0 Nano (450M)** |
| --- | :---: | :---: |
| **SCC22 بودكاست سعودي + إنجليزي (`Auto`)** | **32.37%** | 34.50% |
| **إنجليزي صافي (`Auto`)** | **3.21%** | 3.69% |
| **السرعة على Tesla T4 GPU** | 16–25x | **42–72x** |
| **السرعة على CPU (4 أنوية فقط)** | — | **3.7x** |
| **توقيت الكلمات (10ms)** | ✅ مدعوم | ✅ مدعوم |

التفاصيل الكاملة محفوظة في [`benchmark_results.json`](benchmark_results.json) وسكربت الاختبار [`benchmark.py`](benchmark.py).

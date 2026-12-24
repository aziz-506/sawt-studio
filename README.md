# صَوت ستوديو — Sawt Studio (Cohere Transcribe 2.0 / Nano)

أداة محلية شبيهة بـ **Whisper** (واجهة رسومية **Web UI** + سطر أوامر **CLI** + خادم **OpenAI Whisper API**) تعمل على **Windows و macOS و Linux** لتحويل الصوت والفيديو إلى نص بدقة عالية مع **التحديد التلقائي للغة** (العربية بما فيها اللهجة السعودية والخليجية + الإنجليزية + 12 لغة أخرى) و**توقيت الكلمات بدقة 10ms** واستخراج ملفات الترجمة **SRT / VTT / TXT / JSON**.

---

## النسختان المتوفرتان (حسب قوة جهازك)

| الفئة | النموذج | الحجم (PyTorch HF) | الحجم (GGUF Q4 / Q8) | الأنسب لـ |
| --- | --- | :---: | :---: | --- |
| **كمبيوتر متوسط** | `CohereLabs/cohere-transcribe-2.0-nano` (450M) | ~0.91 GB | ~335 MB / ~528 MB | CPU فقط، اللابتوبات، كروت 4–8 GB |
| **كمبيوتر قوي** | `CohereLabs/cohere-transcribe-2.0` (2B) | ~4.30 GB | ~1.40 GB / ~2.35 GB | كروت NVIDIA 8GB+ أو Mac بذاكرة 16GB+ |

---

## التشغيل السريع (بضغطة زر)

1. تأكد من وجود **Python 3.11+** أو أداة **[uv](https://docs.astral.sh/uv/)** (مستحسن لأنها الأسرع).
2. شغّل ملف التشغيل المناسب لنظامك داخل مجلد `launchers/`:
   - **Windows:** اضغط مرتين على `launchers\start_windows.bat`
   - **macOS:** اضغط مرتين على `launchers/start_mac.command`
   - **Linux:** شغّل `./launchers/start_linux.sh`
3. سيفتح المتصفح تلقائياً على `http://127.0.0.1:7860`.

*(على أجهزة Windows بكرت NVIDIA، لو أردت تسريع GPU بعد إنشاء `.venv`: شغّل `uv pip install --python .venv\Scripts\python.exe torch torchaudio --index-url https://download.pytorch.org/whl/cu126`.)*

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

إذا كان جهازك بدون كرت شاشة وتريد أقل استهلاك RAM ممكن:

- **عبر `llama.cpp`** (متوافق مباشرة مع خيار GGUF داخل واجهة Sawt Studio):
  ```bash
  # نسخة Nano للكمبيوترات المتوسطة (~438 MB)
  llama serve -hf ggml-org/cohere-transcribe-2.0-nano-GGUF --port 8080

  # أو نسخة 2B للكمبيوترات القوية (~2.2 GB)
  llama serve -hf ggml-org/cohere-transcribe-2.0-GGUF --port 8080
  ```
  ثم من داخل واجهة **صَوت ستوديو** افتح قسم **"خيارات GGUF الخفيفة"** واختر **"خادم GGUF محلي (llama-server)"**.

- **ملفات GGUF بملف واحد مع توقيت 10ms لـ `transcribe.cpp` / تطبيق Handy:**
  - Nano: `handy-computer/cohere-transcribe-2.0-nano-gguf` (`Q4_K_M` = 335 MB / `Q8_0` = 528 MB)
  - Full 2B: `handy-computer/cohere-transcribe-2.0-gguf` (`Q4_K_M` = 1.40 GB / `Q8_0` = 2.35 GB)

---

## ربط برامج أخرى عبر OpenAI Whisper API

أثناء تشغيل **صَوت ستوديو**، يتوفر تلقائياً مسار متوافق مع Whisper API على:
`POST http://127.0.0.1:7860/v1/audio/transcriptions`

```bash
curl -X POST http://127.0.0.1:7860/v1/audio/transcriptions \
  -F "file=@sample.wav" \
  -F "model=nano" \
  -F "language=auto" \
  -F "response_format=srt"
```

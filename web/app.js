/* Sawt Studio Frontend Controller */

const I18N = {
  ar: {
    brandTitle: "صَوت ستوديو",
    brandSub: "Cohere Transcribe 2.0 · محلي بالكامل",
    modelSection: "النسخة (حسب قوة جهازك)",
    nanoTitle: "Nano · للكمبيوترات المتوسطة",
    nanoDesc: "خفيف وسريع جداً على المعالج (CPU) وكروت الشاشة المتوسطة (4–8GB)",
    fullTitle: "2.0 الكامل · للكمبيوترات القوية",
    fullDesc: "أعلى دقة للهجة السعودية والضوضاء والتبديل بين العربي والإنجليزي",
    preloadBtn: "تحميل النسخة مسبقاً",
    preloadingBtn: "جاري التحميل...",
    notLoaded: "غير محمّل بعد",
    loaded: "محمّل وجاهز",
    cached: "محفوظ محلياً",
    ggufSummary: "خيارات GGUF الخفيفة (llama.cpp / transcribe.cpp)",
    engineLabel: "محرك التشغيل",
    engineTf: "Transformers (الافتراضي — كل الميزات والتوقيت)",
    engineGguf: "خادم GGUF محلي (llama-server)",
    ggufUrlLabel: "رابط llama-server المحلي",
    ggufCmdHint: "أمر تشغيل GGUF المباشر عبر llama.cpp:",
    settingsSection: "إعدادات التفريغ",
    langLabel: "اللغة",
    modeLabel: "أسلوب التفريغ",
    modeVerbatim: "حرفي (Verbatim)",
    modeClean: "نظيف (Clean)",
    tsToggle: "توقيت كل كلمة (10ms + ملفات SRT)",
    queueSection: "سجل التفريغ",
    queueEmpty: "لا توجد ملفات بعد",
    dropTitle: "اسحب ملفات الصوت أو الفيديو هنا، أو اضغط للاختيار",
    dropHint: "يدعم MP3, WAV, M4A, OGG, FLAC, MP4, MKV, MOV — ملف واحد أو عدة ملفات",
    micReady: "تسجيل من المايكروفون",
    micRecording: "جاري التسجيل — اضغط للإيقاف",
    emptyTitle: "جاهز لتحويل الصوت إلى نص بدقة عالية",
    emptyDesc: "ارفع أي تسجيل صوتي أو فيديو أو سجّل مباشرة من المايكروفون — النموذج يتعرف على اللغة تلقائياً (العربية واللهجات والإنجليزية و12 لغة أخرى) ويعطيك توقيتاً لكل كلمة.",
    featAuto: "تحديد تلقائي للغة",
    featSaudi: "سعودي + تبديل إنجليزي",
    featSrt: "ترجمة SRT / VTT",
    featApi: "متوافق مع OpenAI Whisper API",
    tabInteractive: "تفاعلي (انقر على الكلمة)",
    tabPlain: "نص حر وتعديل",
    tabSubtitles: "الترجمة (SRT)",
    searchPlaceholder: "ابحث داخل النص...",
    copyBtn: "نسخ النص",
    copied: "تم نسخ النص إلى الحافظة",
    statusQueued: "بالانتظار...",
    statusRunning: "جاري التفريغ...",
    statusDone: "مكتمل",
    statusFailed: "فشل",
    noAudioSpeech: "(لم يتم رصد كلام واضح في هذا المقطع)",
    micError: "تعذر الوصول للمايكروفون — تأكد من صلاحية المتصفح",
  },
  en: {
    brandTitle: "Sawt Studio",
    brandSub: "Cohere Transcribe 2.0 · 100% Local",
    modelSection: "Model Tier (By PC Power)",
    nanoTitle: "Nano · Mid-Range PCs",
    nanoDesc: "450M · Fast on CPU, laptops & mid-range GPUs (4–8GB)",
    fullTitle: "Full 2.0 · Powerful PCs",
    fullDesc: "2B · Highest accuracy for Saudi Arabic, noisy audio & code-switching",
    preloadBtn: "Preload Model",
    preloadingBtn: "Loading...",
    notLoaded: "Not loaded yet",
    loaded: "Loaded & Ready",
    cached: "Cached locally",
    ggufSummary: "Lightweight GGUF Options (llama.cpp / transcribe.cpp)",
    engineLabel: "Inference Engine",
    engineTf: "Transformers (Default — Full features & 10ms timestamps)",
    engineGguf: "Local GGUF Server (llama-server)",
    ggufUrlLabel: "Local llama-server URL",
    ggufCmdHint: "Run GGUF directly with llama.cpp:",
    settingsSection: "Transcription Settings",
    langLabel: "Language",
    modeLabel: "Transcript Style",
    modeVerbatim: "Verbatim",
    modeClean: "Clean (Dictation)",
    tsToggle: "Word-level timestamps (10ms + SRT)",
    queueSection: "Session History",
    queueEmpty: "No files transcribed yet",
    dropTitle: "Drop audio or video files here, or click to browse",
    dropHint: "Supports MP3, WAV, M4A, OGG, FLAC, MP4, MKV, MOV — single or batch",
    micReady: "Record from Microphone",
    micRecording: "Recording — Click to stop",
    emptyTitle: "Ready for local Whisper-grade transcription",
    emptyDesc: "Upload any audio/video file or record live from your microphone — auto-detects Arabic, English & 12 more languages with clickable 10ms word timestamps.",
    featAuto: "Auto Language Detect",
    featSaudi: "Saudi + EN Code-Switch",
    featSrt: "SRT / VTT Subtitles",
    featApi: "OpenAI Whisper API",
    tabInteractive: "Interactive Words",
    tabPlain: "Plain Text & Edit",
    tabSubtitles: "Subtitles (SRT)",
    searchPlaceholder: "Search transcript...",
    copyBtn: "Copy Text",
    copied: "Transcript copied to clipboard",
    statusQueued: "Queued...",
    statusRunning: "Transcribing...",
    statusDone: "Completed",
    statusFailed: "Failed",
    noAudioSpeech: "(No clear speech detected in this clip)",
    micError: "Could not access microphone — check browser permissions",
  },
};

const state = {
  uiLang: localStorage.getItem("sawt_ui_lang") || "ar",
  theme: localStorage.getItem("sawt_theme") || "light",
  selectedModel: "nano",
  mode: "verbatim",
  engine: "transformers",
  activeTab: "interactive",
  activeJobId: null,
  activeJob: null,
  systemInfo: null,
  jobs: [],
  pollTimer: null,
  wordNodes: [],
  // Mic state
  recorder: null,
  recStream: null,
  recChunks: [],
  recStart: 0,
  recTimerId: null,
  recRafId: null,
  audioCtx: null,
};

const $ = (id) => document.getElementById(id);

function t(key) {
  return (I18N[state.uiLang] && I18N[state.uiLang][key]) || I18N.en[key] || key;
}

function showToast(msg) {
  const el = $("toast");
  el.textContent = msg;
  el.classList.add("show");
  clearTimeout(el._tid);
  el._tid = setTimeout(() => el.classList.remove("show"), 2400);
}

function formatClock(sec) {
  const s = Math.max(0, Math.floor(sec));
  const m = Math.floor(s / 60);
  const rem = s % 60;
  return `${String(m).padStart(2, "0")}:${String(rem).padStart(2, "0")}`;
}

function formatSrtClock(sec) {
  const totalMs = Math.max(0, Math.round(sec * 1000));
  const ms = totalMs % 1000;
  const totalS = Math.floor(totalMs / 1000);
  const s = totalS % 60;
  const m = Math.floor(totalS / 60) % 60;
  const h = Math.floor(totalS / 3600);
  return `${String(h).padStart(2, "0")}:${String(m).padStart(2, "0")}:${String(s).padStart(2, "0")}.${String(ms).padStart(3, "0")}`;
}

function applyTheme() {
  document.documentElement.setAttribute("data-theme", state.theme);
  localStorage.setItem("sawt_theme", state.theme);
}

function applyUiLang() {
  const isAr = state.uiLang === "ar";
  document.documentElement.lang = isAr ? "ar" : "en";
  document.documentElement.dir = isAr ? "rtl" : "ltr";
  $("langUiToggle").textContent = isAr ? "EN" : "عربي";
  localStorage.setItem("sawt_ui_lang", state.uiLang);

  document.querySelectorAll("[data-i18n]").forEach((el) => {
    const key = el.getAttribute("data-i18n");
    if (key) el.textContent = t(key);
  });
  $("searchInput").placeholder = t("searchPlaceholder");
  renderLanguages();
  renderSystemInfo();
  renderQueue();
}

function renderLanguages() {
  if (!state.systemInfo) return;
  const sel = $("languageSelect");
  const prev = sel.value || "auto";
  sel.innerHTML = "";
  for (const lang of state.systemInfo.languages) {
    const opt = document.createElement("option");
    opt.value = lang.code;
    opt.textContent = state.uiLang === "ar" ? lang.label_ar : lang.label_en;
    sel.appendChild(opt);
  }
  sel.value = prev;
}

function selectModel(modelKey) {
  state.selectedModel = modelKey;
  document.querySelectorAll(".model-option").forEach((btn) => {
    btn.classList.toggle("selected", btn.dataset.model === modelKey);
  });
  if (state.systemInfo && state.systemInfo.models[modelKey]) {
    $("ggufCmdCode").textContent = state.systemInfo.models[modelKey].gguf_llama_cmd;
  }
  updateLoadedBadge();
}

function updateLoadedBadge() {
  const badge = $("loadedBadge");
  const btn = $("preloadBtn");
  if (!state.systemInfo) return;
  const eng = state.systemInfo.engine;
  const loadState = state.systemInfo.model_load_state;
  const isLoaded = eng.loaded_model === state.selectedModel;
  const isLoading = eng.loading_model === state.selectedModel || (loadState && loadState.status === "loading" && loadState.model === state.selectedModel);

  badge.className = "badge";
  if (isLoading) {
    badge.textContent = t("preloadingBtn");
    btn.disabled = true;
    $("hwDot").classList.add("loading");
  } else if (isLoaded) {
    badge.textContent = t("loaded");
    badge.classList.add("cached");
    btn.disabled = true;
    $("hwDot").classList.remove("loading");
  } else {
    const mInfo = state.systemInfo.models[state.selectedModel];
    badge.textContent = mInfo && mInfo.downloaded ? t("cached") : t("notLoaded");
    if (mInfo && mInfo.downloaded) badge.classList.add("cached");
    btn.disabled = false;
    $("hwDot").classList.remove("loading");
  }
}

function renderSystemInfo() {
  if (!state.systemInfo) return;
  const hw = state.systemInfo.hardware;
  const devLabel = hw.device === "cuda"
    ? `${hw.device_name} (${hw.vram_gb} GB)`
    : hw.device === "mps"
      ? `${hw.device_name}`
      : `CPU · ${hw.cpu_cores} cores (${hw.ram_gb} GB RAM)`;
  $("hwText").textContent = devLabel;

  for (const key of ["nano", "full"]) {
    const m = state.systemInfo.models[key];
    const b = $(`badge-${key}`);
    if (!m || !b) continue;
    b.className = "badge";
    if (state.systemInfo.engine.loaded_model === key) {
      b.textContent = state.uiLang === "ar" ? `${m.params} · جاهز` : `${m.params} · Ready`;
      b.classList.add("active");
    } else if (m.downloaded) {
      b.textContent = state.uiLang === "ar" ? `${m.params} · محفوظ` : `${m.params} · Cached`;
      b.classList.add("cached");
    } else {
      b.textContent = m.params;
    }
  }
  updateLoadedBadge();
}

async function fetchSystemInfo(initSelect = false) {
  try {
    const res = await fetch("/api/system");
    if (!res.ok) return;
    state.systemInfo = await res.json();
    renderLanguages();
    if (initSelect && state.systemInfo.hardware?.recommended_model) {
      selectModel(state.systemInfo.hardware.recommended_model);
    }
    renderSystemInfo();
  } catch (_) {}
}

async function preloadSelectedModel() {
  const form = new FormData();
  form.append("model", state.selectedModel);
  $("preloadBtn").disabled = true;
  await fetch("/api/models/load", { method: "POST", body: form });
  await fetchSystemInfo(false);
}

async function uploadFiles(fileList) {
  const files = Array.from(fileList || []);
  if (!files.length) return;
  for (const file of files) {
    const form = new FormData();
    form.append("file", file, file.name);
    form.append("model", state.selectedModel);
    form.append("language", $("languageSelect").value || "auto");
    form.append("mode", state.mode);
    form.append("word_timestamps", $("timestampsToggle").checked ? "true" : "false");
    form.append("engine", state.engine);
    form.append("gguf_url", $("ggufUrlInput").value || "http://127.0.0.1:8080");

    try {
      const res = await fetch("/api/transcribe", { method: "POST", body: form });
      if (!res.ok) throw new Error(await res.text());
      const created = await res.json();
      state.activeJobId = created.id;
      await refreshJobs();
      await loadActiveJob();
    } catch (err) {
      showToast(String(err));
    }
  }
}

async function refreshJobs() {
  try {
    const res = await fetch("/api/jobs");
    if (!res.ok) return;
    state.jobs = await res.json();
    renderQueue();
  } catch (_) {}
}

function renderQueue() {
  const list = $("queueList");
  $("queueCount").textContent = String(state.jobs.length);
  if (!state.jobs.length) {
    list.innerHTML = `<div class="queue-empty">${t("queueEmpty")}</div>`;
    return;
  }

  list.innerHTML = "";
  for (const job of state.jobs) {
    const item = document.createElement("div");
    item.className = `queue-item${job.id === state.activeJobId ? " selected" : ""}`;
    const statusMap = {
      queued: t("statusQueued"),
      running: `${Math.round(job.progress || 0)}% · ${t("statusRunning")}`,
      completed: `${t("statusDone")} · ${job.params.model.toUpperCase()}`,
      failed: t("statusFailed"),
    };
    item.innerHTML = `
      <div class="queue-info">
        <div class="queue-name" title="${escapeHtml(job.filename)}">${escapeHtml(job.filename)}</div>
        <div class="queue-sub">${escapeHtml(statusMap[job.status] || job.status)}</div>
      </div>
      <button type="button" class="queue-del" aria-label="Delete" title="Delete">✕</button>
    `;
    item.addEventListener("click", (e) => {
      if (e.target.closest(".queue-del")) return;
      state.activeJobId = job.id;
      renderQueue();
      loadActiveJob();
    });
    item.querySelector(".queue-del").addEventListener("click", async (e) => {
      e.stopPropagation();
      await fetch(`/api/jobs/${job.id}`, { method: "DELETE" });
      if (state.activeJobId === job.id) {
        state.activeJobId = null;
        state.activeJob = null;
        renderActiveJob();
      }
      await refreshJobs();
    });
    list.appendChild(item);
  }
}

function escapeHtml(str) {
  return String(str || "")
    .replace(/&/g, "&amp;")
    .replace(/</g, "&lt;")
    .replace(/>/g, "&gt;")
    .replace(/"/g, "&quot;");
}

async function loadActiveJob() {
  if (!state.activeJobId) {
    state.activeJob = null;
    renderActiveJob();
    return;
  }
  const cached = state.jobs.find((j) => j.id === state.activeJobId);
  if (cached && (cached.status === "completed" || cached.status === "failed") && (cached.result || cached.error)) {
    const prevStatus = state.activeJob?.id === state.activeJobId ? state.activeJob.status : null;
    state.activeJob = cached;
    renderActiveJob(prevStatus !== state.activeJob.status);
    return;
  }
  try {
    const res = await fetch(`/api/jobs/${state.activeJobId}`);
    if (!res.ok) return;
    const prevStatus = state.activeJob?.id === state.activeJobId ? state.activeJob.status : null;
    state.activeJob = await res.json();
    renderActiveJob(prevStatus !== state.activeJob.status);
  } catch (_) {}
}

function renderActiveJob(statusChanged = true) {
  const job = state.activeJob;
  if (!job) {
    $("emptyStage").classList.remove("hidden");
    $("jobView").classList.add("hidden");
    return;
  }

  $("emptyStage").classList.add("hidden");
  $("jobView").classList.remove("hidden");
  $("jobFilename").textContent = job.filename;

  const statsEl = $("jobStats");
  const progBox = $("jobProgressBox");
  const errBox = $("jobErrorBox");
  const resWrap = $("jobResultWrap");

  if (job.status === "queued" || job.status === "running") {
    statsEl.innerHTML = `<span class="stat-pill">${job.params.model.toUpperCase()} · ${job.params.language}</span>`;
    progBox.classList.remove("hidden");
    errBox.classList.add("hidden");
    resWrap.classList.add("hidden");
    const pct = Math.min(100, Math.max(2, Math.round(job.progress || 0)));
    $("jobPctText").textContent = `${pct}%`;
    $("jobProgressFill").style.width = `${pct}%`;
    $("jobStageText").textContent = state.uiLang === "ar" ? job.stage_ar : job.stage_en;
    if (job.partial_text) {
      $("partialPreview").classList.remove("hidden");
      $("partialPreview").textContent = job.partial_text;
    } else {
      $("partialPreview").classList.add("hidden");
    }
    return;
  }

  if (job.status === "failed") {
    statsEl.innerHTML = "";
    progBox.classList.add("hidden");
    resWrap.classList.add("hidden");
    errBox.classList.remove("hidden");
    errBox.textContent = job.error || "Transcription failed.";
    return;
  }

  // Completed
  progBox.classList.add("hidden");
  errBox.classList.add("hidden");
  resWrap.classList.remove("hidden");

  const r = job.result;
  statsEl.innerHTML = `
    <span class="stat-pill">${r.model.toUpperCase()} (${r.device})</span>
    <span class="stat-pill">${r.duration_sec}s → ${r.elapsed_sec}s (${r.rtfx}x)</span>
    <span class="stat-pill">${r.language === "auto" ? "Auto" : r.language.toUpperCase()} · ${r.mode}</span>
  `;

  const player = $("audioPlayer");
  const desiredSrc = `/api/jobs/${job.id}/audio`;
  if (!player.src || !player.src.endsWith(desiredSrc)) {
    player.src = desiredSrc;
  }

  if (statusChanged || $("panePlain").dataset.jobId !== job.id) {
    $("panePlain").value = r.text || "";
    $("panePlain").dataset.jobId = job.id;
    renderInteractiveWords(r);
    renderSubtitles(r);
  }
}

function renderInteractiveWords(result) {
  const box = $("paneInteractive");
  box.innerHTML = "";
  state.wordNodes = [];
  const words = result.words || [];
  if (!words.length) {
    box.textContent = result.text || t("noAudioSpeech");
    return;
  }
  const frag = document.createDocumentFragment();
  for (const w of words) {
    const span = document.createElement("span");
    span.className = "word-token";
    span.textContent = w.text;
    span.dataset.start = String(w.start);
    span.dataset.end = String(w.end);
    span.title = `${formatSrtClock(w.start)} → ${formatSrtClock(w.end)}`;
    span.addEventListener("click", () => {
      const player = $("audioPlayer");
      player.currentTime = Math.max(0, Number(w.start));
      player.play().catch(() => {});
    });
    frag.appendChild(span);
    frag.appendChild(document.createTextNode(" "));
    state.wordNodes.push({ el: span, start: Number(w.start), end: Number(w.end), raw: w.text.toLowerCase() });
  }
  box.appendChild(frag);
  applySearchFilter();
}

function renderSubtitles(result) {
  const box = $("paneSubtitles");
  box.innerHTML = "";
  const cues = result.cues || [];
  if (!cues.length) {
    box.textContent = result.text || t("noAudioSpeech");
    return;
  }
  const list = document.createElement("div");
  list.className = "cues-list";
  for (const cue of cues) {
    const row = document.createElement("div");
    row.className = "cue-row";
    row.innerHTML = `
      <span class="cue-time">${formatSrtClock(cue.start)} → ${formatSrtClock(cue.end)}</span>
      <span class="cue-text" dir="auto">${escapeHtml(cue.text)}</span>
    `;
    row.addEventListener("click", () => {
      const player = $("audioPlayer");
      player.currentTime = Math.max(0, Number(cue.start));
      player.play().catch(() => {});
    });
    list.appendChild(row);
  }
  box.appendChild(list);
}

function applySearchFilter() {
  const q = ($("searchInput").value || "").trim().toLowerCase();
  for (const node of state.wordNodes) {
    node.el.classList.toggle("match", Boolean(q && node.raw.includes(q)));
  }
}

function switchTab(tabName) {
  state.activeTab = tabName;
  document.querySelectorAll(".tab-btn").forEach((b) => {
    b.classList.toggle("active", b.dataset.tab === tabName);
  });
  $("paneInteractive").classList.toggle("hidden", tabName !== "interactive");
  $("panePlain").classList.toggle("hidden", tabName !== "plain");
  $("paneSubtitles").classList.toggle("hidden", tabName !== "subtitles");
}

/* Microphone Recording with Live Waveform */
async function toggleMicrophone() {
  if (state.recorder && state.recorder.state === "recording") {
    state.recorder.stop();
    return;
  }
  try {
    const stream = await navigator.mediaDevices.getUserMedia({ audio: true });
    state.recStream = stream;
    state.recChunks = [];
    const mime = MediaRecorder.isTypeSupported("audio/webm;codecs=opus")
      ? "audio/webm;codecs=opus"
      : MediaRecorder.isTypeSupported("audio/webm")
        ? "audio/webm"
        : "";
    const recorder = mime ? new MediaRecorder(stream, { mimeType: mime }) : new MediaRecorder(stream);
    state.recorder = recorder;

    recorder.ondataavailable = (e) => {
      if (e.data && e.data.size > 0) state.recChunks.push(e.data);
    };
    recorder.onstop = async () => {
      stopMicVisualizer();
      $("micBtn").classList.remove("recording");
      $("micLabel").textContent = t("micReady");
      $("micTimer").textContent = "00:00";
      const blob = new Blob(state.recChunks, { type: recorder.mimeType || "audio/webm" });
      const ext = (recorder.mimeType || "").includes("ogg") ? "ogg" : "webm";
      const stamp = new Date().toISOString().replace(/[:.]/g, "-").slice(0, 19);
      const file = new File([blob], `mic_${stamp}.${ext}`, { type: blob.type });
      await uploadFiles([file]);
    };

    recorder.start();
    state.recStart = Date.now();
    $("micBtn").classList.add("recording");
    $("micLabel").textContent = t("micRecording");
    state.recTimerId = setInterval(() => {
      $("micTimer").textContent = formatClock((Date.now() - state.recStart) / 1000);
    }, 250);
    startMicVisualizer(stream);
  } catch (_) {
    showToast(t("micError"));
  }
}

function startMicVisualizer(stream) {
  const canvas = $("micCanvas");
  canvas.classList.add("visible");
  const ctx = canvas.getContext("2d");
  const AudioCtx = window.AudioContext || window.webkitAudioContext;
  state.audioCtx = new AudioCtx();
  const src = state.audioCtx.createMediaStreamSource(stream);
  const analyser = state.audioCtx.createAnalyser();
  analyser.fftSize = 64;
  src.connect(analyser);
  const data = new Uint8Array(analyser.frequencyBinCount);

  function draw() {
    state.recRafId = requestAnimationFrame(draw);
    analyser.getByteFrequencyData(data);
    ctx.clearRect(0, 0, canvas.width, canvas.height);
    const barW = Math.max(3, Math.floor(canvas.width / data.length) - 2);
    const accent = getComputedStyle(document.documentElement).getPropertyValue("--accent").trim() || "#c44d23";
    ctx.fillStyle = accent;
    for (let i = 0; i < data.length; i++) {
      const h = Math.max(2, (data[i] / 255) * canvas.height);
      const x = i * (barW + 2);
      const y = (canvas.height - h) / 2;
      ctx.fillRect(x, y, barW, h);
    }
  }
  draw();
}

function stopMicVisualizer() {
  clearInterval(state.recTimerId);
  cancelAnimationFrame(state.recRafId);
  $("micCanvas").classList.remove("visible");
  if (state.recStream) {
    state.recStream.getTracks().forEach((tr) => tr.stop());
    state.recStream = null;
  }
  if (state.audioCtx) {
    state.audioCtx.close().catch(() => {});
    state.audioCtx = null;
  }
}

/* Wire Events */
function init() {
  applyTheme();
  applyUiLang();
  fetchSystemInfo(true);
  refreshJobs();

  $("themeToggle").addEventListener("click", () => {
    state.theme = state.theme === "light" ? "dark" : "light";
    applyTheme();
  });

  $("langUiToggle").addEventListener("click", () => {
    state.uiLang = state.uiLang === "ar" ? "en" : "ar";
    applyUiLang();
  });

  document.querySelectorAll(".model-option").forEach((btn) => {
    btn.addEventListener("click", () => selectModel(btn.dataset.model));
  });

  $("preloadBtn").addEventListener("click", preloadSelectedModel);

  $("engineSelect").addEventListener("change", (e) => {
    state.engine = e.target.value;
    $("ggufUrlField").classList.toggle("hidden", state.engine !== "gguf");
  });

  document.querySelectorAll(".seg-btn").forEach((btn) => {
    btn.addEventListener("click", () => {
      state.mode = btn.dataset.mode;
      document.querySelectorAll(".seg-btn").forEach((b) => b.classList.toggle("active", b === btn));
    });
  });

  const dz = $("dropzone");
  const fi = $("fileInput");
  dz.addEventListener("click", () => fi.click());
  dz.addEventListener("keydown", (e) => {
    if (e.key === "Enter" || e.key === " ") {
      e.preventDefault();
      fi.click();
    }
  });
  fi.addEventListener("change", (e) => {
    uploadFiles(e.target.files);
    fi.value = "";
  });
  ["dragenter", "dragover"].forEach((ev) =>
    dz.addEventListener(ev, (e) => {
      e.preventDefault();
      dz.classList.add("dragover");
    })
  );
  ["dragleave", "drop"].forEach((ev) =>
    dz.addEventListener(ev, (e) => {
      e.preventDefault();
      dz.classList.remove("dragover");
    })
  );
  dz.addEventListener("drop", (e) => {
    if (e.dataTransfer?.files?.length) uploadFiles(e.dataTransfer.files);
  });

  $("micBtn").addEventListener("click", toggleMicrophone);

  document.querySelectorAll(".tab-btn").forEach((btn) => {
    btn.addEventListener("click", () => switchTab(btn.dataset.tab));
  });

  $("searchInput").addEventListener("input", applySearchFilter);

  $("copyBtn").addEventListener("click", async () => {
    const txt = $("panePlain").value || state.activeJob?.result?.text || "";
    if (!txt) return;
    await navigator.clipboard.writeText(txt);
    showToast(t("copied"));
  });

  document.querySelectorAll("[data-export]").forEach((btn) => {
    btn.addEventListener("click", () => {
      if (!state.activeJobId) return;
      const fmt = btn.getAttribute("data-export");
      window.location.href = `/api/jobs/${state.activeJobId}/export/${fmt}`;
    });
  });

  // Sync highlighted word during audio playback
  $("audioPlayer").addEventListener("timeupdate", () => {
    const cur = $("audioPlayer").currentTime;
    for (const node of state.wordNodes) {
      node.el.classList.toggle("playing", cur >= node.start && cur <= node.end + 0.05);
    }
  });

  // Background polling for active jobs & model loading
  state.pollTimer = setInterval(async () => {
    const anyActive = state.jobs.some((j) => j.status === "queued" || j.status === "running");
    const isLoadingModel = state.systemInfo?.model_load_state?.status === "loading" || state.systemInfo?.engine?.loading_model;
    if (anyActive) {
      await refreshJobs();
      if (state.activeJobId) await loadActiveJob();
      await fetchSystemInfo(false);
    } else if (isLoadingModel) {
      await fetchSystemInfo(false);
    }
  }, 900);
}

document.addEventListener("DOMContentLoaded", init);

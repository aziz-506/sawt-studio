use crate::config::app_data_dir;
use crate::vault::WordStamp;
use futures_util::StreamExt;
use libloading::{Library, Symbol};
use serde::{Deserialize, Serialize};
use std::ffi::{CStr, CString};
use std::fs::{self, File};
use std::io::Write;
use std::os::raw::{c_char, c_float, c_int, c_void};
use std::path::{Path, PathBuf};
use std::time::Instant;

const TRANSCRIBE_NATIVE_VERSION: &str = "0.6.0";

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct ModelItem {
    pub id: String,
    pub tier: String,
    pub name_ar: String,
    pub name_en: String,
    pub desc_ar: String,
    pub desc_en: String,
    pub filename: String,
    pub size_mb: u32,
    pub url: String,
    pub downloaded: bool,
    pub loaded: bool,
    pub recommended: bool,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct TranscribeOutput {
    pub text: String,
    pub words: Vec<WordStamp>,
    pub elapsed_sec: f64,
    pub model_id: String,
}

pub fn catalog_specs() -> Vec<ModelItem> {
    vec![
        ModelItem {
            id: "nano-q4".into(),
            tier: "mid".into(),
            name_ar: "Nano 450M · خفيف (Q4_K_M)".into(),
            name_en: "Nano 450M · Fast (Q4_K_M)".into(),
            desc_ar: "مثالي للكمبيوترات المتوسطة واللابتوبات — 335 MB فقط وسرعة فائقة على المعالج (6.5x)".into(),
            desc_en: "Ideal for mid-range PCs & laptops — only 335 MB and 6.5x real-time on CPU".into(),
            filename: "cohere-transcribe-2.0-nano-Q4_K_M.gguf".into(),
            size_mb: 335,
            url: "https://huggingface.co/aziz506/sawt-transcribe-2.0-nano/resolve/main/gguf/cohere-transcribe-2.0-nano-Q4_K_M.gguf".into(),
            downloaded: false,
            loaded: false,
            recommended: true,
        },
        ModelItem {
            id: "nano-q8".into(),
            tier: "mid".into(),
            name_ar: "Nano 450M · دقة عالية (Q8_0)".into(),
            name_en: "Nano 450M · High Quality (Q8_0)".into(),
            desc_ar: "دقة مطابقة للأصل في حجم 528 MB — توازن ممتاز على CPU وكروت 4GB".into(),
            desc_en: "Near-lossless Nano accuracy in 528 MB — crisp balance on CPU & 4GB GPUs".into(),
            filename: "cohere-transcribe-2.0-nano-Q8_0.gguf".into(),
            size_mb: 528,
            url: "https://huggingface.co/aziz506/sawt-transcribe-2.0-nano/resolve/main/gguf/cohere-transcribe-2.0-nano-Q8_0.gguf".into(),
            downloaded: false,
            loaded: false,
            recommended: false,
        },
        ModelItem {
            id: "full-q4".into(),
            tier: "power".into(),
            name_ar: "Full 2B · كمبيوتر قوي (Q4_K_M)".into(),
            name_en: "Full 2B · Powerful PC (Q4_K_M)".into(),
            desc_ar: "أقوى دقة للهجة السعودية والضوضاء والتبديل عربي–إنجليزي بحجم 1.40 GB".into(),
            desc_en: "Flagship 2B accuracy for Saudi Arabic, noisy rooms & code-switching (1.40 GB)".into(),
            filename: "cohere-transcribe-2.0-Q4_K_M.gguf".into(),
            size_mb: 1405,
            url: "https://huggingface.co/aziz506/sawt-transcribe-2.0/resolve/main/gguf/cohere-transcribe-2.0-Q4_K_M.gguf".into(),
            downloaded: false,
            loaded: false,
            recommended: false,
        },
        ModelItem {
            id: "full-q8".into(),
            tier: "power".into(),
            name_ar: "Full 2B · أقصى دقة (Q8_0)".into(),
            name_en: "Full 2B · Maximum Quality (Q8_0)".into(),
            desc_ar: "أعلى دقة ممكنة لكروت الشاشة 8GB+ أو أجهزة Mac بذاكرة 16GB+".into(),
            desc_en: "Maximum studio precision for 8GB+ GPUs or 16GB+ Apple Silicon Macs".into(),
            filename: "cohere-transcribe-2.0-Q8_0.gguf".into(),
            size_mb: 2352,
            url: "https://huggingface.co/aziz506/sawt-transcribe-2.0/resolve/main/gguf/cohere-transcribe-2.0-Q8_0.gguf".into(),
            downloaded: false,
            loaded: false,
            recommended: false,
        },
    ]
}

pub fn models_dir() -> PathBuf {
    let dir = app_data_dir().join("models");
    let _ = fs::create_dir_all(&dir);
    dir
}

pub fn runtime_dir() -> PathBuf {
    let dir = app_data_dir().join("runtime").join(TRANSCRIBE_NATIVE_VERSION);
    let _ = fs::create_dir_all(&dir);
    dir
}

pub fn model_file_path(model_id: &str) -> Option<PathBuf> {
    catalog_specs()
        .into_iter()
        .find(|m| m.id == model_id)
        .map(|m| models_dir().join(m.filename))
}

// =========================================================================
// Exact C ABI structs for transcribe.cpp v0.6.0 (verified against transcribe.h)
// sizeof(MODEL_LOAD)=32, sizeof(SESSION)=24, sizeof(RUN)=112, sizeof(WORD)=48
// =========================================================================

#[repr(C)]
struct TranscribeModelLoadParams {
    struct_size: u64,
    backend: i32,
    _pad0: i32,
    device: *mut c_void,
    no_mmap: bool,
    metadata_only: bool,
    _pad1: [u8; 6],
}

#[repr(C)]
struct TranscribeSessionParams {
    struct_size: u64,
    n_threads: c_int,
    kv_type: i32,
    n_ctx: i32,
    _pad0: i32,
}

#[repr(C)]
struct TranscribeRunParams {
    struct_size: u64,
    task: i32,
    timestamps: i32,
    pnc: i32,
    itn: i32,
    diarize: i32,
    _pad0: i32,
    language: *const c_char,
    target_language: *const c_char,
    keep_special_tags: bool,
    _pad1: [u8; 7],
    family: *const c_void,
    spec_k_drafts: i32,
    _pad2: i32,
    vocabulary: *const *const c_char,
    n_vocabulary: i32,
    _pad3: i32,
    prompt: *const c_char,
    prefix: *const c_char,
    transcript_style: i32,
    _pad4: i32,
}

#[repr(C)]
struct TranscribeWord {
    struct_size: u64,
    t0_ms: i64,
    t1_ms: i64,
    seg_index: c_int,
    first_token: c_int,
    n_tokens: c_int,
    _pad0: c_int,
    text: *const c_char,
}

type FnInitBackends = unsafe extern "C" fn(*const c_char) -> c_int;
type FnAbiSize = unsafe extern "C" fn(c_int) -> usize;
type FnModelLoadInit = unsafe extern "C" fn(*mut TranscribeModelLoadParams);
type FnSessionInit = unsafe extern "C" fn(*mut TranscribeSessionParams);
type FnRunInit = unsafe extern "C" fn(*mut TranscribeRunParams);
type FnWordInit = unsafe extern "C" fn(*mut TranscribeWord);
type FnOpen = unsafe extern "C" fn(
    *const c_char,
    *const TranscribeModelLoadParams,
    *const TranscribeSessionParams,
    *mut *mut c_void,
) -> c_int;
type FnClose = unsafe extern "C" fn(*mut c_void);
type FnRun = unsafe extern "C" fn(*mut c_void, *const c_float, usize, *const TranscribeRunParams) -> c_int;
type FnFullText = unsafe extern "C" fn(*const c_void) -> *const c_char;
type FnNWords = unsafe extern "C" fn(*const c_void) -> c_int;
type FnGetWord = unsafe extern "C" fn(*const c_void, c_int, *mut TranscribeWord) -> c_int;
type FnStatusStr = unsafe extern "C" fn(c_int) -> *const c_char;

struct LoadedRuntime {
    lib: Library,
    _artifact_dir: PathBuf,
}

pub struct NativeEngine {
    runtime: Option<LoadedRuntime>,
    session: *mut c_void,
    loaded_model_id: Option<String>,
}

// Safety: NativeEngine is always guarded behind a parking_lot::Mutex,
// satisfying transcribe.cpp's single-in-flight-session contract.
unsafe impl Send for NativeEngine {}

impl Drop for NativeEngine {
    fn drop(&mut self) {
        self.unload_session();
    }
}

impl NativeEngine {
    pub fn new() -> Self {
        Self {
            runtime: None,
            session: std::ptr::null_mut(),
            loaded_model_id: None,
        }
    }

    pub fn loaded_model_id(&self) -> Option<String> {
        self.loaded_model_id.clone()
    }

    pub fn is_runtime_ready(&self) -> bool {
        self.runtime.is_some() || find_existing_native_lib().is_some()
    }

    pub fn list_models(&self) -> Vec<ModelItem> {
        catalog_specs()
            .into_iter()
            .map(|mut item| {
                let path = models_dir().join(&item.filename);
                item.downloaded = path.is_file() && fs::metadata(&path).map(|m| m.len() > 50_000_000).unwrap_or(false);
                item.loaded = self.loaded_model_id.as_deref() == Some(item.id.as_str());
                item
            })
            .collect()
    }

    pub fn ensure_runtime_loaded(&mut self) -> anyhow::Result<()> {
        if self.runtime.is_some() {
            return Ok(());
        }
        let (lib_path, artifact_dir) = find_existing_native_lib().ok_or_else(|| {
            anyhow::anyhow!("Native transcribe.cpp runtime not installed yet. Click Download Model to fetch it automatically.")
        })?;

        unsafe {
            let lib = Library::new(&lib_path)
                .map_err(|e| anyhow::anyhow!("Failed to load native runtime {}: {e}", lib_path.display()))?;

            // Verify C ABI sizes match our #[repr(C)] definitions before invoking
            let abi_size: Symbol<FnAbiSize> = lib.get(b"transcribe_abi_struct_size\0")?;
            let sz_mp = abi_size(0);
            let sz_sp = abi_size(1);
            let sz_rp = abi_size(2);
            let sz_wd = abi_size(7);
            if sz_mp != std::mem::size_of::<TranscribeModelLoadParams>()
                || sz_sp != std::mem::size_of::<TranscribeSessionParams>()
                || sz_rp != std::mem::size_of::<TranscribeRunParams>()
                || sz_wd != std::mem::size_of::<TranscribeWord>()
            {
                return Err(anyhow::anyhow!(
                    "transcribe.cpp ABI mismatch: got ({sz_mp},{sz_sp},{sz_rp},{sz_wd})"
                ));
            }

            let init_backends: Symbol<FnInitBackends> = lib.get(b"transcribe_init_backends\0")?;
            let c_dir = CString::new(artifact_dir.to_string_lossy().as_ref())?;
            let st = init_backends(c_dir.as_ptr());
            if st != 0 {
                return Err(anyhow::anyhow!("transcribe_init_backends failed (status={st})"));
            }

            self.runtime = Some(LoadedRuntime { lib, _artifact_dir: artifact_dir });
        }
        Ok(())
    }

    pub fn load_model(&mut self, model_id: &str) -> anyhow::Result<()> {
        if self.loaded_model_id.as_deref() == Some(model_id) && !self.session.is_null() {
            return Ok(());
        }
        self.ensure_runtime_loaded()?;
        let model_path = model_file_path(model_id)
            .ok_or_else(|| anyhow::anyhow!("Unknown model id: {model_id}"))?;
        if !model_path.is_file() {
            return Err(anyhow::anyhow!(
                "Model file not downloaded yet: {}",
                model_path.display()
            ));
        }

        self.unload_session();
        let rt = self.runtime.as_ref().unwrap();
        unsafe {
            let mp_init: Symbol<FnModelLoadInit> = rt.lib.get(b"transcribe_model_load_params_init\0")?;
            let sp_init: Symbol<FnSessionInit> = rt.lib.get(b"transcribe_session_params_init\0")?;
            let open: Symbol<FnOpen> = rt.lib.get(b"transcribe_open\0")?;

            let mut mp = std::mem::zeroed::<TranscribeModelLoadParams>();
            let mut sp = std::mem::zeroed::<TranscribeSessionParams>();
            mp_init(&mut mp);
            sp_init(&mut sp);

            let c_path = CString::new(model_path.to_string_lossy().as_ref())?;
            let mut session: *mut c_void = std::ptr::null_mut();
            let st = open(c_path.as_ptr(), &mp, &sp, &mut session);
            if st != 0 || session.is_null() {
                let err_msg = self.status_text(st);
                return Err(anyhow::anyhow!("transcribe_open failed: {err_msg} ({st})"));
            }
            self.session = session;
            self.loaded_model_id = Some(model_id.to_string());
        }
        Ok(())
    }

    pub fn unload_session(&mut self) {
        if !self.session.is_null() {
            if let Some(rt) = &self.runtime {
                unsafe {
                    if let Ok(close) = rt.lib.get::<FnClose>(b"transcribe_close\0") {
                        close(self.session);
                    }
                }
            }
            self.session = std::ptr::null_mut();
        }
        self.loaded_model_id = None;
    }

    pub fn transcribe_pcm(
        &mut self,
        pcm_16k: &[f32],
        model_id: &str,
        language: &str,
        style: &str,
    ) -> anyhow::Result<TranscribeOutput> {
        if pcm_16k.len() < 1600 {
            return Ok(TranscribeOutput {
                text: String::new(),
                words: Vec::new(),
                elapsed_sec: 0.0,
                model_id: model_id.to_string(),
            });
        }
        self.load_model(model_id)?;
        let rt = self.runtime.as_ref().unwrap();
        let t0 = Instant::now();

        unsafe {
            let rp_init: Symbol<FnRunInit> = rt.lib.get(b"transcribe_run_params_init\0")?;
            let run: Symbol<FnRun> = rt.lib.get(b"transcribe_run\0")?;
            let full_text: Symbol<FnFullText> = rt.lib.get(b"transcribe_full_text\0")?;
            let n_words_fn: Symbol<FnNWords> = rt.lib.get(b"transcribe_n_words\0")?;
            let word_init: Symbol<FnWordInit> = rt.lib.get(b"transcribe_word_init\0")?;
            let get_word: Symbol<FnGetWord> = rt.lib.get(b"transcribe_get_word\0")?;

            let mut rp = std::mem::zeroed::<TranscribeRunParams>();
            rp_init(&mut rp);
            rp.timestamps = 1; // AUTO -> 10ms word timestamps for Cohere Transcribe 2.0
            rp.transcript_style = if style == "clean" { 2 } else { 1 };

            let lang_cstr = if language.is_empty() || language == "auto" {
                None
            } else {
                Some(CString::new(language)?)
            };
            if let Some(ref c) = lang_cstr {
                rp.language = c.as_ptr();
            } else {
                rp.language = std::ptr::null();
            }

            let st = run(self.session, pcm_16k.as_ptr(), pcm_16k.len(), &rp);
            if st != 0 && st != 18 && st != 19 {
                let msg = self.status_text(st);
                return Err(anyhow::anyhow!("transcribe_run failed: {msg} ({st})"));
            }

            let raw_ptr = full_text(self.session);
            let text = if raw_ptr.is_null() {
                String::new()
            } else {
                CStr::from_ptr(raw_ptr).to_string_lossy().trim().to_string()
            };

            let n_words = n_words_fn(self.session);
            let mut words = Vec::with_capacity(n_words.max(0) as usize);
            for i in 0..n_words {
                let mut w = std::mem::zeroed::<TranscribeWord>();
                word_init(&mut w);
                if get_word(self.session, i, &mut w) == 0 && !w.text.is_null() {
                    let wt = CStr::from_ptr(w.text).to_string_lossy().trim().to_string();
                    if !wt.is_empty() {
                        words.push(WordStamp {
                            text: wt,
                            start: (w.t0_ms as f64) / 1000.0,
                            end: (w.t1_ms as f64) / 1000.0,
                        });
                    }
                }
            }

            Ok(TranscribeOutput {
                text,
                words,
                elapsed_sec: t0.elapsed().as_secs_f64(),
                model_id: model_id.to_string(),
            })
        }
    }

    fn status_text(&self, code: c_int) -> String {
        if let Some(rt) = &self.runtime {
            unsafe {
                if let Ok(f) = rt.lib.get::<FnStatusStr>(b"transcribe_status_string\0") {
                    let p = f(code);
                    if !p.is_null() {
                        return CStr::from_ptr(p).to_string_lossy().to_string();
                    }
                }
            }
        }
        format!("status {code}")
    }
}

pub fn native_lib_filename() -> &'static str {
    #[cfg(target_os = "windows")]
    {
        "transcribe.dll"
    }
    #[cfg(target_os = "macos")]
    {
        "libtranscribe.dylib"
    }
    #[cfg(all(not(target_os = "windows"), not(target_os = "macos")))]
    {
        "libtranscribe.so"
    }
}

pub fn runtime_download_url() -> &'static str {
    #[cfg(target_os = "windows")]
    {
        "https://github.com/handy-computer/transcribe.cpp/releases/download/v0.6.0/transcribe-native-0.6.0-windows-x86_64-cpu-vulkan.tar.gz"
    }
    #[cfg(all(target_os = "macos", target_arch = "aarch64"))]
    {
        "https://github.com/handy-computer/transcribe.cpp/releases/download/v0.6.0/transcribe-native-0.6.0-macos-arm64-metal.tar.gz"
    }
    #[cfg(all(target_os = "macos", not(target_arch = "aarch64")))]
    {
        "https://github.com/handy-computer/transcribe.cpp/releases/download/v0.6.0/transcribe-native-0.6.0-macos-x86_64-cpu.tar.gz"
    }
    #[cfg(all(target_os = "linux", target_arch = "aarch64"))]
    {
        "https://github.com/handy-computer/transcribe.cpp/releases/download/v0.6.0/transcribe-native-0.6.0-linux-aarch64-cpu-vulkan.tar.gz"
    }
    #[cfg(all(target_os = "linux", not(target_arch = "aarch64")))]
    {
        "https://github.com/handy-computer/transcribe.cpp/releases/download/v0.6.0/transcribe-native-0.6.0-linux-x86_64-cpu-vulkan.tar.gz"
    }
}

pub fn find_existing_native_lib() -> Option<(PathBuf, PathBuf)> {
    let fname = native_lib_filename();
    let mut candidates: Vec<PathBuf> = Vec::new();

    if let Ok(env_dir) = std::env::var("SAWT_RUNTIME_DIR") {
        candidates.push(PathBuf::from(env_dir));
    }
    if let Ok(exe) = std::env::current_exe() {
        if let Some(dir) = exe.parent() {
            candidates.push(dir.join("runtime"));
            candidates.push(dir.to_path_buf());
        }
    }
    let rt_root = runtime_dir();
    candidates.push(rt_root.clone());
    if let Ok(entries) = fs::read_dir(&rt_root) {
        for entry in entries.flatten() {
            if entry.path().is_dir() {
                candidates.push(entry.path());
            }
        }
    }

    for dir in candidates {
        let lib = dir.join(fname);
        if lib.is_file() {
            return Some((lib, dir));
        }
    }
    None
}

pub async fn download_runtime_if_needed<F>(on_progress: F) -> anyhow::Result<PathBuf>
where
    F: Fn(f64, String) + Send + Sync,
{
    if let Some((_, dir)) = find_existing_native_lib() {
        return Ok(dir);
    }
    let url = runtime_download_url();
    let rt_root = runtime_dir();
    let archive_path = rt_root.join("runtime.tar.gz");

    download_file_streaming(url, &archive_path, |pct| {
        on_progress(pct * 0.25, "runtime".into());
    })
    .await?;

    let tar_gz = File::open(&archive_path)?;
    let dec = flate2::read::GzDecoder::new(tar_gz);
    let mut archive = tar::Archive::new(dec);
    archive.unpack(&rt_root)?;
    let _ = fs::remove_file(&archive_path);

    let (_, dir) = find_existing_native_lib()
        .ok_or_else(|| anyhow::anyhow!("Native runtime extracted, but {} was not found", native_lib_filename()))?;
    Ok(dir)
}

pub async fn download_model_and_runtime<F>(model_id: &str, on_progress: F) -> anyhow::Result<PathBuf>
where
    F: Fn(f64, String) + Send + Sync,
{
    let spec = catalog_specs()
        .into_iter()
        .find(|m| m.id == model_id)
        .ok_or_else(|| anyhow::anyhow!("Unknown model id: {model_id}"))?;

    let need_runtime = find_existing_native_lib().is_none();
    if need_runtime {
        download_runtime_if_needed(|p, stage| on_progress(p, stage)).await?;
    }

    let dest = models_dir().join(&spec.filename);
    if dest.is_file() && fs::metadata(&dest).map(|m| m.len() > 50_000_000).unwrap_or(false) {
        on_progress(100.0, model_id.to_string());
        return Ok(dest);
    }

    let part_path = models_dir().join(format!("{}.part", spec.filename));
    let base_offset = if need_runtime { 25.0 } else { 0.0 };
    let span = 100.0 - base_offset;

    download_file_streaming(&spec.url, &part_path, |pct| {
        on_progress(base_offset + (pct / 100.0) * span, model_id.to_string());
    })
    .await?;

    fs::rename(&part_path, &dest)?;
    on_progress(100.0, model_id.to_string());
    Ok(dest)
}

async fn download_file_streaming<F>(url: &str, dest: &Path, on_pct: F) -> anyhow::Result<()>
where
    F: Fn(f64),
{
    let client = reqwest::Client::builder()
        .user_agent("SawtFlow/1.2.0")
        .build()?;
    let resp = client.get(url).send().await?.error_for_status()?;
    let total = resp.content_length().unwrap_or(0);
    let mut file = File::create(dest)?;
    let mut stream = resp.bytes_stream();
    let mut downloaded: u64 = 0;
    let mut last_reported = -1.0_f64;

    while let Some(chunk) = stream.next().await {
        let bytes = chunk?;
        file.write_all(&bytes)?;
        downloaded += bytes.len() as u64;
        if total > 0 {
            let pct = ((downloaded as f64 / total as f64) * 100.0).min(100.0);
            if pct - last_reported >= 0.8 || pct >= 100.0 {
                last_reported = pct;
                on_pct(pct);
            }
        }
    }
    file.flush()?;
    on_pct(100.0);
    Ok(())
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn verify_transcribe_cpp_v060_abi_struct_sizes() {
        assert_eq!(std::mem::size_of::<TranscribeModelLoadParams>(), 32);
        assert_eq!(std::mem::size_of::<TranscribeSessionParams>(), 24);
        assert_eq!(std::mem::size_of::<TranscribeRunParams>(), 112);
        assert_eq!(std::mem::size_of::<TranscribeWord>(), 48);
    }
}

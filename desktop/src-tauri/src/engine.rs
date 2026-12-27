use crate::config::app_data_dir;
use crate::vault::WordStamp;
use futures_util::StreamExt;
use libloading::{Library, Symbol};
use serde::{Deserialize, Serialize};
use std::ffi::{CStr, CString};
use std::fs::{self, File, OpenOptions};
use std::io::{Read, Write};
use std::os::raw::{c_char, c_float, c_int, c_void};
use std::path::{Path, PathBuf};
use std::time::{Duration, Instant};

const TRANSCRIBE_NATIVE_VERSION: &str = "0.6.0";
const MIN_VALID_MODEL_BYTES: u64 = 50_000_000;
const DOWNLOAD_MAX_ATTEMPTS: usize = 4;
const DOWNLOAD_CONNECT_TIMEOUT_SECS: u64 = 25;
const DOWNLOAD_CHUNK_TIMEOUT_SECS: u64 = 45;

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

#[derive(Debug, Clone)]
pub struct DownloadUpdate {
    pub stage: String,
    pub percent: f64,
    pub downloaded_mb: f64,
    pub total_mb: f64,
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

pub fn has_gguf_magic(path: &Path) -> bool {
    let Ok(mut f) = File::open(path) else {
        return false;
    };
    let mut magic = [0u8; 4];
    f.read_exact(&mut magic).is_ok() && &magic == b"GGUF"
}

pub fn is_valid_gguf_file(path: &Path) -> bool {
    path.is_file()
        && fs::metadata(path)
            .map(|m| m.len() >= MIN_VALID_MODEL_BYTES)
            .unwrap_or(false)
        && has_gguf_magic(path)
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

const TRANSCRIBE_BACKEND_CPU: i32 = 1;

type FnInitBackends = unsafe extern "C" fn(*const c_char) -> c_int;
type FnInitBackendsDefault = unsafe extern "C" fn() -> c_int;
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
type FnRun =
    unsafe extern "C" fn(*mut c_void, *const c_float, usize, *const TranscribeRunParams) -> c_int;
type FnFullText = unsafe extern "C" fn(*const c_void) -> *const c_char;
type FnNWords = unsafe extern "C" fn(*const c_void) -> c_int;
type FnGetWord = unsafe extern "C" fn(*const c_void, c_int, *mut TranscribeWord) -> c_int;
type FnStatusStr = unsafe extern "C" fn(c_int) -> *const c_char;

struct LoadedRuntime {
    // Field order matters: `lib` (transcribe.dll) drops BEFORE `_deps` (ggml.dll, ggml-base.dll).
    lib: Library,
    _deps: Vec<Library>,
    _artifact_dir: PathBuf,
    #[cfg(target_os = "windows")]
    _dll_dir_cookie: *mut c_void,
}

#[cfg(target_os = "windows")]
impl Drop for LoadedRuntime {
    fn drop(&mut self) {
        if !self._dll_dir_cookie.is_null() {
            unsafe {
                let _ = windows_sys::Win32::System::LibraryLoader::RemoveDllDirectory(
                    self._dll_dir_cookie,
                );
            }
        }
    }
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

#[cfg(target_os = "windows")]
unsafe fn load_native_runtime_platform(
    lib_path: &Path,
    artifact_dir: &Path,
) -> anyhow::Result<LoadedRuntime> {
    use libloading::os::windows::Library as WinLibrary;
    use std::os::windows::ffi::OsStrExt;
    use windows_sys::Win32::System::LibraryLoader::{
        AddDllDirectory, SetDefaultDllDirectories, LOAD_LIBRARY_SEARCH_DEFAULT_DIRS,
        LOAD_LIBRARY_SEARCH_DLL_LOAD_DIR,
    };

    const LOAD_FLAGS: u32 = LOAD_LIBRARY_SEARCH_DLL_LOAD_DIR | LOAD_LIBRARY_SEARCH_DEFAULT_DIRS;

    // Register the extracted runtime folder in Windows' DLL search path so both
    // transcribe.dll's static imports (ggml.dll, ggml-base.dll) AND ggml's dynamic
    // backend plugins (ggml-cpu-*.dll, ggml-vulkan.dll) resolve cleanly on every PC.
    let _ = SetDefaultDllDirectories(LOAD_LIBRARY_SEARCH_DEFAULT_DIRS);
    let wide_dir: Vec<u16> = artifact_dir
        .as_os_str()
        .encode_wide()
        .chain(std::iter::once(0))
        .collect();
    let cookie = AddDllDirectory(wide_dir.as_ptr());

    let mut deps: Vec<Library> = Vec::new();
    for dep_name in ["ggml-base.dll", "ggml.dll"] {
        let dep_path = artifact_dir.join(dep_name);
        if dep_path.is_file() {
            let dep_lib = WinLibrary::load_with_flags(&dep_path, LOAD_FLAGS)
                .map(Library::from)
                .map_err(|e| format_windows_dll_error(&dep_path, &e))?;
            deps.push(dep_lib);
        }
    }

    let lib = WinLibrary::load_with_flags(lib_path, LOAD_FLAGS)
        .map(Library::from)
        .map_err(|e| format_windows_dll_error(lib_path, &e))?;

    Ok(LoadedRuntime {
        lib,
        _deps: deps,
        _artifact_dir: artifact_dir.to_path_buf(),
        _dll_dir_cookie: cookie,
    })
}

#[cfg(target_os = "windows")]
fn format_windows_dll_error(path: &Path, err: &libloading::Error) -> anyhow::Error {
    let raw = err.to_string();
    let lower = raw.to_lowercase();
    if lower.contains("126") || lower.contains("module could not be found") {
        anyhow::anyhow!(
            "Failed to load native engine ({}): missing Windows C++ runtime dependency. \
             Please install Microsoft Visual C++ 2015–2022 Redistributable (x64) from \
             https://aka.ms/vs/17/release/vc_redist.x64.exe and try again. ({raw})",
            path.file_name()
                .map(|s| s.to_string_lossy().to_string())
                .unwrap_or_else(|| path.display().to_string())
        )
    } else {
        anyhow::anyhow!("Failed to load native runtime {}: {raw}", path.display())
    }
}

#[cfg(not(target_os = "windows"))]
unsafe fn load_native_runtime_platform(
    lib_path: &Path,
    artifact_dir: &Path,
) -> anyhow::Result<LoadedRuntime> {
    let lib = Library::new(lib_path)
        .map_err(|e| anyhow::anyhow!("Failed to load native runtime {}: {e}", lib_path.display()))?;
    Ok(LoadedRuntime {
        lib,
        _deps: Vec::new(),
        _artifact_dir: artifact_dir.to_path_buf(),
    })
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
                item.downloaded = is_valid_gguf_file(&path);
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
            anyhow::anyhow!(
                "Native transcribe.cpp runtime not installed yet. Click Download Model to fetch it automatically."
            )
        })?;

        unsafe {
            let loaded = load_native_runtime_platform(&lib_path, &artifact_dir)?;

            // Verify C ABI sizes match our #[repr(C)] definitions before invoking
            let abi_size: Symbol<FnAbiSize> = loaded.lib.get(b"transcribe_abi_struct_size\0")?;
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

            // Prefer transcribe_init_backends_default() (resolves DLL folder natively via Win32 wide path)
            let st = if let Ok(init_default) = loaded
                .lib
                .get::<FnInitBackendsDefault>(b"transcribe_init_backends_default\0")
            {
                let s = init_default();
                if s == 0 {
                    0
                } else {
                    let init_backends: Symbol<FnInitBackends> =
                        loaded.lib.get(b"transcribe_init_backends\0")?;
                    let c_dir = CString::new(artifact_dir.to_string_lossy().as_ref())?;
                    init_backends(c_dir.as_ptr())
                }
            } else {
                let init_backends: Symbol<FnInitBackends> =
                    loaded.lib.get(b"transcribe_init_backends\0")?;
                let c_dir = CString::new(artifact_dir.to_string_lossy().as_ref())?;
                init_backends(c_dir.as_ptr())
            };

            if st != 0 {
                return Err(anyhow::anyhow!(
                    "transcribe_init_backends failed (status={st}) in {}",
                    artifact_dir.display()
                ));
            }

            self.runtime = Some(loaded);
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
        if !is_valid_gguf_file(&model_path) {
            return Err(anyhow::anyhow!(
                "Model file is missing or incomplete: {}",
                model_path.display()
            ));
        }

        self.unload_session();
        let rt = self.runtime.as_ref().unwrap();
        unsafe {
            let mp_init: Symbol<FnModelLoadInit> =
                rt.lib.get(b"transcribe_model_load_params_init\0")?;
            let sp_init: Symbol<FnSessionInit> = rt.lib.get(b"transcribe_session_params_init\0")?;
            let open: Symbol<FnOpen> = rt.lib.get(b"transcribe_open\0")?;

            let mut sp = std::mem::zeroed::<TranscribeSessionParams>();
            sp_init(&mut sp);

            let c_path = CString::new(model_path.to_string_lossy().as_ref())?;

            // Attempt 1: AUTO backend (GPU Vulkan/Metal when healthy, CPU otherwise)
            let mut mp = std::mem::zeroed::<TranscribeModelLoadParams>();
            mp_init(&mut mp);
            let mut session: *mut c_void = std::ptr::null_mut();
            let mut st = open(c_path.as_ptr(), &mp, &sp, &mut session);

            // Attempt 2: Explicit CPU fallback (protects Windows PCs with broken Vulkan drivers)
            if st != 0 || session.is_null() {
                mp_init(&mut mp);
                mp.backend = TRANSCRIBE_BACKEND_CPU;
                session = std::ptr::null_mut();
                st = open(c_path.as_ptr(), &mp, &sp, &mut session);
            }

            // Attempt 3: CPU + no_mmap fallback (protects Windows OneDrive/encrypted volumes)
            if st != 0 || session.is_null() {
                mp_init(&mut mp);
                mp.backend = TRANSCRIBE_BACKEND_CPU;
                mp.no_mmap = true;
                session = std::ptr::null_mut();
                st = open(c_path.as_ptr(), &mp, &sp, &mut session);
            }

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

fn runtime_expected_bytes() -> u64 {
    #[cfg(target_os = "windows")]
    {
        18_044_508
    }
    #[cfg(all(target_os = "macos", target_arch = "aarch64"))]
    {
        2_823_711
    }
    #[cfg(all(target_os = "macos", not(target_arch = "aarch64")))]
    {
        1_913_238
    }
    #[cfg(all(target_os = "linux", target_arch = "aarch64"))]
    {
        18_271_700
    }
    #[cfg(all(target_os = "linux", not(target_arch = "aarch64")))]
    {
        22_614_272
    }
}

pub fn is_complete_runtime_dir(dir: &Path) -> bool {
    let main_lib = dir.join(native_lib_filename());
    if !main_lib.is_file() || fs::metadata(&main_lib).map(|m| m.len() < 100_000).unwrap_or(true) {
        return false;
    }
    #[cfg(target_os = "windows")]
    {
        for dep in ["ggml.dll", "ggml-base.dll"] {
            let p = dir.join(dep);
            if !p.is_file() || fs::metadata(&p).map(|m| m.len() < 10_000).unwrap_or(true) {
                return false;
            }
        }
    }
    true
}

fn find_native_lib_in_root(root: &Path) -> Option<(PathBuf, PathBuf)> {
    if is_complete_runtime_dir(root) {
        return Some((root.join(native_lib_filename()), root.to_path_buf()));
    }
    if let Ok(entries) = fs::read_dir(root) {
        for entry in entries.flatten() {
            let p = entry.path();
            if p.is_dir() && !p.file_name().is_some_and(|n| n.to_string_lossy().starts_with("_tmp")) {
                if is_complete_runtime_dir(&p) {
                    return Some((p.join(native_lib_filename()), p));
                }
                if let Ok(sub_entries) = fs::read_dir(&p) {
                    for sub in sub_entries.flatten() {
                        let sp = sub.path();
                        if sp.is_dir() && is_complete_runtime_dir(&sp) {
                            return Some((sp.join(native_lib_filename()), sp));
                        }
                    }
                }
            }
        }
    }
    None
}

pub fn find_existing_native_lib() -> Option<(PathBuf, PathBuf)> {
    let mut roots: Vec<PathBuf> = Vec::new();

    if let Ok(env_dir) = std::env::var("SAWT_RUNTIME_DIR") {
        roots.push(PathBuf::from(env_dir));
    }
    if let Ok(exe) = std::env::current_exe() {
        if let Some(dir) = exe.parent() {
            roots.push(dir.join("runtime"));
            roots.push(dir.to_path_buf());
        }
    }
    roots.push(runtime_dir());

    for root in roots {
        if let Some(found) = find_native_lib_in_root(&root) {
            return Some(found);
        }
    }
    None
}

pub async fn download_runtime_if_needed<F>(on_progress: &F) -> anyhow::Result<PathBuf>
where
    F: Fn(DownloadUpdate) + Send + Sync,
{
    if let Some((_, dir)) = find_existing_native_lib() {
        return Ok(dir);
    }
    let url = runtime_download_url();
    let rt_root = runtime_dir();
    let archive_path = rt_root.join("runtime.tar.gz.part");
    let expected = runtime_expected_bytes();
    let expected_mb = expected as f64 / 1_048_576.0;

    on_progress(DownloadUpdate {
        stage: "runtime".into(),
        percent: 1.0,
        downloaded_mb: 0.0,
        total_mb: expected_mb,
    });

    download_file_resilient(url, &archive_path, expected, |pct, dl_b, tot_b| {
        on_progress(DownloadUpdate {
            stage: "runtime".into(),
            percent: (pct * 0.16).clamp(1.0, 16.0),
            downloaded_mb: dl_b as f64 / 1_048_576.0,
            total_mb: tot_b.max(expected) as f64 / 1_048_576.0,
        });
    })
    .await?;

    on_progress(DownloadUpdate {
        stage: "extracting".into(),
        percent: 17.0,
        downloaded_mb: expected_mb,
        total_mb: expected_mb,
    });

    // Unpack archive on blocking pool into a staging directory so failed partial runs never poison runtime_dir
    let archive_clone = archive_path.clone();
    let rt_root_clone = rt_root.clone();
    let extracted_dir = tokio::task::spawn_blocking(move || -> anyhow::Result<PathBuf> {
        let staging = rt_root_clone.join("_tmp_extract");
        let _ = fs::remove_dir_all(&staging);
        fs::create_dir_all(&staging)?;

        let tar_gz = File::open(&archive_clone)?;
        let dec = flate2::read::GzDecoder::new(tar_gz);
        let mut archive = tar::Archive::new(dec);
        archive.unpack(&staging)?;

        let (_, found_in_staging) = find_native_lib_in_root(&staging).ok_or_else(|| {
            anyhow::anyhow!(
                "Native runtime extracted, but {} (and companion ggml libraries) were not found",
                native_lib_filename()
            )
        })?;

        let final_dir = rt_root_clone.join("native");
        if final_dir.exists() {
            let _ = fs::remove_dir_all(&final_dir);
        }
        rename_with_retry(&found_in_staging, &final_dir)?;
        let _ = fs::remove_dir_all(&staging);
        let _ = fs::remove_file(&archive_clone);
        Ok(final_dir)
    })
    .await
    .map_err(|e| anyhow::anyhow!("Runtime extraction task panicked: {e}"))??;

    on_progress(DownloadUpdate {
        stage: "extracting".into(),
        percent: 18.0,
        downloaded_mb: expected_mb,
        total_mb: expected_mb,
    });

    Ok(extracted_dir)
}

pub async fn download_model_and_runtime<F>(
    model_id: &str,
    on_progress: F,
) -> anyhow::Result<PathBuf>
where
    F: Fn(DownloadUpdate) + Send + Sync,
{
    let spec = catalog_specs()
        .into_iter()
        .find(|m| m.id == model_id)
        .ok_or_else(|| anyhow::anyhow!("Unknown model id: {model_id}"))?;

    let need_runtime = find_existing_native_lib().is_none();
    if need_runtime {
        download_runtime_if_needed(&on_progress).await?;
    }

    let dest = models_dir().join(&spec.filename);
    if is_valid_gguf_file(&dest) {
        on_progress(DownloadUpdate {
            stage: "loading".into(),
            percent: 96.0,
            downloaded_mb: spec.size_mb as f64,
            total_mb: spec.size_mb as f64,
        });
        return Ok(dest);
    }

    // Remove any stale/corrupt file at `dest` before downloading fresh
    if dest.exists() {
        let _ = fs::remove_file(&dest);
    }

    let part_path = models_dir().join(format!("{}.part", spec.filename));
    let expected_bytes = (spec.size_mb as u64) * 1_048_576;
    let base_offset: f64 = if need_runtime { 18.0 } else { 0.0 };
    let span: f64 = 95.0 - base_offset;

    on_progress(DownloadUpdate {
        stage: "model".into(),
        percent: base_offset.max(1.0),
        downloaded_mb: fs::metadata(&part_path)
            .map(|m| m.len() as f64 / 1_048_576.0)
            .unwrap_or(0.0),
        total_mb: spec.size_mb as f64,
    });

    download_file_resilient(&spec.url, &part_path, expected_bytes, |pct, dl_b, tot_b| {
        let mapped = (base_offset + (pct / 100.0) * span).clamp(1.0, 95.0);
        on_progress(DownloadUpdate {
            stage: "model".into(),
            percent: mapped,
            downloaded_mb: dl_b as f64 / 1_048_576.0,
            total_mb: tot_b.max(expected_bytes) as f64 / 1_048_576.0,
        });
    })
    .await?;

    if !is_valid_gguf_file(&part_path) {
        let _ = fs::remove_file(&part_path);
        return Err(anyhow::anyhow!(
            "Downloaded model file failed GGUF integrity check (corrupted download or blocked network response). Please retry."
        ));
    }

    rename_with_retry(&part_path, &dest)?;

    on_progress(DownloadUpdate {
        stage: "loading".into(),
        percent: 96.0,
        downloaded_mb: spec.size_mb as f64,
        total_mb: spec.size_mb as f64,
    });
    Ok(dest)
}

pub fn rename_with_retry(src: &Path, dst: &Path) -> anyhow::Result<()> {
    let mut last_err: Option<std::io::Error> = None;
    for attempt in 0..6 {
        if dst.exists() {
            let _ = if dst.is_dir() {
                fs::remove_dir_all(dst)
            } else {
                fs::remove_file(dst)
            };
        }
        match fs::rename(src, dst) {
            Ok(()) => return Ok(()),
            Err(e) => {
                last_err = Some(e);
                std::thread::sleep(Duration::from_millis(140 * (attempt + 1) as u64));
            }
        }
    }
    Err(anyhow::anyhow!(
        "Failed to finalize {} -> {}: {}",
        src.display(),
        dst.display(),
        last_err
            .map(|e| e.to_string())
            .unwrap_or_else(|| "unknown error".into())
    ))
}

async fn download_file_resilient<F>(
    url: &str,
    dest: &Path,
    expected_bytes: u64,
    on_progress: F,
) -> anyhow::Result<()>
where
    F: Fn(f64, u64, u64),
{
    let client = reqwest::Client::builder()
        .user_agent("SawtFlow/1.9.2-beta (Windows; Tauri)")
        .connect_timeout(Duration::from_secs(DOWNLOAD_CONNECT_TIMEOUT_SECS))
        .redirect(reqwest::redirect::Policy::limited(12))
        .build()?;

    let mut last_err: Option<anyhow::Error> = None;

    for attempt in 1..=DOWNLOAD_MAX_ATTEMPTS {
        let existing_len = fs::metadata(dest).map(|m| m.len()).unwrap_or(0);
        match download_once(&client, url, dest, existing_len, expected_bytes, &on_progress).await {
            Ok(()) => return Ok(()),
            Err(err) => {
                last_err = Some(err);
                if attempt < DOWNLOAD_MAX_ATTEMPTS {
                    let backoff = Duration::from_secs(1u64 << (attempt - 1));
                    tokio::time::sleep(backoff).await;
                }
            }
        }
    }

    Err(last_err.unwrap_or_else(|| anyhow::anyhow!("Download failed after retries")))
}

async fn download_once<F>(
    client: &reqwest::Client,
    url: &str,
    dest: &Path,
    existing_len: u64,
    expected_bytes: u64,
    on_progress: &F,
) -> anyhow::Result<()>
where
    F: Fn(f64, u64, u64),
{
    let mut req = client.get(url);
    if existing_len > 0 {
        req = req.header(reqwest::header::RANGE, format!("bytes={existing_len}-"));
    }

    let resp = req
        .send()
        .await
        .map_err(|e| anyhow::anyhow!("Network connection failed while contacting server: {e}"))?;

    let status = resp.status();
    if status == reqwest::StatusCode::RANGE_NOT_SATISFIABLE && existing_len > 0 {
        // Server says our .part file is already >= total length — verify or restart clean
        let _ = fs::remove_file(dest);
        return Err(anyhow::anyhow!("Restarting partial download from byte 0"));
    }
    if !status.is_success() {
        return Err(anyhow::anyhow!(
            "Download server returned HTTP {} ({})",
            status.as_u16(),
            status.canonical_reason().unwrap_or("Error")
        ));
    }

    let resuming = status == reqwest::StatusCode::PARTIAL_CONTENT && existing_len > 0;
    let remaining_len = resp.content_length().unwrap_or(0);
    let total = if resuming {
        if remaining_len > 0 {
            existing_len + remaining_len
        } else {
            expected_bytes
        }
    } else if remaining_len > 0 {
        remaining_len
    } else {
        expected_bytes
    };

    let mut file = if resuming {
        OpenOptions::new().create(true).append(true).open(dest)?
    } else {
        File::create(dest)?
    };

    let mut downloaded: u64 = if resuming { existing_len } else { 0 };
    let mut stream = resp.bytes_stream();
    let mut last_reported_pct = -1.0_f64;
    let mut last_emit_at = Instant::now() - Duration::from_secs(1);

    loop {
        let next_chunk = tokio::time::timeout(
            Duration::from_secs(DOWNLOAD_CHUNK_TIMEOUT_SECS),
            stream.next(),
        )
        .await
        .map_err(|_| {
            anyhow::anyhow!("Download timed out waiting for data from server — retrying…")
        })?;

        let Some(chunk_res) = next_chunk else {
            break;
        };
        let bytes = chunk_res.map_err(|e| anyhow::anyhow!("Download stream interrupted: {e}"))?;
        file.write_all(&bytes)?;
        downloaded += bytes.len() as u64;

        let effective_total = total.max(downloaded).max(1);
        let pct = ((downloaded as f64 / effective_total as f64) * 100.0).min(100.0);
        if pct - last_reported_pct >= 0.5 || last_emit_at.elapsed() >= Duration::from_millis(250) {
            last_reported_pct = pct;
            last_emit_at = Instant::now();
            on_progress(pct, downloaded, effective_total);
        }
    }

    file.flush()?;
    file.sync_all()?;

    if remaining_len > 0 {
        let expected_final = if resuming {
            existing_len + remaining_len
        } else {
            remaining_len
        };
        if downloaded < expected_final {
            return Err(anyhow::anyhow!(
                "Incomplete download ({downloaded} / {expected_final} bytes) — retrying…"
            ));
        }
    }

    on_progress(100.0, downloaded, total.max(downloaded));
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

    #[test]
    fn gguf_magic_validation_rejects_html_and_accepts_gguf_header() {
        let tmp = std::env::temp_dir().join(format!("sawt_gguf_test_{}", uuid::Uuid::new_v4()));
        fs::create_dir_all(&tmp).unwrap();

        let bad_html = tmp.join("bad.gguf");
        fs::write(&bad_html, b"<html><body>Blocked</body></html>").unwrap();
        assert!(!has_gguf_magic(&bad_html));
        assert!(!is_valid_gguf_file(&bad_html));

        let good_hdr = tmp.join("hdr.gguf");
        fs::write(&good_hdr, b"GGUF\x03\x00\x00\x00").unwrap();
        assert!(has_gguf_magic(&good_hdr));
        // Still below MIN_VALID_MODEL_BYTES so full validation rejects truncated GGUF
        assert!(!is_valid_gguf_file(&good_hdr));

        let _ = fs::remove_dir_all(&tmp);
    }

    #[test]
    fn rename_with_retry_replaces_existing_destination() {
        let tmp = std::env::temp_dir().join(format!("sawt_rename_test_{}", uuid::Uuid::new_v4()));
        fs::create_dir_all(&tmp).unwrap();

        let src = tmp.join("model.gguf.part");
        let dst = tmp.join("model.gguf");
        fs::write(&dst, b"old-corrupt-content").unwrap();
        fs::write(&src, b"GGUF-fresh-bytes").unwrap();

        rename_with_retry(&src, &dst).expect("rename should replace existing file");
        assert!(!src.exists());
        assert_eq!(fs::read(&dst).unwrap(), b"GGUF-fresh-bytes");

        let _ = fs::remove_dir_all(&tmp);
    }

    #[tokio::test]
    #[ignore = "Live network + native DLL smoke test run in CI on windows-latest"]
    async fn live_runtime_download_and_load_smoke_test() {
        let dir = download_runtime_if_needed(&|u| {
            eprintln!("[smoke] {} {:.1}% ({:.1}/{:.1} MB)", u.stage, u.percent, u.downloaded_mb, u.total_mb);
        })
        .await
        .expect("runtime download and extraction must succeed");
        assert!(is_complete_runtime_dir(&dir), "extracted runtime dir must be complete");

        let mut eng = NativeEngine::new();
        eng.ensure_runtime_loaded()
            .expect("native transcribe runtime + ggml deps + backends must load cleanly");
        assert!(eng.is_runtime_ready());
    }
}

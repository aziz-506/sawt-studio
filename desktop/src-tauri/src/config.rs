use serde::{Deserialize, Serialize};
use std::fs;
use std::path::PathBuf;

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct AppConfig {
    /// Primary dictation shortcut: "Ctrl+Win", "Ctrl+Space", or "Alt+Space"
    pub hotkey: String,
    /// "toggle" (press 2 keys to start, press again to stop & paste) or "hold"
    pub trigger_mode: String,
    /// Recovery shortcut to re-paste last dictation if focus was missed
    pub repaste_hotkey: String,
    /// Active GGUF model id: "nano-q4", "nano-q8", "full-q4", "full-q8"
    pub active_model: String,
    /// "auto", "ar", "en", ...
    pub language: String,
    /// "clean" (Wispr-like clean dictation) or "verbatim"
    pub style: String,
    /// Automatically paste transcribed text into active focused window
    pub auto_paste: bool,
    /// Restore user's original clipboard after auto-pasting
    pub restore_clipboard: bool,
    /// Save recorded 16kHz WAV audio in local recovery vault for re-transcribing
    pub save_audio_backup: bool,
    /// UI language: "ar" or "en"
    pub ui_lang: String,
    /// Theme: "light" or "dark"
    pub theme: String,
}

impl Default for AppConfig {
    fn default() -> Self {
        #[cfg(target_os = "windows")]
        let default_hotkey = "Ctrl+Win".to_string();
        #[cfg(not(target_os = "windows"))]
        let default_hotkey = "Ctrl+Space".to_string();

        Self {
            hotkey: default_hotkey,
            trigger_mode: "toggle".to_string(),
            repaste_hotkey: "Ctrl+Shift+V".to_string(),
            active_model: "nano-q4".to_string(),
            language: "auto".to_string(),
            style: "clean".to_string(),
            auto_paste: true,
            restore_clipboard: true,
            save_audio_backup: true,
            ui_lang: "ar".to_string(),
            theme: "light".to_string(),
        }
    }
}

pub fn app_data_dir() -> PathBuf {
    let base = dirs::data_local_dir().unwrap_or_else(|| PathBuf::from("."));
    let dir = base.join("SawtFlow");
    let _ = fs::create_dir_all(&dir);
    dir
}

pub fn config_path() -> PathBuf {
    app_data_dir().join("config.json")
}

pub fn load_config() -> AppConfig {
    let path = config_path();
    if let Ok(raw) = fs::read_to_string(&path) {
        if let Ok(cfg) = serde_json::from_str::<AppConfig>(&raw) {
            return cfg;
        }
    }
    let cfg = AppConfig::default();
    let _ = save_config(&cfg);
    cfg
}

pub fn save_config(cfg: &AppConfig) -> anyhow::Result<()> {
    let path = config_path();
    if let Some(parent) = path.parent() {
        fs::create_dir_all(parent)?;
    }
    let json = serde_json::to_string_pretty(cfg)?;
    fs::write(path, json)?;
    Ok(())
}

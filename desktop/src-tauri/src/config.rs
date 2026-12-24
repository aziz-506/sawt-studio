use serde::{Deserialize, Serialize};
use std::fs;
use std::path::PathBuf;

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct DictionaryEntry {
    pub id: String,
    pub spoken: String,
    pub replacement: String,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct VoiceSnippet {
    pub id: String,
    pub trigger: String,
    pub expansion: String,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(default)]
#[serde(rename_all = "camelCase")]
pub struct AppConfig {
    /// Primary dictation shortcut: "Ctrl+Win", "Ctrl+Space", "Alt+Space", or "Ctrl+Shift+Space"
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
    /// Theme: "light", "dark", or "system"
    pub theme: String,

    // --- Contract B (v1.6.0) Overlay Optics, Drag, Snooze, Privacy & Vocabulary ---
    /// Liquid Glass Gaussian blur strength (0..=100, default 55)
    pub pill_blur: u8,
    /// Liquid Glass opacity / tint veil (15..=95, default 62)
    pub pill_opacity: u8,
    /// Liquid Glass bezel refraction & dispersion intensity (0..=100, default 65)
    pub pill_refraction: u8,
    /// Flow Bar scale stop: "compact" | "normal" | "large"
    pub pill_scale: String,
    /// Flow Bar visual material preset: "auto" | "clear" | "obsidian" | "vermilion"
    pub pill_style: String,
    /// Saved resting overlay anchor X in physical screen pixels (None = bottom-center)
    pub pill_x: Option<i32>,
    /// Saved resting overlay anchor Y in physical screen pixels (None = bottom-center)
    pub pill_y: Option<i32>,
    /// Keep compact resting micro-bar visible when idle (true by default)
    pub show_flow_bar_always: bool,
    /// Default sleep / snooze duration in minutes (default 15)
    pub snooze_duration_min: u32,
    /// Epoch timestamp in milliseconds until which overlay stays snoozed (0 = awake)
    pub snooze_until_ms: u64,
    /// Exclude floating Flow Bar from screen recordings & screen shares
    pub hide_in_screen_capture: bool,
    /// Subtle Web Audio feedback chimes on dictation start/insert/cancel/snooze
    pub sound_enabled: bool,
    /// Offline custom spelling & terminology replacements
    pub dictionary: Vec<DictionaryEntry>,
    /// Offline spoken trigger -> expanded phrase/template snippets
    pub snippets: Vec<VoiceSnippet>,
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
            theme: "dark".to_string(),
            pill_blur: 55,
            pill_opacity: 62,
            pill_refraction: 65,
            pill_scale: "normal".to_string(),
            pill_style: "auto".to_string(),
            pill_x: None,
            pill_y: None,
            show_flow_bar_always: true,
            snooze_duration_min: 15,
            snooze_until_ms: 0,
            hide_in_screen_capture: false,
            sound_enabled: true,
            dictionary: Vec::new(),
            snippets: Vec::new(),
        }
    }
}

impl AppConfig {
    /// Clamp optical slider ranges and validate enum string fields so neither
    /// hand-edited `config.json` files nor IPC calls can persist out-of-range values.
    pub fn sanitize(&mut self) {
        self.pill_blur = self.pill_blur.min(100);
        self.pill_opacity = self.pill_opacity.clamp(15, 95);
        self.pill_refraction = self.pill_refraction.min(100);

        if !matches!(self.pill_scale.as_str(), "compact" | "normal" | "large") {
            self.pill_scale = "normal".to_string();
        }
        if !matches!(
            self.pill_style.as_str(),
            "auto" | "clear" | "obsidian" | "vermilion"
        ) {
            self.pill_style = "auto".to_string();
        }
        if !matches!(self.theme.as_str(), "light" | "dark" | "system") {
            self.theme = "dark".to_string();
        }
        if !matches!(self.trigger_mode.as_str(), "toggle" | "hold") {
            self.trigger_mode = "toggle".to_string();
        }
        if !matches!(self.style.as_str(), "clean" | "verbatim") {
            self.style = "clean".to_string();
        }
        if !matches!(self.ui_lang.as_str(), "ar" | "en") {
            self.ui_lang = "ar".to_string();
        }
        self.snooze_duration_min = if self.snooze_duration_min == 0 {
            15
        } else {
            self.snooze_duration_min.clamp(1, 1440)
        };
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
        if let Ok(mut cfg) = serde_json::from_str::<AppConfig>(&raw) {
            cfg.sanitize();
            return cfg;
        }
    }
    let mut cfg = AppConfig::default();
    cfg.sanitize();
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

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn deserialize_legacy_v150_config_preserves_fields_and_fills_defaults() {
        let legacy_json = r#"{
          "hotkey": "Alt+Space",
          "triggerMode": "hold",
          "repasteHotkey": "Ctrl+Shift+V",
          "activeModel": "full-q4",
          "language": "ar",
          "style": "verbatim",
          "autoPaste": false,
          "restoreClipboard": false,
          "saveAudioBackup": true,
          "uiLang": "en",
          "theme": "light"
        }"#;

        let mut cfg: AppConfig =
            serde_json::from_str(legacy_json).expect("legacy v1.5.0 JSON should deserialize");
        cfg.sanitize();

        // Legacy v1.5.0 fields preserved verbatim
        assert_eq!(cfg.hotkey, "Alt+Space");
        assert_eq!(cfg.trigger_mode, "hold");
        assert_eq!(cfg.repaste_hotkey, "Ctrl+Shift+V");
        assert_eq!(cfg.active_model, "full-q4");
        assert_eq!(cfg.language, "ar");
        assert_eq!(cfg.style, "verbatim");
        assert!(!cfg.auto_paste);
        assert!(!cfg.restore_clipboard);
        assert!(cfg.save_audio_backup);
        assert_eq!(cfg.ui_lang, "en");
        assert_eq!(cfg.theme, "light");

        // New v1.6.0 Contract B defaults filled automatically
        assert_eq!(cfg.pill_blur, 55);
        assert_eq!(cfg.pill_opacity, 62);
        assert_eq!(cfg.pill_refraction, 65);
        assert_eq!(cfg.pill_scale, "normal");
        assert_eq!(cfg.pill_style, "auto");
        assert_eq!(cfg.pill_x, None);
        assert_eq!(cfg.pill_y, None);
        assert!(cfg.show_flow_bar_always);
        assert_eq!(cfg.snooze_duration_min, 15);
        assert_eq!(cfg.snooze_until_ms, 0);
        assert!(!cfg.hide_in_screen_capture);
        assert!(cfg.sound_enabled);
        assert!(cfg.dictionary.is_empty());
        assert!(cfg.snippets.is_empty());
    }

    #[test]
    fn sanitize_clamps_optical_and_enum_bounds() {
        let mut cfg = AppConfig {
            pill_blur: 200,
            pill_opacity: 5,
            pill_refraction: 255,
            pill_scale: "giant".to_string(),
            pill_style: "neon".to_string(),
            theme: "sepia".to_string(),
            trigger_mode: "voice".to_string(),
            style: "poetic".to_string(),
            snooze_duration_min: 0,
            ..AppConfig::default()
        };
        cfg.sanitize();

        assert_eq!(cfg.pill_blur, 100);
        assert_eq!(cfg.pill_opacity, 15);
        assert_eq!(cfg.pill_refraction, 100);
        assert_eq!(cfg.pill_scale, "normal");
        assert_eq!(cfg.pill_style, "auto");
        assert_eq!(cfg.theme, "dark");
        assert_eq!(cfg.trigger_mode, "toggle");
        assert_eq!(cfg.style, "clean");
        assert_eq!(cfg.snooze_duration_min, 15);

        cfg.pill_opacity = 120;
        cfg.snooze_duration_min = 9999;
        cfg.sanitize();
        assert_eq!(cfg.pill_opacity, 95);
        assert_eq!(cfg.snooze_duration_min, 1440);
    }

    #[test]
    fn roundtrip_config_with_dictionary_and_snippets() {
        let cfg = AppConfig {
            theme: "system".to_string(),
            pill_blur: 72,
            pill_opacity: 48,
            pill_refraction: 80,
            pill_scale: "compact".to_string(),
            pill_style: "obsidian".to_string(),
            pill_x: Some(840),
            pill_y: Some(980),
            hide_in_screen_capture: true,
            dictionary: vec![
                DictionaryEntry {
                    id: "d1".to_string(),
                    spoken: "كوهير".to_string(),
                    replacement: "Cohere".to_string(),
                },
                DictionaryEntry {
                    id: "d2".to_string(),
                    spoken: "sawt".to_string(),
                    replacement: "Sawt Flow".to_string(),
                },
            ],
            snippets: vec![VoiceSnippet {
                id: "s1".to_string(),
                trigger: "إيميلي".to_string(),
                expansion: "aziz@sawtstudio.dev".to_string(),
            }],
            ..AppConfig::default()
        };

        let json = serde_json::to_string(&cfg).expect("serialize");
        assert!(json.contains("\"pillBlur\":72"));
        assert!(json.contains("\"pillOpacity\":48"));
        assert!(json.contains("\"pillRefraction\":80"));
        assert!(json.contains("\"showFlowBarAlways\":true"));
        assert!(json.contains("\"hideInScreenCapture\":true"));
        assert!(json.contains("\"snoozeDurationMin\":15"));

        let parsed: AppConfig = serde_json::from_str(&json).expect("deserialize");
        assert_eq!(parsed, cfg);
    }
}

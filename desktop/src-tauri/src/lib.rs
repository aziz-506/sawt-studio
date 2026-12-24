pub mod audio;
pub mod config;
pub mod engine;
pub mod hotkey;
pub mod paste;
pub mod vault;

use audio::AudioCapture;
use config::{load_config, save_config, AppConfig};
use engine::{download_model_and_runtime, ModelItem, NativeEngine};
use hotkey::{register_shortcuts, start_windows_ctrl_win_hook, HotkeyAction, HotkeyFlags};
use parking_lot::Mutex;
use serde::Serialize;
use std::sync::atomic::{AtomicBool, Ordering};
use std::sync::Arc;
use tauri::menu::{Menu, MenuItem};
use tauri::tray::{MouseButton, MouseButtonState, TrayIconBuilder, TrayIconEvent};
use tauri::{AppHandle, Emitter, Manager, PhysicalPosition, State};
use vault::{DictationEntry, DictationVault};

#[derive(Debug, Clone, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct PillPayload {
    /// "idle" | "recording" | "transcribing" | "done" | "error"
    pub status: String,
    pub level: f32,
    pub elapsed_sec: f64,
    pub text: String,
    pub error: Option<String>,
    pub entry_id: Option<String>,
    pub ui_lang: String,
    pub theme: String,
    pub hotkey: String,
}

#[derive(Debug, Clone, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct DownloadProgressPayload {
    pub model_id: String,
    pub stage: String,
    pub percent: f64,
}

#[derive(Debug, Clone, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct AppSnapshot {
    pub config: AppConfig,
    pub models: Vec<ModelItem>,
    pub runtime_ready: bool,
    pub loaded_model: Option<String>,
    pub is_recording: bool,
    pub is_transcribing: bool,
    pub history: Vec<DictationEntry>,
}

pub struct AppState {
    pub config: Mutex<AppConfig>,
    pub engine: Mutex<NativeEngine>,
    pub audio: AudioCapture,
    pub vault: Mutex<DictationVault>,
    pub is_transcribing: AtomicBool,
    pub hotkey_flags: Arc<HotkeyFlags>,
}

impl AppState {
    pub fn snapshot(&self) -> AppSnapshot {
        let cfg = self.config.lock().clone();
        let eng = self.engine.lock();
        let models = eng.list_models();
        let runtime_ready = eng.is_runtime_ready();
        let loaded_model = eng.loaded_model_id();
        drop(eng);
        let history = self.vault.lock().list();

        AppSnapshot {
            config: cfg,
            models,
            runtime_ready,
            loaded_model,
            is_recording: self.audio.is_recording(),
            is_transcribing: self.is_transcribing.load(Ordering::SeqCst),
            history,
        }
    }
}

fn position_and_show_overlay(app: &AppHandle) {
    if let Some(overlay) = app.get_webview_window("overlay") {
        if let Ok(Some(monitor)) = overlay.primary_monitor() {
            let size = monitor.size();
            let scale = monitor.scale_factor();
            let pill_w = (480.0 * scale) as i32;
            let pill_h = (116.0 * scale) as i32;
            let margin_bottom = (54.0 * scale) as i32;
            let x = ((size.width as i32) - pill_w) / 2;
            let y = (size.height as i32) - pill_h - margin_bottom;
            let _ = overlay.set_position(PhysicalPosition::new(x, y));
        }
        let _ = overlay.show();
    }
}

fn emit_pill(app: &AppHandle, payload: PillPayload) {
    let _ = app.emit("sawt://pill", payload);
}

fn emit_state(app: &AppHandle) {
    let state = app.state::<Arc<AppState>>();
    let _ = app.emit("sawt://state", state.snapshot());
}

fn begin_recording(app: &AppHandle) {
    let state = app.state::<Arc<AppState>>();
    if state.audio.is_recording() || state.is_transcribing.load(Ordering::SeqCst) {
        return;
    }

    let cfg = state.config.lock().clone();
    // Ensure active model is downloaded before starting dictation
    let model_ready = state
        .engine
        .lock()
        .list_models()
        .into_iter()
        .any(|m| m.id == cfg.active_model && m.downloaded);

    if !model_ready {
        position_and_show_overlay(app);
        emit_pill(
            app,
            PillPayload {
                status: "error".into(),
                level: 0.0,
                elapsed_sec: 0.0,
                text: String::new(),
                error: Some(if cfg.ui_lang == "ar" {
                    "حمّل النموذج أولاً من شاشة النماذج".into()
                } else {
                    "Download a model first in the Models tab".into()
                }),
                entry_id: None,
                ui_lang: cfg.ui_lang,
                theme: cfg.theme,
                hotkey: cfg.hotkey,
            },
        );
        if let Some(main_win) = app.get_webview_window("main") {
            let _ = main_win.show();
            let _ = main_win.set_focus();
        }
        return;
    }

    position_and_show_overlay(app);
    emit_pill(
        app,
        PillPayload {
            status: "recording".into(),
            level: 0.08,
            elapsed_sec: 0.0,
            text: String::new(),
            error: None,
            entry_id: None,
            ui_lang: cfg.ui_lang.clone(),
            theme: cfg.theme.clone(),
            hotkey: cfg.hotkey.clone(),
        },
    );

    let app_lvl = app.clone();
    let ui_lang = cfg.ui_lang.clone();
    let theme = cfg.theme.clone();
    let hotkey = cfg.hotkey.clone();
    if let Err(err) = state.audio.start(move |level, elapsed| {
        emit_pill(
            &app_lvl,
            PillPayload {
                status: "recording".into(),
                level,
                elapsed_sec: elapsed,
                text: String::new(),
                error: None,
                entry_id: None,
                ui_lang: ui_lang.clone(),
                theme: theme.clone(),
                hotkey: hotkey.clone(),
            },
        );
    }) {
        emit_pill(
            app,
            PillPayload {
                status: "error".into(),
                level: 0.0,
                elapsed_sec: 0.0,
                text: String::new(),
                error: Some(err.to_string()),
                entry_id: None,
                ui_lang: cfg.ui_lang,
                theme: cfg.theme,
                hotkey: cfg.hotkey,
            },
        );
        return;
    }
    emit_state(app);
}

fn finish_recording_and_paste(app: &AppHandle) {
    let state = app.state::<Arc<AppState>>();
    if !state.audio.is_recording() {
        return;
    }
    let (pcm_16k, duration_sec) = state.audio.stop();
    let cfg = state.config.lock().clone();

    if pcm_16k.len() < 3200 {
        if let Some(overlay) = app.get_webview_window("overlay") {
            let _ = overlay.hide();
        }
        emit_state(app);
        return;
    }

    state.is_transcribing.store(true, Ordering::SeqCst);
    emit_pill(
        app,
        PillPayload {
            status: "transcribing".into(),
            level: 0.0,
            elapsed_sec: duration_sec,
            text: String::new(),
            error: None,
            entry_id: None,
            ui_lang: cfg.ui_lang.clone(),
            theme: cfg.theme.clone(),
            hotkey: cfg.hotkey.clone(),
        },
    );
    emit_state(app);

    let app_bg = app.clone();
    let state_bg = state.inner().clone();
    std::thread::spawn(move || {
        // Save audio backup FIRST so nothing can ever be lost
        let audio_path = if cfg.save_audio_backup {
            state_bg.vault.lock().save_wav_16k(&pcm_16k).ok()
        } else {
            None
        };

        let result = state_bg
            .engine
            .lock()
            .transcribe_pcm(&pcm_16k, &cfg.active_model, &cfg.language, &cfg.style);

        state_bg.is_transcribing.store(false, Ordering::SeqCst);

        match result {
            Ok(out) if !out.text.is_empty() => {
                // Always save into Safety Vault BEFORE attempting paste!
                let mut pasted = false;
                if cfg.auto_paste {
                    pasted = paste::paste_into_active_window(&out.text, cfg.restore_clipboard).is_ok();
                    if !pasted {
                        let _ = paste::copy_to_clipboard(&out.text);
                    }
                } else {
                    let _ = paste::copy_to_clipboard(&out.text);
                }

                let entry = state_bg.vault.lock().add_entry(
                    out.text.clone(),
                    duration_sec,
                    out.elapsed_sec,
                    out.model_id,
                    cfg.language.clone(),
                    cfg.style.clone(),
                    pasted,
                    audio_path,
                    out.words,
                );

                emit_pill(
                    &app_bg,
                    PillPayload {
                        status: "done".into(),
                        level: 0.0,
                        elapsed_sec: out.elapsed_sec,
                        text: entry.text.clone(),
                        error: None,
                        entry_id: Some(entry.id.clone()),
                        ui_lang: cfg.ui_lang,
                        theme: cfg.theme,
                        hotkey: cfg.hotkey,
                    },
                );
                emit_state(&app_bg);
            }
            Ok(_) => {
                if let Some(overlay) = app_bg.get_webview_window("overlay") {
                    let _ = overlay.hide();
                }
                emit_state(&app_bg);
            }
            Err(err) => {
                emit_pill(
                    &app_bg,
                    PillPayload {
                        status: "error".into(),
                        level: 0.0,
                        elapsed_sec: 0.0,
                        text: String::new(),
                        error: Some(err.to_string()),
                        entry_id: None,
                        ui_lang: cfg.ui_lang,
                        theme: cfg.theme,
                        hotkey: cfg.hotkey,
                    },
                );
                emit_state(&app_bg);
            }
        }
    });
}

fn handle_hotkey_action(app: &AppHandle, action: HotkeyAction) {
    let state = app.state::<Arc<AppState>>();
    match action {
        HotkeyAction::ToggleDictation => {
            if state.audio.is_recording() {
                finish_recording_and_paste(app);
            } else {
                begin_recording(app);
            }
        }
        HotkeyAction::HoldStart => begin_recording(app),
        HotkeyAction::HoldStop => finish_recording_and_paste(app),
        HotkeyAction::RePasteLast => {
            if let Some(latest) = state.vault.lock().latest() {
                let restore = state.config.lock().restore_clipboard;
                let _ = paste::paste_into_active_window(&latest.text, restore);
            }
        }
        HotkeyAction::UndoLast => {
            let _ = paste::undo_in_active_window();
        }
    }
}

// =========================================================================
// Tauri IPC Commands
// =========================================================================

#[tauri::command]
fn get_state(state: State<'_, Arc<AppState>>) -> AppSnapshot {
    state.snapshot()
}

#[tauri::command]
fn update_config(
    app: AppHandle,
    state: State<'_, Arc<AppState>>,
    next: AppConfig,
) -> Result<AppSnapshot, String> {
    save_config(&next).map_err(|e| e.to_string())?;
    let hotkey_str = next.hotkey.clone();
    let trigger_mode = next.trigger_mode.clone();
    *state.config.lock() = next;

    let app_hk = app.clone();
    let _ = register_shortcuts(
        &app,
        &hotkey_str,
        &trigger_mode,
        state.hotkey_flags.clone(),
        move |action| handle_hotkey_action(&app_hk, action),
    );
    emit_state(&app);
    Ok(state.snapshot())
}

#[tauri::command]
async fn download_model(
    app: AppHandle,
    state: State<'_, Arc<AppState>>,
    model_id: String,
) -> Result<AppSnapshot, String> {
    let app_prog = app.clone();
    let mid_prog = model_id.clone();
    download_model_and_runtime(&model_id, move |percent, stage| {
        let _ = app_prog.emit(
            "sawt://download-progress",
            DownloadProgressPayload {
                model_id: mid_prog.clone(),
                stage,
                percent,
            },
        );
    })
    .await
    .map_err(|e| e.to_string())?;

    // Activate & preload right away so the user can dictate immediately!
    {
        let mut cfg = state.config.lock();
        cfg.active_model = model_id.clone();
        let _ = save_config(&cfg);
    }
    let state_bg = state.inner().clone();
    let mid_load = model_id.clone();
    tokio::task::spawn_blocking(move || state_bg.engine.lock().load_model(&mid_load))
        .await
        .map_err(|e| e.to_string())?
        .map_err(|e| e.to_string())?;

    emit_state(&app);
    Ok(state.snapshot())
}

#[tauri::command]
async fn load_model(
    app: AppHandle,
    state: State<'_, Arc<AppState>>,
    model_id: String,
) -> Result<AppSnapshot, String> {
    {
        let mut cfg = state.config.lock();
        cfg.active_model = model_id.clone();
        let _ = save_config(&cfg);
    }
    let state_bg = state.inner().clone();
    tokio::task::spawn_blocking(move || state_bg.engine.lock().load_model(&model_id))
        .await
        .map_err(|e| e.to_string())?
        .map_err(|e| e.to_string())?;
    emit_state(&app);
    Ok(state.snapshot())
}

#[tauri::command]
fn delete_model(
    app: AppHandle,
    state: State<'_, Arc<AppState>>,
    model_id: String,
) -> Result<AppSnapshot, String> {
    {
        let mut eng = state.engine.lock();
        if eng.loaded_model_id().as_deref() == Some(model_id.as_str()) {
            eng.unload_session();
        }
    }
    if let Some(path) = engine::model_file_path(&model_id) {
        if path.is_file() {
            std::fs::remove_file(path).map_err(|e| e.to_string())?;
        }
    }
    emit_state(&app);
    Ok(state.snapshot())
}

#[tauri::command]
fn toggle_dictation(app: AppHandle) {
    handle_hotkey_action(&app, HotkeyAction::ToggleDictation);
}

#[tauri::command]
fn cancel_dictation(app: AppHandle, state: State<'_, Arc<AppState>>) {
    state.audio.cancel();
    if let Some(overlay) = app.get_webview_window("overlay") {
        let _ = overlay.hide();
    }
    emit_state(&app);
}

#[tauri::command]
fn hide_overlay(app: AppHandle) {
    if let Some(overlay) = app.get_webview_window("overlay") {
        let _ = overlay.hide();
    }
}

#[tauri::command]
fn show_overlay_preview(app: AppHandle, state: State<'_, Arc<AppState>>) {
    let cfg = state.config.lock().clone();
    let sample_text = state
        .vault
        .lock()
        .latest()
        .map(|e| e.text)
        .unwrap_or_else(|| {
            "كان في الصالات اللي موجودة وجايبين معاهم أعتقد United States Sports Academy".into()
        });
    position_and_show_overlay(&app);
    emit_pill(
        &app,
        PillPayload {
            status: "done".into(),
            level: 0.0,
            elapsed_sec: 1.17,
            text: sample_text,
            error: None,
            entry_id: None,
            ui_lang: cfg.ui_lang,
            theme: cfg.theme,
            hotkey: cfg.hotkey,
        },
    );
}

#[tauri::command]
fn copy_text(text: String) -> Result<(), String> {
    paste::copy_to_clipboard(&text).map_err(|e| e.to_string())
}

#[tauri::command]
fn repaste_text(state: State<'_, Arc<AppState>>, text: String) -> Result<(), String> {
    let restore = state.config.lock().restore_clipboard;
    paste::paste_into_active_window(&text, restore).map_err(|e| e.to_string())
}

#[tauri::command]
fn undo_last_paste(app: AppHandle) -> Result<(), String> {
    if let Some(overlay) = app.get_webview_window("overlay") {
        let _ = overlay.hide();
    }
    paste::undo_in_active_window().map_err(|e| e.to_string())
}

#[tauri::command]
async fn retranscribe_entry(
    app: AppHandle,
    state: State<'_, Arc<AppState>>,
    entry_id: String,
) -> Result<AppSnapshot, String> {
    let entry = state
        .vault
        .lock()
        .get(&entry_id)
        .ok_or_else(|| "Dictation entry not found".to_string())?;
    let audio_path = entry
        .audio_path
        .ok_or_else(|| "No saved WAV backup for this entry".to_string())?;
    let cfg = state.config.lock().clone();
    let state_bg = state.inner().clone();

    tokio::task::spawn_blocking(move || -> anyhow::Result<()> {
        let pcm = DictationVault::load_wav_16k(&audio_path)?;
        let out = state_bg
            .engine
            .lock()
            .transcribe_pcm(&pcm, &cfg.active_model, &cfg.language, &cfg.style)?;
        state_bg
            .vault
            .lock()
            .update_text(&entry_id, out.text, out.words, out.model_id, out.elapsed_sec);
        Ok(())
    })
    .await
    .map_err(|e| e.to_string())?
    .map_err(|e| e.to_string())?;

    emit_state(&app);
    Ok(state.snapshot())
}

#[tauri::command]
fn delete_entry(
    app: AppHandle,
    state: State<'_, Arc<AppState>>,
    entry_id: String,
) -> AppSnapshot {
    state.vault.lock().delete(&entry_id);
    emit_state(&app);
    state.snapshot()
}

pub fn run() {
    let cfg = load_config();
    let hotkey_flags = Arc::new(HotkeyFlags::default());
    let shared_state = Arc::new(AppState {
        config: Mutex::new(cfg.clone()),
        engine: Mutex::new(NativeEngine::new()),
        audio: AudioCapture::new(),
        vault: Mutex::new(DictationVault::open()),
        is_transcribing: AtomicBool::new(false),
        hotkey_flags: hotkey_flags.clone(),
    });

    tauri::Builder::default()
        .plugin(tauri_plugin_global_shortcut::Builder::new().build())
        .plugin(tauri_plugin_opener::init())
        .manage(shared_state.clone())
        .manage(hotkey_flags.clone())
        .setup(move |app| {
            let handle = app.handle().clone();

            // Register System Tray
            let show_i = MenuItem::with_id(app, "show", "فتح صَوت فلو / Open Sawt Flow", true, None::<&str>)?;
            let dict_i = MenuItem::with_id(app, "dictate", "بدء / إيقاف الإملاء (Ctrl+Win)", true, None::<&str>)?;
            let repaste_i = MenuItem::with_id(app, "repaste", "إعادة لصق آخر نص (Ctrl+Shift+V)", true, None::<&str>)?;
            let quit_i = MenuItem::with_id(app, "quit", "خروج / Quit", true, None::<&str>)?;
            let menu = Menu::with_items(app, &[&show_i, &dict_i, &repaste_i, &quit_i])?;

            let mut tray_builder = TrayIconBuilder::new()
                .menu(&menu)
                .tooltip("صَوت فلو — Sawt Flow (Ctrl+Win)")
                .on_menu_event(|app, event| match event.id.as_ref() {
                    "show" => {
                        if let Some(w) = app.get_webview_window("main") {
                            let _ = w.show();
                            let _ = w.set_focus();
                        }
                    }
                    "dictate" => handle_hotkey_action(app, HotkeyAction::ToggleDictation),
                    "repaste" => handle_hotkey_action(app, HotkeyAction::RePasteLast),
                    "quit" => app.exit(0),
                    _ => {}
                })
                .on_tray_icon_event(|tray, event| {
                    if let TrayIconEvent::Click {
                        button: MouseButton::Left,
                        button_state: MouseButtonState::Up,
                        ..
                    } = event
                    {
                        if let Some(w) = tray.app_handle().get_webview_window("main") {
                            let _ = w.show();
                            let _ = w.set_focus();
                        }
                    }
                });

            if let Some(icon) = app.default_window_icon() {
                tray_builder = tray_builder.icon(icon.clone());
            }
            let _ = tray_builder.build(app);

            // Install Windows Ctrl+Win low-level hook + cross-platform global shortcuts
            let h_win = handle.clone();
            start_windows_ctrl_win_hook(hotkey_flags.clone(), move |action| {
                handle_hotkey_action(&h_win, action);
            });

            let h_gs = handle.clone();
            let _ = register_shortcuts(
                &handle,
                &cfg.hotkey,
                &cfg.trigger_mode,
                hotkey_flags.clone(),
                move |action| handle_hotkey_action(&h_gs, action),
            );

            // Preload already-downloaded active model silently in background
            let state_preload = shared_state.clone();
            let active_model = cfg.active_model.clone();
            let h_pre = handle.clone();
            std::thread::spawn(move || {
                if state_preload.engine.lock().load_model(&active_model).is_ok() {
                    emit_state(&h_pre);
                }
            });

            Ok(())
        })
        .invoke_handler(tauri::generate_handler![
            get_state,
            update_config,
            download_model,
            load_model,
            delete_model,
            toggle_dictation,
            cancel_dictation,
            hide_overlay,
            show_overlay_preview,
            copy_text,
            repaste_text,
            undo_last_paste,
            retranscribe_entry,
            delete_entry,
        ])
        .run(tauri::generate_context!())
        .expect("error while running Sawt Flow desktop application");
}

pub mod audio;
pub mod config;
pub mod engine;
pub mod hotkey;
pub mod paste;
pub mod postprocess;
pub mod vault;

use audio::AudioCapture;
use config::{load_config, save_config, AppConfig};
use engine::{download_model_and_runtime, ModelItem, NativeEngine};
use hotkey::{register_shortcuts, start_windows_ctrl_win_hook, HotkeyAction, HotkeyFlags};
use parking_lot::Mutex;
use serde::Serialize;
use std::sync::atomic::{AtomicBool, AtomicU64, Ordering};
use std::sync::Arc;
use std::time::{Duration, SystemTime, UNIX_EPOCH};
use tauri::menu::{Menu, MenuItem};
use tauri::tray::{MouseButton, MouseButtonState, TrayIconBuilder, TrayIconEvent};
use tauri::{AppHandle, Emitter, LogicalSize, Manager, PhysicalPosition, State, WindowEvent};
use vault::{DictationEntry, DictationVault};

#[derive(Debug, Clone, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct PillPayload {
    /// "idle" | "recording" | "transcribing" | "done" | "error" | "snoozed"
    pub status: String,
    pub level: f32,
    pub elapsed_sec: f64,
    pub text: String,
    pub error: Option<String>,
    pub entry_id: Option<String>,
    pub ui_lang: String,
    pub theme: String,
    pub hotkey: String,
    pub pill_blur: u8,
    pub pill_opacity: u8,
    pub pill_refraction: u8,
    pub pill_scale: String,
    pub pill_style: String,
    pub sound_enabled: bool,
    pub show_flow_bar_always: bool,
    pub snooze_until_ms: u64,
}

impl PillPayload {
    pub fn from_config(cfg: &AppConfig, status: impl Into<String>) -> Self {
        Self {
            status: status.into(),
            level: 0.0,
            elapsed_sec: 0.0,
            text: String::new(),
            error: None,
            entry_id: None,
            ui_lang: cfg.ui_lang.clone(),
            theme: cfg.theme.clone(),
            hotkey: cfg.hotkey.clone(),
            pill_blur: cfg.pill_blur,
            pill_opacity: cfg.pill_opacity,
            pill_refraction: cfg.pill_refraction,
            pill_scale: cfg.pill_scale.clone(),
            pill_style: cfg.pill_style.clone(),
            sound_enabled: cfg.sound_enabled,
            show_flow_bar_always: cfg.show_flow_bar_always,
            snooze_until_ms: cfg.snooze_until_ms,
        }
    }
}

#[derive(Debug, Clone, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct DownloadProgressPayload {
    pub model_id: String,
    pub stage: String,
    pub percent: f64,
    pub downloaded_mb: f64,
    pub total_mb: f64,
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
    pub is_downloading: AtomicBool,
    pub hotkey_flags: Arc<HotkeyFlags>,
    pub is_quitting: AtomicBool,
    pub snooze_gen: AtomicU64,
    pub snooze_menu_item: Mutex<Option<MenuItem<tauri::Wry>>>,
    pub overlay_mode: Mutex<String>,
    pub programmatic_overlay_move: AtomicBool,
    pub last_programmatic_pos: Mutex<Option<(i32, i32, u64)>>,
}

struct TranscribingGuard(Arc<AppState>);
impl Drop for TranscribingGuard {
    fn drop(&mut self) {
        self.0.is_transcribing.store(false, Ordering::SeqCst);
    }
}

struct DownloadingGuard(Arc<AppState>);
impl Drop for DownloadingGuard {
    fn drop(&mut self) {
        self.0.is_downloading.store(false, Ordering::SeqCst);
    }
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

// =========================================================================
// Pure Overlay Geometry & Snooze Math (Unit-Testable)
// =========================================================================

#[derive(Debug, Clone, Copy, PartialEq)]
pub struct MonitorBounds {
    pub x: i32,
    pub y: i32,
    pub width: i32,
    pub height: i32,
    pub scale_factor: f64,
}

impl MonitorBounds {
    fn from_tauri_monitor(m: &tauri::Monitor) -> Self {
        let wa = m.work_area();
        let (x, y, width, height) = if wa.size.width > 0 && wa.size.height > 0 {
            (
                wa.position.x,
                wa.position.y,
                wa.size.width as i32,
                wa.size.height as i32,
            )
        } else {
            let p = m.position();
            let s = m.size();
            (p.x, p.y, s.width as i32, s.height as i32)
        };
        Self {
            x,
            y,
            width: width.max(320),
            height: height.max(240),
            scale_factor: m.scale_factor().max(0.5),
        }
    }

    pub fn contains_point(&self, px: i32, py: i32) -> bool {
        self.contains_point_i64(px as i64, py as i64)
    }

    fn contains_point_i64(&self, px: i64, py: i64) -> bool {
        let x0 = self.x as i64;
        let y0 = self.y as i64;
        let x1 = x0 + (self.width as i64).max(0);
        let y1 = y0 + (self.height as i64).max(0);
        px >= x0 && px < x1 && py >= y0 && py < y1
    }

    pub fn clamp_top_left(&self, x: i32, y: i32, win_w: i32, win_h: i32) -> (i32, i32) {
        self.clamp_top_left_i64(x as i64, y as i64, win_w as i64, win_h as i64)
    }

    fn clamp_top_left_i64(&self, x: i64, y: i64, win_w: i64, win_h: i64) -> (i32, i32) {
        let x0 = self.x as i64;
        let y0 = self.y as i64;
        let max_x = x0 + (self.width as i64 - win_w).max(0);
        let max_y = y0 + (self.height as i64 - win_h).max(0);
        let cx = x.clamp(x0, max_x).clamp(i32::MIN as i64, i32::MAX as i64) as i32;
        let cy = y.clamp(y0, max_y).clamp(i32::MIN as i64, i32::MAX as i64) as i32;
        (cx, cy)
    }

    fn squared_distance_to_i64(&self, px: i64, py: i64) -> i128 {
        let x0 = self.x as i64;
        let y0 = self.y as i64;
        let x1 = x0 + (self.width as i64).max(0);
        let y1 = y0 + (self.height as i64).max(0);
        let cx = px.clamp(x0, x1);
        let cy = py.clamp(y0, y1);
        let dx = (px - cx) as i128;
        let dy = (py - cy) as i128;
        dx * dx + dy * dy
    }
}

pub fn overlay_logical_size(mode: &str, pill_scale: &str) -> (f64, f64) {
    let mul: f64 = match pill_scale {
        "compact" => 0.90,
        "large" => 1.15,
        _ => 1.0,
    };

    if mode == "menu" {
        return (
            (248.0_f64 * mul).round().max(240.0),
            (256.0_f64 * mul).round().max(248.0),
        );
    }

    let (base_w, base_h): (f64, f64) = match mode {
        "resting" | "idle" => (88.0, 28.0),
        "hover" => (136.0, 44.0),
        "recording" | "transcribing" => (236.0, 64.0),
        "done" | "error" => (272.0, 64.0),
        _ => (240.0, 64.0),
    };

    ((base_w * mul).round(), (base_h * mul).round())
}

pub fn default_bottom_center_position(
    m: &MonitorBounds,
    win_w_px: i32,
    win_h_px: i32,
) -> (i32, i32) {
    let margin_bottom = (12.0 * m.scale_factor).round() as i64;
    let x = m.x as i64 + (m.width as i64 - win_w_px as i64) / 2;
    let y = m.y as i64 + m.height as i64 - win_h_px as i64 - margin_bottom;
    m.clamp_top_left_i64(x, y, win_w_px as i64, win_h_px as i64)
}

pub fn resolve_overlay_position(
    saved: Option<(i32, i32)>,
    base_w_px: i32,
    base_h_px: i32,
    target_w_px: i32,
    target_h_px: i32,
    monitors: &[MonitorBounds],
    active_idx: usize,
) -> (i32, i32) {
    let fallback_monitor = MonitorBounds {
        x: 0,
        y: 0,
        width: 1920,
        height: 1080,
        scale_factor: 1.0,
    };
    let active = monitors
        .get(active_idx)
        .or_else(|| monitors.first())
        .unwrap_or(&fallback_monitor);

    if let Some((sx, sy)) = saved {
        let center_x = sx as i64 + (base_w_px as i64) / 2;
        let center_y = sy as i64 + (base_h_px as i64) / 2;
        if let Some(m) = monitors
            .iter()
            .find(|mon| mon.contains_point_i64(center_x, center_y))
        {
            // Expand symmetrically around bottom-center of the saved resting anchor
            let nx = sx as i64 + (base_w_px as i64 - target_w_px as i64) / 2;
            let ny = sy as i64 + base_h_px as i64 - target_h_px as i64;
            return m.clamp_top_left_i64(nx, ny, target_w_px as i64, target_h_px as i64);
        }
        // Disconnected monitor or off-screen coordinates -> auto-fallback to bottom-center
        return default_bottom_center_position(active, target_w_px, target_h_px);
    }

    default_bottom_center_position(active, target_w_px, target_h_px)
}

pub fn resolve_overlay_position_for_logical_sizes(
    saved: Option<(i32, i32)>,
    base_log_w: f64,
    base_log_h: f64,
    target_log_w: f64,
    target_log_h: f64,
    monitors: &[MonitorBounds],
    active_idx: usize,
) -> (i32, i32) {
    let fallback_monitor = MonitorBounds {
        x: 0,
        y: 0,
        width: 1920,
        height: 1080,
        scale_factor: 1.0,
    };
    let active = monitors
        .get(active_idx)
        .or_else(|| monitors.first())
        .unwrap_or(&fallback_monitor);

    if let Some((sx, sy)) = saved {
        // Resolve on the monitor containing the saved resting anchor using THAT monitor's scale_factor
        if let Some(m) = monitors.iter().find(|mon| {
            let bw = (base_log_w * mon.scale_factor).round() as i64;
            let bh = (base_log_h * mon.scale_factor).round() as i64;
            mon.contains_point_i64(sx as i64 + bw / 2, sy as i64 + bh / 2)
        }) {
            let base_w_px = (base_log_w * m.scale_factor).round() as i64;
            let base_h_px = (base_log_h * m.scale_factor).round() as i64;
            let target_w_px = (target_log_w * m.scale_factor).round() as i64;
            let target_h_px = (target_log_h * m.scale_factor).round() as i64;
            let nx = sx as i64 + (base_w_px - target_w_px) / 2;
            let ny = sy as i64 + base_h_px - target_h_px;
            return m.clamp_top_left_i64(nx, ny, target_w_px, target_h_px);
        }
    }

    let target_w_px = (target_log_w * active.scale_factor).round() as i32;
    let target_h_px = (target_log_h * active.scale_factor).round() as i32;
    default_bottom_center_position(active, target_w_px, target_h_px)
}

pub fn clamp_dragged_position(
    x: i32,
    y: i32,
    win_w_px: i32,
    win_h_px: i32,
    monitors: &[MonitorBounds],
) -> (i32, i32) {
    if monitors.is_empty() {
        return (x.max(0), y.max(0));
    }
    let cx = x as i64 + (win_w_px as i64) / 2;
    let cy = y as i64 + (win_h_px as i64) / 2;
    let target = monitors
        .iter()
        .find(|m| m.contains_point_i64(cx, cy))
        .or_else(|| {
            monitors
                .iter()
                .min_by_key(|m| m.squared_distance_to_i64(cx, cy))
        })
        .unwrap_or(&monitors[0]);
    target.clamp_top_left_i64(x as i64, y as i64, win_w_px as i64, win_h_px as i64)
}

pub fn convert_dragged_to_resting_anchor(
    x: i32,
    y: i32,
    cur_mode: &str,
    scale_preset: &str,
    monitors: &[MonitorBounds],
) -> (i32, i32) {
    if monitors.is_empty() {
        return (x.max(0), y.max(0));
    }
    let (cur_w_log, cur_h_log) = overlay_logical_size(cur_mode, scale_preset);
    let (rest_w_log, rest_h_log) = overlay_logical_size("resting", scale_preset);

    let target = monitors
        .iter()
        .find(|m| {
            let cw = (cur_w_log * m.scale_factor).round() as i64;
            let ch = (cur_h_log * m.scale_factor).round() as i64;
            m.contains_point_i64(x as i64 + cw / 2, y as i64 + ch / 2)
        })
        .or_else(|| {
            monitors
                .iter()
                .min_by_key(|m| m.squared_distance_to_i64(x as i64, y as i64))
        })
        .unwrap_or(&monitors[0]);

    let scale = target.scale_factor;
    let cur_w = (cur_w_log * scale).round() as i64;
    let cur_h = (cur_h_log * scale).round() as i64;
    let rest_w = (rest_w_log * scale).round() as i64;
    let rest_h = (rest_h_log * scale).round() as i64;

    let rest_x = x as i64 + (cur_w - rest_w) / 2;
    let rest_y = y as i64 + cur_h - rest_h;
    target.clamp_top_left_i64(rest_x, rest_y, rest_w, rest_h)
}

pub fn now_epoch_ms() -> u64 {
    SystemTime::now()
        .duration_since(UNIX_EPOCH)
        .map(|d| d.as_millis() as u64)
        .unwrap_or(0)
}

pub fn is_snoozed_at(snooze_until_ms: u64, now_ms: u64) -> bool {
    snooze_until_ms > now_ms
}

pub fn snooze_remaining_ms(snooze_until_ms: u64, now_ms: u64) -> u64 {
    snooze_until_ms.saturating_sub(now_ms)
}

pub fn compute_snooze_until_ms(now_ms: u64, minutes: u32, fallback_minutes: u32) -> u64 {
    let mins = if minutes == 0 {
        if fallback_minutes == 0 {
            15
        } else {
            fallback_minutes
        }
    } else {
        minutes
    }
    .clamp(1, 1440);
    now_ms.saturating_add((mins as u64).saturating_mul(60_000))
}

// =========================================================================
// Overlay Window Helpers & Snooze Lifecycle
// =========================================================================

fn collect_monitors(overlay: &tauri::WebviewWindow) -> (Vec<MonitorBounds>, usize) {
    let mut monitors: Vec<MonitorBounds> = overlay
        .available_monitors()
        .ok()
        .map(|list| list.iter().map(MonitorBounds::from_tauri_monitor).collect())
        .unwrap_or_default();

    if monitors.is_empty() {
        if let Ok(Some(primary)) = overlay.primary_monitor() {
            monitors.push(MonitorBounds::from_tauri_monitor(&primary));
        }
    }

    if monitors.is_empty() {
        return (
            vec![MonitorBounds {
                x: 0,
                y: 0,
                width: 1920,
                height: 1080,
                scale_factor: 1.0,
            }],
            0,
        );
    }

    // Prefer monitor currently containing the cursor, then current_monitor, then primary
    if let Ok(cursor) = overlay.cursor_position() {
        let cx = cursor.x.round() as i32;
        let cy = cursor.y.round() as i32;
        if let Some(idx) = monitors.iter().position(|m| m.contains_point(cx, cy)) {
            return (monitors, idx);
        }
    }

    if let Ok(Some(cur)) = overlay.current_monitor() {
        let cur_b = MonitorBounds::from_tauri_monitor(&cur);
        if let Some(idx) = monitors
            .iter()
            .position(|m| m.x == cur_b.x && m.y == cur_b.y && m.width == cur_b.width)
        {
            return (monitors, idx);
        }
    }

    if let Ok(Some(prim)) = overlay.primary_monitor() {
        let prim_b = MonitorBounds::from_tauri_monitor(&prim);
        if let Some(idx) = monitors
            .iter()
            .position(|m| m.x == prim_b.x && m.y == prim_b.y && m.width == prim_b.width)
        {
            return (monitors, idx);
        }
    }

    (monitors, 0)
}

#[cfg(target_os = "windows")]
fn configure_overlay_no_activate(overlay: &tauri::WebviewWindow) {
    use windows_sys::Win32::Foundation::HWND;
    use windows_sys::Win32::UI::WindowsAndMessaging::{
        GetWindowLongPtrW, SetWindowLongPtrW, GWL_EXSTYLE, WS_EX_NOACTIVATE, WS_EX_TOOLWINDOW,
    };

    if let Ok(raw) = overlay.hwnd() {
        let hwnd = raw.0 as HWND;
        unsafe {
            let ex = GetWindowLongPtrW(hwnd, GWL_EXSTYLE);
            let next = ex | (WS_EX_NOACTIVATE as isize) | (WS_EX_TOOLWINDOW as isize);
            if next != ex {
                SetWindowLongPtrW(hwnd, GWL_EXSTYLE, next);
            }
        }
    }
}

#[cfg(not(target_os = "windows"))]
fn configure_overlay_no_activate(_overlay: &tauri::WebviewWindow) {}

#[cfg(target_os = "windows")]
fn show_overlay_no_activate(overlay: &tauri::WebviewWindow) {
    use windows_sys::Win32::Foundation::HWND;
    use windows_sys::Win32::UI::WindowsAndMessaging::{
        SetWindowPos, ShowWindow, HWND_TOPMOST, SWP_NOACTIVATE, SWP_NOMOVE, SWP_NOSIZE,
        SWP_SHOWWINDOW, SW_SHOWNOACTIVATE,
    };

    configure_overlay_no_activate(overlay);
    if let Ok(raw) = overlay.hwnd() {
        let hwnd = raw.0 as HWND;
        unsafe {
            ShowWindow(hwnd, SW_SHOWNOACTIVATE);
            SetWindowPos(
                hwnd,
                HWND_TOPMOST,
                0,
                0,
                0,
                0,
                SWP_NOACTIVATE | SWP_NOMOVE | SWP_NOSIZE | SWP_SHOWWINDOW,
            );
        }
    } else {
        let _ = overlay.show();
    }
}

#[cfg(not(target_os = "windows"))]
fn show_overlay_no_activate(overlay: &tauri::WebviewWindow) {
    let _ = overlay.show();
}

fn position_and_resize_overlay(app: &AppHandle, mode: &str, show: bool) {
    let state = app.state::<Arc<AppState>>();
    let cfg = state.config.lock().clone();
    *state.overlay_mode.lock() = mode.to_string();

    if let Some(overlay) = app.get_webview_window("overlay") {
        let (monitors, active_idx) = collect_monitors(&overlay);
        let (base_log_w, base_log_h) = overlay_logical_size("resting", &cfg.pill_scale);
        let (target_log_w, target_log_h) = overlay_logical_size(mode, &cfg.pill_scale);

        let saved = match (cfg.pill_x, cfg.pill_y) {
            (Some(x), Some(y)) => Some((x, y)),
            _ => None,
        };

        let (px_x, px_y) = resolve_overlay_position_for_logical_sizes(
            saved,
            base_log_w,
            base_log_h,
            target_log_w,
            target_log_h,
            &monitors,
            active_idx,
        );

        state
            .programmatic_overlay_move
            .store(true, Ordering::SeqCst);
        *state.last_programmatic_pos.lock() = Some((px_x, px_y, now_epoch_ms()));
        configure_overlay_no_activate(&overlay);
        let _ = overlay.set_size(LogicalSize::new(target_log_w, target_log_h));
        let _ = overlay.set_position(PhysicalPosition::new(px_x, px_y));
        if show {
            show_overlay_no_activate(&overlay);
        }
        state
            .programmatic_overlay_move
            .store(false, Ordering::SeqCst);
    }
}

fn persist_overlay_drag_position(
    app: &AppHandle,
    state: &Arc<AppState>,
    x: i32,
    y: i32,
) -> Result<bool, String> {
    let cur_mode = state.overlay_mode.lock().clone();
    let scale_preset = state.config.lock().pill_scale.clone();

    let (clamped_x, clamped_y) = if let Some(overlay) = app.get_webview_window("overlay") {
        let (monitors, _) = collect_monitors(&overlay);
        convert_dragged_to_resting_anchor(x, y, &cur_mode, &scale_preset, &monitors)
    } else {
        (x.max(0), y.max(0))
    };

    let changed = {
        let mut cfg = state.config.lock();
        if cfg.pill_x == Some(clamped_x) && cfg.pill_y == Some(clamped_y) {
            false
        } else {
            cfg.pill_x = Some(clamped_x);
            cfg.pill_y = Some(clamped_y);
            save_config(&cfg).map_err(|e| e.to_string())?;
            true
        }
    };
    Ok(changed)
}

fn restore_overlay_to_resting_or_hide(app: &AppHandle) {
    let state = app.state::<Arc<AppState>>();
    let cfg = state.config.lock().clone();
    let snoozed = is_snoozed_at(cfg.snooze_until_ms, now_epoch_ms());

    if !snoozed && cfg.show_flow_bar_always {
        position_and_resize_overlay(app, "resting", true);
        emit_pill(app, PillPayload::from_config(&cfg, "idle"));
    } else {
        *state.overlay_mode.lock() = "resting".to_string();
        if let Some(overlay) = app.get_webview_window("overlay") {
            let _ = overlay.hide();
        }
        let status = if snoozed { "snoozed" } else { "idle" };
        emit_pill(app, PillPayload::from_config(&cfg, status));
    }
}

fn apply_capture_protection(app: &AppHandle, enabled: bool) {
    if let Some(overlay) = app.get_webview_window("overlay") {
        let _ = overlay.set_content_protected(enabled);
    }
}

fn snooze_tray_label(cfg: &AppConfig, now_ms: u64) -> String {
    if is_snoozed_at(cfg.snooze_until_ms, now_ms) {
        "Wake Sawt Flow".to_string()
    } else {
        let dur = if cfg.snooze_duration_min == 0 {
            15
        } else {
            cfg.snooze_duration_min
        };
        format!("Sleep Flow Bar ({} min)", dur)
    }
}

fn update_tray_snooze_label(app: &AppHandle, cfg: &AppConfig) {
    let state = app.state::<Arc<AppState>>();
    let label = snooze_tray_label(cfg, now_epoch_ms());
    // Clone handle and drop mutex lock BEFORE invoking set_text to guarantee deadlock safety
    let item_opt = state.snooze_menu_item.lock().clone();
    if let Some(item) = item_opt {
        let _ = item.set_text(label);
    }
}

fn schedule_auto_wake(app: &AppHandle, delay_ms: u64) {
    let state = app.state::<Arc<AppState>>();
    let gen = state.snooze_gen.fetch_add(1, Ordering::SeqCst) + 1;
    let app_wake = app.clone();
    let state_wake = state.inner().clone();

    tauri::async_runtime::spawn(async move {
        tokio::time::sleep(Duration::from_millis(delay_ms)).await;
        if state_wake.snooze_gen.load(Ordering::SeqCst) == gen {
            wake_overlay_inner(&app_wake);
        }
    });
}

fn snooze_overlay_inner(app: &AppHandle, minutes: u32) -> Result<u64, String> {
    let state = app.state::<Arc<AppState>>();
    if state.audio.is_recording() {
        state.audio.cancel();
    }

    let now = now_epoch_ms();
    let (until, cfg_clone) = {
        let mut cfg = state.config.lock();
        let until = compute_snooze_until_ms(now, minutes, cfg.snooze_duration_min);
        cfg.snooze_until_ms = until;
        save_config(&cfg).map_err(|e| e.to_string())?;
        (until, cfg.clone())
    };

    *state.overlay_mode.lock() = "resting".to_string();
    if let Some(overlay) = app.get_webview_window("overlay") {
        let _ = overlay.hide();
    }

    update_tray_snooze_label(app, &cfg_clone);
    schedule_auto_wake(app, snooze_remaining_ms(until, now).max(100));
    emit_pill(app, PillPayload::from_config(&cfg_clone, "snoozed"));
    emit_state(app);
    Ok(until)
}

fn wake_overlay_inner(app: &AppHandle) {
    let state = app.state::<Arc<AppState>>();
    state.snooze_gen.fetch_add(1, Ordering::SeqCst);

    let cfg_clone = {
        let mut cfg = state.config.lock();
        if cfg.snooze_until_ms != 0 {
            cfg.snooze_until_ms = 0;
            let _ = save_config(&cfg);
        }
        cfg.clone()
    };

    update_tray_snooze_label(app, &cfg_clone);
    restore_overlay_to_resting_or_hide(app);
    emit_state(app);
}

fn emit_pill(app: &AppHandle, payload: PillPayload) {
    let _ = app.emit("sawt://pill", payload);
}

fn emit_state(app: &AppHandle) {
    let state = app.state::<Arc<AppState>>();
    let _ = app.emit("sawt://state", state.snapshot());
}

fn show_and_focus_main(app: &AppHandle) {
    if let Some(w) = app.get_webview_window("main") {
        let _ = w.unminimize();
        let _ = w.show();
        let _ = w.set_focus();
    }
}

// =========================================================================
// Dictation Pipeline (Preserving WAV-before-paste & Post-Processing)
// =========================================================================

fn begin_recording(app: &AppHandle) {
    let state = app.state::<Arc<AppState>>();
    if state.audio.is_recording() || state.is_transcribing.load(Ordering::SeqCst) {
        return;
    }

    // Pressing the hotkey while snoozed auto-wakes Sawt Flow and starts recording immediately
    let mut woke_from_snooze = false;
    let cfg = {
        let mut guard = state.config.lock();
        if is_snoozed_at(guard.snooze_until_ms, now_epoch_ms()) {
            guard.snooze_until_ms = 0;
            let _ = save_config(&guard);
            woke_from_snooze = true;
        }
        guard.clone()
    };
    if woke_from_snooze {
        state.snooze_gen.fetch_add(1, Ordering::SeqCst);
        update_tray_snooze_label(app, &cfg);
    }

    // Ensure both active model GGUF and native transcribe.cpp runtime are installed
    let (model_ready, runtime_ready) = {
        let eng = state.engine.lock();
        let m_ok = eng
            .list_models()
            .into_iter()
            .any(|m| m.id == cfg.active_model && m.downloaded);
        (m_ok, eng.is_runtime_ready())
    };

    if !model_ready || !runtime_ready {
        position_and_resize_overlay(app, "error", true);
        let mut payload = PillPayload::from_config(&cfg, "error");
        payload.error = Some(if cfg.ui_lang == "ar" {
            "حمّل النموذج أولاً من شاشة النماذج".into()
        } else {
            "Download a model first in the Models tab".into()
        });
        emit_pill(app, payload);
        show_and_focus_main(app);
        let _ = app.emit("sawt://open-tab", "models");
        return;
    }

    position_and_resize_overlay(app, "recording", true);
    let mut start_payload = PillPayload::from_config(&cfg, "recording");
    start_payload.level = 0.08;
    emit_pill(app, start_payload);

    let app_lvl = app.clone();
    let state_lvl = state.inner().clone();
    if let Err(err) = state.audio.start(move |level, elapsed| {
        let mut p = {
            let cfg_guard = state_lvl.config.lock();
            PillPayload::from_config(&cfg_guard, "recording")
        };
        p.level = level;
        p.elapsed_sec = elapsed;
        emit_pill(&app_lvl, p);
    }) {
        position_and_resize_overlay(app, "error", true);
        let mut err_payload = PillPayload::from_config(&cfg, "error");
        err_payload.error = Some(err.to_string());
        emit_pill(app, err_payload);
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
        restore_overlay_to_resting_or_hide(app);
        emit_state(app);
        return;
    }

    state.is_transcribing.store(true, Ordering::SeqCst);
    position_and_resize_overlay(app, "transcribing", true);
    let mut trans_payload = PillPayload::from_config(&cfg, "transcribing");
    trans_payload.elapsed_sec = duration_sec;
    emit_pill(app, trans_payload);
    emit_state(app);

    let app_bg = app.clone();
    let state_bg = state.inner().clone();
    std::thread::spawn(move || {
        let transcribing_guard = TranscribingGuard(state_bg.clone());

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

        drop(transcribing_guard);

        match result {
            Ok(out) => {
                let final_text = postprocess::apply(
                    &out.text,
                    &cfg.style,
                    &cfg.dictionary,
                    &cfg.snippets,
                );
                if !final_text.is_empty() {
                    let mut pasted = false;
                    if cfg.auto_paste {
                        pasted =
                            paste::paste_into_active_window(&final_text, cfg.restore_clipboard)
                                .is_ok();
                        if !pasted {
                            let _ = paste::copy_to_clipboard(&final_text);
                        }
                    } else {
                        let _ = paste::copy_to_clipboard(&final_text);
                    }

                    let entry = state_bg.vault.lock().add_entry(
                        final_text,
                        duration_sec,
                        out.elapsed_sec,
                        out.model_id,
                        cfg.language.clone(),
                        cfg.style.clone(),
                        pasted,
                        audio_path,
                        out.words,
                    );

                    let live_cfg = state_bg.config.lock().clone();
                    if !is_snoozed_at(live_cfg.snooze_until_ms, now_epoch_ms()) {
                        position_and_resize_overlay(&app_bg, "done", true);
                        let mut done_payload = PillPayload::from_config(&live_cfg, "done");
                        done_payload.elapsed_sec = out.elapsed_sec;
                        done_payload.text = entry.text.clone();
                        done_payload.entry_id = Some(entry.id.clone());
                        emit_pill(&app_bg, done_payload);
                    }
                    emit_state(&app_bg);
                } else {
                    restore_overlay_to_resting_or_hide(&app_bg);
                    emit_state(&app_bg);
                }
            }
            Err(err) => {
                let live_cfg = state_bg.config.lock().clone();
                if !is_snoozed_at(live_cfg.snooze_until_ms, now_epoch_ms()) {
                    position_and_resize_overlay(&app_bg, "error", true);
                    let mut err_payload = PillPayload::from_config(&live_cfg, "error");
                    err_payload.error = Some(err.to_string());
                    emit_pill(&app_bg, err_payload);
                }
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
            let latest = state.vault.lock().latest();
            if let Some(latest) = latest {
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
// Tauri IPC Commands (23 Commands — Full Contract B)
// =========================================================================

#[tauri::command]
fn get_state(state: State<'_, Arc<AppState>>) -> AppSnapshot {
    state.snapshot()
}

#[tauri::command]
fn update_config(
    app: AppHandle,
    state: State<'_, Arc<AppState>>,
    mut next: AppConfig,
) -> Result<AppSnapshot, String> {
    next.sanitize();
    let shortcuts_changed = {
        let mut guard = state.config.lock();
        let changed = guard.hotkey != next.hotkey
            || guard.trigger_mode != next.trigger_mode
            || guard.repaste_hotkey != next.repaste_hotkey;
        save_config(&next).map_err(|e| e.to_string())?;
        *guard = next.clone();
        changed
    };

    if shortcuts_changed {
        let app_hk = app.clone();
        let _ = register_shortcuts(
            &app,
            &next.hotkey,
            &next.trigger_mode,
            state.hotkey_flags.clone(),
            move |action| handle_hotkey_action(&app_hk, action),
        );
    }

    apply_capture_protection(&app, next.hide_in_screen_capture);
    update_tray_snooze_label(&app, &next);

    // Reflect live optics / scale / visibility changes on the overlay without interrupting dictation
    if !state.audio.is_recording() && !state.is_transcribing.load(Ordering::SeqCst) {
        let snoozed = is_snoozed_at(next.snooze_until_ms, now_epoch_ms());
        if snoozed {
            if let Some(overlay) = app.get_webview_window("overlay") {
                let _ = overlay.hide();
            }
            emit_pill(&app, PillPayload::from_config(&next, "snoozed"));
        } else if next.show_flow_bar_always {
            let cur_mode = state.overlay_mode.lock().clone();
            let mode = match cur_mode.as_str() {
                "hover" | "menu" => cur_mode.as_str(),
                _ => "resting",
            };
            position_and_resize_overlay(&app, mode, true);
            emit_pill(&app, PillPayload::from_config(&next, "idle"));
        } else {
            *state.overlay_mode.lock() = "resting".to_string();
            if let Some(overlay) = app.get_webview_window("overlay") {
                let _ = overlay.hide();
            }
            emit_pill(&app, PillPayload::from_config(&next, "idle"));
        }
    }

    emit_state(&app);
    Ok(state.snapshot())
}

#[tauri::command]
async fn download_model(
    app: AppHandle,
    state: State<'_, Arc<AppState>>,
    model_id: String,
) -> Result<AppSnapshot, String> {
    if state
        .is_downloading
        .compare_exchange(false, true, Ordering::SeqCst, Ordering::SeqCst)
        .is_err()
    {
        return Err("Another model download is already in progress.".into());
    }
    let _dl_guard = DownloadingGuard(state.inner().clone());

    let app_prog = app.clone();
    let mid_prog = model_id.clone();
    download_model_and_runtime(&model_id, move |update| {
        let _ = app_prog.emit(
            "sawt://download-progress",
            DownloadProgressPayload {
                model_id: mid_prog.clone(),
                stage: update.stage,
                percent: update.percent,
                downloaded_mb: update.downloaded_mb,
                total_mb: update.total_mb,
            },
        );
    })
    .await
    .map_err(|e| e.to_string())?;

    // Persist active model and immediately refresh UI state BEFORE loading native DLLs
    // so the downloaded GGUF always shows as downloaded even if runtime init encounters an error.
    {
        let mut cfg = state.config.lock();
        cfg.active_model = model_id.clone();
        let _ = save_config(&cfg);
    }
    emit_state(&app);

    let _ = app.emit(
        "sawt://download-progress",
        DownloadProgressPayload {
            model_id: model_id.clone(),
            stage: "loading".into(),
            percent: 97.0,
            downloaded_mb: 0.0,
            total_mb: 0.0,
        },
    );

    let state_bg = state.inner().clone();
    let mid_load = model_id.clone();
    tokio::task::spawn_blocking(move || state_bg.engine.lock().load_model(&mid_load))
        .await
        .map_err(|e| e.to_string())?
        .map_err(|e| e.to_string())?;

    let _ = app.emit(
        "sawt://download-progress",
        DownloadProgressPayload {
            model_id: model_id.clone(),
            stage: "ready".into(),
            percent: 100.0,
            downloaded_mb: 0.0,
            total_mb: 0.0,
        },
    );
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
fn start_manual_dictation(app: AppHandle) -> Result<(), String> {
    begin_recording(&app);
    Ok(())
}

#[tauri::command]
fn stop_manual_dictation(app: AppHandle) -> Result<(), String> {
    finish_recording_and_paste(&app);
    Ok(())
}

#[tauri::command]
fn cancel_dictation(app: AppHandle, state: State<'_, Arc<AppState>>) {
    state.audio.cancel();
    restore_overlay_to_resting_or_hide(&app);
    emit_state(&app);
}

#[tauri::command]
fn hide_overlay(app: AppHandle) {
    restore_overlay_to_resting_or_hide(&app);
}

#[tauri::command]
fn show_overlay_preview(
    app: AppHandle,
    app_state: State<'_, Arc<AppState>>,
    state: Option<String>,
) -> Result<(), String> {
    let cfg = app_state.config.lock().clone();
    let mode = state.unwrap_or_else(|| "done".to_string());

    match mode.as_str() {
        "snoozed" => {
            if let Some(overlay) = app.get_webview_window("overlay") {
                let _ = overlay.hide();
            }
            emit_pill(&app, PillPayload::from_config(&cfg, "snoozed"));
        }
        "idle" => {
            position_and_resize_overlay(&app, "resting", true);
            emit_pill(&app, PillPayload::from_config(&cfg, "idle"));
        }
        "recording" => {
            position_and_resize_overlay(&app, "recording", true);
            let mut p = PillPayload::from_config(&cfg, "recording");
            p.level = 0.62;
            p.elapsed_sec = 3.4;
            emit_pill(&app, p);
        }
        "transcribing" => {
            position_and_resize_overlay(&app, "transcribing", true);
            let mut p = PillPayload::from_config(&cfg, "transcribing");
            p.elapsed_sec = 4.2;
            emit_pill(&app, p);
        }
        _ => {
            let sample_text = app_state
                .vault
                .lock()
                .latest()
                .map(|e| e.text)
                .unwrap_or_else(|| {
                    "كان في الصالات اللي موجودة وجايبين معاهم أعتقد United States Sports Academy"
                        .into()
                });
            position_and_resize_overlay(&app, "done", true);
            let mut p = PillPayload::from_config(&cfg, "done");
            p.elapsed_sec = 1.17;
            p.text = sample_text;
            emit_pill(&app, p);
        }
    }
    Ok(())
}

#[tauri::command]
fn snooze_overlay(app: AppHandle, minutes: u32) -> Result<u64, String> {
    snooze_overlay_inner(&app, minutes)
}

#[tauri::command]
fn wake_overlay(app: AppHandle) -> Result<(), String> {
    wake_overlay_inner(&app);
    Ok(())
}

#[tauri::command]
fn save_pill_position(
    app: AppHandle,
    state: State<'_, Arc<AppState>>,
    x: i32,
    y: i32,
) -> Result<(), String> {
    let _ = persist_overlay_drag_position(&app, state.inner(), x, y)?;
    emit_state(&app);
    Ok(())
}

#[tauri::command]
fn reset_pill_position(app: AppHandle, state: State<'_, Arc<AppState>>) -> Result<(), String> {
    let (snoozed, show_always) = {
        let mut cfg = state.config.lock();
        cfg.pill_x = None;
        cfg.pill_y = None;
        save_config(&cfg).map_err(|e| e.to_string())?;
        (
            is_snoozed_at(cfg.snooze_until_ms, now_epoch_ms()),
            cfg.show_flow_bar_always,
        )
    };

    if !snoozed && show_always {
        let mode = state.overlay_mode.lock().clone();
        position_and_resize_overlay(&app, &mode, true);
    }
    emit_state(&app);
    Ok(())
}

#[tauri::command]
fn set_hide_in_capture(
    app: AppHandle,
    state: State<'_, Arc<AppState>>,
    enabled: bool,
) -> Result<(), String> {
    {
        let mut cfg = state.config.lock();
        cfg.hide_in_screen_capture = enabled;
        save_config(&cfg).map_err(|e| e.to_string())?;
    }
    apply_capture_protection(&app, enabled);
    emit_state(&app);
    Ok(())
}

#[tauri::command]
fn open_main_tab(app: AppHandle, tab: String) -> Result<(), String> {
    show_and_focus_main(&app);
    let _ = app.emit("sawt://open-tab", tab);
    Ok(())
}

#[tauri::command]
fn resize_overlay_mode(app: AppHandle, mode: String) -> Result<(), String> {
    let show = app
        .get_webview_window("overlay")
        .and_then(|w| w.is_visible().ok())
        .unwrap_or(true);
    position_and_resize_overlay(&app, &mode, show);
    Ok(())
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
    restore_overlay_to_resting_or_hide(&app);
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
        let final_text =
            postprocess::apply(&out.text, &cfg.style, &cfg.dictionary, &cfg.snippets);
        state_bg
            .vault
            .lock()
            .update_text(&entry_id, final_text, out.words, out.model_id, out.elapsed_sec);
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
        is_downloading: AtomicBool::new(false),
        hotkey_flags: hotkey_flags.clone(),
        is_quitting: AtomicBool::new(false),
        snooze_gen: AtomicU64::new(0),
        snooze_menu_item: Mutex::new(None),
        overlay_mode: Mutex::new("resting".to_string()),
        programmatic_overlay_move: AtomicBool::new(false),
        last_programmatic_pos: Mutex::new(None),
    });

    tauri::Builder::default()
        .plugin(tauri_plugin_global_shortcut::Builder::new().build())
        .plugin(tauri_plugin_opener::init())
        .manage(shared_state.clone())
        .manage(hotkey_flags.clone())
        .on_window_event(|window, event| match event {
            WindowEvent::CloseRequested { api, .. } => {
                let quitting = window
                    .app_handle()
                    .state::<Arc<AppState>>()
                    .is_quitting
                    .load(Ordering::SeqCst);
                if !quitting && (window.label() == "main" || window.label() == "overlay") {
                    api.prevent_close();
                    let _ = window.hide();
                }
            }
            WindowEvent::Moved(pos) if window.label() == "overlay" => {
                let app = window.app_handle();
                let state = app.state::<Arc<AppState>>();
                if state.programmatic_overlay_move.load(Ordering::SeqCst) {
                    return;
                }
                if !window.is_visible().unwrap_or(false) {
                    return;
                }
                // Ignore delayed async Moved echo matching our recent programmatic set_position
                let now = now_epoch_ms();
                let is_programmatic_echo = {
                    let last = state.last_programmatic_pos.lock();
                    match *last {
                        Some((ex, ey, ts)) => {
                            now.saturating_sub(ts) < 400
                                && (pos.x as i64 - ex as i64).abs() <= 2
                                && (pos.y as i64 - ey as i64).abs() <= 2
                        }
                        None => false,
                    }
                };
                if is_programmatic_echo {
                    return;
                }
                if let Ok(true) = persist_overlay_drag_position(app, state.inner(), pos.x, pos.y) {
                    emit_state(app);
                }
            }
            _ => {}
        })
        .setup(move |app| {
            let handle = app.handle().clone();

            // Register System Tray with Sleep 15 min / Wake Flow Bar toggle
            let show_i = MenuItem::with_id(
                app,
                "show",
                "Open Sawt Flow",
                true,
                None::<&str>,
            )?;
            let dict_i = MenuItem::with_id(
                app,
                "dictate",
                "Start / Stop Dictation (Ctrl+Win)",
                true,
                None::<&str>,
            )?;
            let initial_snooze_label = snooze_tray_label(&cfg, now_epoch_ms());
            let snooze_i = MenuItem::with_id(
                app,
                "snooze",
                initial_snooze_label,
                true,
                None::<&str>,
            )?;
            let repaste_i = MenuItem::with_id(
                app,
                "repaste",
                "Re-Paste Last Dictation (Ctrl+Shift+V)",
                true,
                None::<&str>,
            )?;
            let quit_i = MenuItem::with_id(app, "quit", "Quit Sawt Flow", true, None::<&str>)?;
            let menu = Menu::with_items(app, &[&show_i, &dict_i, &snooze_i, &repaste_i, &quit_i])?;

            *shared_state.snooze_menu_item.lock() = Some(snooze_i.clone());

            let mut tray_builder = TrayIconBuilder::new()
                .menu(&menu)
                .tooltip("Sawt Flow (Ctrl+Win)")
                .on_menu_event(|app, event| match event.id.as_ref() {
                    "show" => show_and_focus_main(app),
                    "dictate" => handle_hotkey_action(app, HotkeyAction::ToggleDictation),
                    "snooze" => {
                        let (snoozed, dur) = {
                            let state = app.state::<Arc<AppState>>();
                            let c = state.config.lock();
                            (
                                is_snoozed_at(c.snooze_until_ms, now_epoch_ms()),
                                c.snooze_duration_min,
                            )
                        };
                        if snoozed {
                            wake_overlay_inner(app);
                        } else {
                            let _ = snooze_overlay_inner(app, dur);
                        }
                    }
                    "repaste" => handle_hotkey_action(app, HotkeyAction::RePasteLast),
                    "quit" => {
                        app.state::<Arc<AppState>>()
                            .is_quitting
                            .store(true, Ordering::SeqCst);
                        app.exit(0);
                    }
                    _ => {}
                })
                .on_tray_icon_event(|tray, event| {
                    if let TrayIconEvent::Click {
                        button: MouseButton::Left,
                        button_state: MouseButtonState::Up,
                        ..
                    } = event
                    {
                        show_and_focus_main(tray.app_handle());
                    }
                });

            if let Some(icon) = app.default_window_icon() {
                tray_builder = tray_builder.icon(icon.clone());
            }
            let _ = tray_builder.build(app);

            // Configure non-focus-stealing overlay styles + capture privacy + snooze on startup
            if let Some(overlay) = handle.get_webview_window("overlay") {
                configure_overlay_no_activate(&overlay);
            }
            apply_capture_protection(&handle, cfg.hide_in_screen_capture);
            let now = now_epoch_ms();
            if is_snoozed_at(cfg.snooze_until_ms, now) {
                if let Some(overlay) = handle.get_webview_window("overlay") {
                    let _ = overlay.hide();
                }
                schedule_auto_wake(&handle, snooze_remaining_ms(cfg.snooze_until_ms, now).max(100));
            } else {
                if cfg.snooze_until_ms > 0 {
                    let mut guard = shared_state.config.lock();
                    guard.snooze_until_ms = 0;
                    let _ = save_config(&guard);
                }
                if cfg.show_flow_bar_always {
                    position_and_resize_overlay(&handle, "resting", true);
                    emit_pill(&handle, PillPayload::from_config(&cfg, "idle"));
                }
            }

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
            start_manual_dictation,
            stop_manual_dictation,
            cancel_dictation,
            hide_overlay,
            show_overlay_preview,
            snooze_overlay,
            wake_overlay,
            save_pill_position,
            reset_pill_position,
            set_hide_in_capture,
            open_main_tab,
            resize_overlay_mode,
            copy_text,
            repaste_text,
            undo_last_paste,
            retranscribe_entry,
            delete_entry,
        ])
        .run(tauri::generate_context!())
        .expect("error while running Sawt Flow desktop application");
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn snooze_expiry_remaining_and_default_15_min_math() {
        let now = 1_700_000_000_000u64;

        // Default fallback 15 minutes when minutes == 0
        let until_default = compute_snooze_until_ms(now, 0, 15);
        assert_eq!(until_default, now + 15 * 60_000);
        assert!(is_snoozed_at(until_default, now));
        assert_eq!(snooze_remaining_ms(until_default, now), 900_000);

        // Both minutes & fallback 0 still guarantees 15 min default
        assert_eq!(compute_snooze_until_ms(now, 0, 0), now + 15 * 60_000);

        // Exact expiry boundary
        assert!(!is_snoozed_at(until_default, until_default));
        assert_eq!(snooze_remaining_ms(until_default, until_default + 5_000), 0);

        // 1-hour explicit snooze
        let until_hour = compute_snooze_until_ms(now, 60, 15);
        assert_eq!(until_hour, now + 3_600_000);
    }

    #[test]
    fn overlay_monitor_clamping_disconnected_fallback_and_bottom_center_anchor() {
        let primary = MonitorBounds {
            x: 0,
            y: 0,
            width: 1920,
            height: 1040,
            scale_factor: 1.0,
        };
        let secondary = MonitorBounds {
            x: 1920,
            y: 0,
            width: 2560,
            height: 1400,
            scale_factor: 1.5,
        };

        // 1. Default bottom-center on primary when no saved position
        let (dx, dy) = resolve_overlay_position(None, 88, 28, 236, 64, &[primary], 0);
        assert_eq!(dx, (1920 - 236) / 2);
        assert_eq!(dy, 1040 - 64 - 12);

        // 2. Saved position on secondary monitor expands symmetrically & stays clamped
        let (sx, sy) = resolve_overlay_position(
            Some((2200, 1300)),
            88,
            28,
            236,
            64,
            &[primary, secondary],
            0,
        );
        assert_eq!(sx, 2200 + (88 - 236) / 2);
        assert_eq!(sy, 1300 + 28 - 64);

        // 3. Disconnected external monitor -> saved coords off-screen fall back to active monitor bottom-center
        let (fx, fy) =
            resolve_overlay_position(Some((2800, 900)), 88, 28, 236, 64, &[primary], 0);
        assert_eq!((fx, fy), (dx, dy));

        // 4. Drag clamping past left/top/right/bottom edges clamps strictly inside monitor bounds
        assert_eq!(
            clamp_dragged_position(-150, -40, 88, 28, &[primary]),
            (0, 0)
        );
        assert_eq!(
            clamp_dragged_position(5000, 2000, 88, 28, &[primary]),
            (1920 - 88, 1040 - 28)
        );
    }

    #[test]
    fn overlay_logical_size_respects_scales_and_menu_floor() {
        assert_eq!(overlay_logical_size("resting", "normal"), (88.0, 28.0));
        assert_eq!(overlay_logical_size("hover", "normal"), (136.0, 44.0));
        assert_eq!(overlay_logical_size("recording", "normal"), (236.0, 64.0));
        assert_eq!(overlay_logical_size("done", "normal"), (272.0, 64.0));
        assert_eq!(overlay_logical_size("menu", "normal"), (248.0, 256.0));
        // Compact menu enforces >= (240, 248) floor so rows never clip
        assert_eq!(overlay_logical_size("menu", "compact"), (240.0, 248.0));
        // Large recording pill scales cleanly
        assert_eq!(overlay_logical_size("recording", "large"), (271.0, 74.0));
    }

    #[test]
    fn overlay_geometry_extreme_i32_bounds_never_panic() {
        let primary = MonitorBounds {
            x: 0,
            y: 0,
            width: 1920,
            height: 1080,
            scale_factor: 1.0,
        };
        let left_neg = MonitorBounds {
            x: -1920,
            y: -1080,
            width: 1920,
            height: 1080,
            scale_factor: 2.0,
        };

        // Extreme i32::MAX / i32::MIN in clamp_dragged_position must never overflow
        assert_eq!(
            clamp_dragged_position(i32::MAX, i32::MAX, 88, 28, &[left_neg]),
            (-88, -28)
        );
        assert_eq!(
            clamp_dragged_position(i32::MIN, i32::MIN, 88, 28, &[primary]),
            (0, 0)
        );
        assert_eq!(
            clamp_dragged_position(i32::MAX, i32::MIN, 88, 28, &[left_neg, primary]),
            (1920 - 88, 0)
        );

        // Extreme i32::MAX / i32::MIN in resolve_overlay_position fall back safely to bottom-center
        let expected_primary = default_bottom_center_position(&primary, 236, 64);
        assert_eq!(
            resolve_overlay_position(Some((i32::MAX, i32::MAX)), 88, 28, 236, 64, &[primary], 0),
            expected_primary
        );
        assert_eq!(
            resolve_overlay_position(Some((i32::MIN, i32::MIN)), 88, 28, 236, 64, &[primary], 0),
            expected_primary
        );
    }

    #[test]
    fn overlay_mixed_dpi_saved_monitor_uses_saved_monitor_scale_factor() {
        let primary_hidpi = MonitorBounds {
            x: 0,
            y: 0,
            width: 3840,
            height: 2160,
            scale_factor: 2.0,
        };
        let secondary_1x = MonitorBounds {
            x: 3840,
            y: 0,
            width: 1920,
            height: 1080,
            scale_factor: 1.0,
        };

        // Active monitor is 200% primary (idx 0), but saved resting anchor is on 100% secondary
        let (x, y) = resolve_overlay_position_for_logical_sizes(
            Some((4400, 900)),
            88.0,
            28.0,
            236.0,
            64.0,
            &[primary_hidpi, secondary_1x],
            0,
        );
        // Must expand using secondary's 1.0x scale: 4400 + (88 - 236)/2 = 4326, 900 + 28 - 64 = 864
        assert_eq!((x, y), (4326, 864));

        // Dragging back from recording mode on secondary uses secondary's 1.0x scale to recover resting anchor
        let (rest_x, rest_y) = convert_dragged_to_resting_anchor(
            4326,
            864,
            "recording",
            "normal",
            &[primary_hidpi, secondary_1x],
        );
        assert_eq!((rest_x, rest_y), (4400, 900));
    }
}

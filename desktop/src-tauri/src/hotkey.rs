use std::sync::atomic::{AtomicBool, Ordering};
use std::sync::Arc;
use tauri::{AppHandle, Manager};
use tauri_plugin_global_shortcut::{GlobalShortcutExt, ShortcutState};

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum HotkeyAction {
    ToggleDictation,
    HoldStart,
    HoldStop,
    RePasteLast,
    UndoLast,
}

#[derive(Default)]
pub struct HotkeyFlags {
    pub ctrl_win_enabled: AtomicBool,
    pub hold_mode: AtomicBool,
}

pub fn register_shortcuts<F>(
    app: &AppHandle,
    hotkey: &str,
    trigger_mode: &str,
    flags: Arc<HotkeyFlags>,
    on_action: F,
) -> anyhow::Result<()>
where
    F: Fn(HotkeyAction) + Send + Sync + 'static,
{
    let cb = Arc::new(on_action);
    let use_ctrl_win = hotkey.eq_ignore_ascii_case("Ctrl+Win");
    flags.ctrl_win_enabled.store(use_ctrl_win, Ordering::SeqCst);
    flags
        .hold_mode
        .store(trigger_mode.eq_ignore_ascii_case("hold"), Ordering::SeqCst);

    // Unregister previous standard shortcuts cleanly before re-registering
    let gs = app.global_shortcut();
    let _ = gs.unregister_all();

    // 1. Always register global Recovery shortcuts: Re-Paste (Ctrl+Shift+V) & Undo (Ctrl+Alt+Z)
    {
        let cb_repaste = cb.clone();
        let _ = gs.on_shortcut("CommandOrControl+Shift+V", move |_app, _sc, ev| {
            if ev.state() == ShortcutState::Pressed {
                cb_repaste(HotkeyAction::RePasteLast);
            }
        });
    }
    {
        let cb_undo = cb.clone();
        let _ = gs.on_shortcut("CommandOrControl+Alt+Z", move |_app, _sc, ev| {
            if ev.state() == ShortcutState::Pressed {
                cb_undo(HotkeyAction::UndoLast);
            }
        });
    }

    // 2. Register standard OS global shortcut when not using Windows modifier-only Ctrl+Win
    if !use_ctrl_win {
        let accel = match hotkey {
            "Alt+Space" => "Alt+Space",
            "Ctrl+Shift+Space" => "CommandOrControl+Shift+Space",
            _ => "CommandOrControl+Space",
        };
        let is_hold = trigger_mode.eq_ignore_ascii_case("hold");
        let cb_main = cb.clone();
        let _ = gs.on_shortcut(accel, move |_app, _sc, ev| {
            if is_hold {
                match ev.state() {
                    ShortcutState::Pressed => cb_main(HotkeyAction::HoldStart),
                    ShortcutState::Released => cb_main(HotkeyAction::HoldStop),
                }
            } else if ev.state() == ShortcutState::Pressed {
                cb_main(HotkeyAction::ToggleDictation);
            }
        });
    } else {
        // On non-Windows OSes, bind CommandOrControl+Space as fallback when Ctrl+Win is selected
        #[cfg(not(target_os = "windows"))]
        {
            let is_hold = trigger_mode.eq_ignore_ascii_case("hold");
            let cb_main = cb.clone();
            let _ = gs.on_shortcut("CommandOrControl+Space", move |_app, _sc, ev| {
                if is_hold {
                    match ev.state() {
                        ShortcutState::Pressed => cb_main(HotkeyAction::HoldStart),
                        ShortcutState::Released => cb_main(HotkeyAction::HoldStop),
                    }
                } else if ev.state() == ShortcutState::Pressed {
                    cb_main(HotkeyAction::ToggleDictation);
                }
            });
        }
    }

    let _ = app.state::<Arc<HotkeyFlags>>();
    Ok(())
}

/// Start native Windows WH_KEYBOARD_LL hook thread for Wispr-Flow-style `Ctrl + Win`
/// (supports both Toggle 2-press and Hold-to-Talk, with clean Start Menu suppression).
#[cfg(target_os = "windows")]
pub fn start_windows_ctrl_win_hook<F>(flags: Arc<HotkeyFlags>, on_action: F)
where
    F: Fn(HotkeyAction) + Send + Sync + 'static,
{
    use std::sync::{mpsc, OnceLock};
    use windows_sys::Win32::Foundation::{LPARAM, LRESULT, WPARAM};
    use windows_sys::Win32::UI::Input::KeyboardAndMouse::{
        keybd_event, GetAsyncKeyState, KEYEVENTF_KEYUP, VK_LCONTROL, VK_LWIN, VK_RCONTROL, VK_RWIN,
    };
    use windows_sys::Win32::UI::WindowsAndMessaging::{
        CallNextHookEx, DispatchMessageW, GetMessageW, SetWindowsHookExW, TranslateMessage,
        KBDLLHOOKSTRUCT, MSG, WH_KEYBOARD_LL, WM_KEYDOWN, WM_KEYUP, WM_SYSKEYDOWN, WM_SYSKEYUP,
    };

    const LLKHF_INJECTED_FLAG: u32 = 0x0000_0010;

    struct HookState {
        flags: Arc<HotkeyFlags>,
        tx: mpsc::Sender<HotkeyAction>,
        ctrl_down: AtomicBool,
        win_down: AtomicBool,
        combo_active: AtomicBool,
    }

    static HOOK_STATE: OnceLock<HookState> = OnceLock::new();
    let (tx, rx) = mpsc::channel::<HotkeyAction>();
    if HOOK_STATE
        .set(HookState {
            flags,
            tx,
            ctrl_down: AtomicBool::new(false),
            win_down: AtomicBool::new(false),
            combo_active: AtomicBool::new(false),
        })
        .is_err()
    {
        return;
    }

    // Dedicated worker thread executes dictation callbacks off the WH_KEYBOARD_LL hook thread
    // so Windows never triggers LowLevelHooksTimeout (~300ms) and never silently unhooks Ctrl+Win.
    std::thread::spawn(move || {
        while let Ok(action) = rx.recv() {
            on_action(action);
        }
    });

    unsafe extern "system" fn ll_keyboard_proc(
        code: i32,
        wparam: WPARAM,
        lparam: LPARAM,
    ) -> LRESULT {
        if code >= 0 {
            if let Some(st) = HOOK_STATE.get() {
                if st.flags.ctrl_win_enabled.load(Ordering::Relaxed) {
                    let kb = &*(lparam as *const KBDLLHOOKSTRUCT);
                    // Ignore our own synthetic keybd_event / enigo Ctrl+V / Ctrl+Z events
                    if (kb.flags & LLKHF_INJECTED_FLAG) == 0 {
                        let vk = kb.vkCode as u16;
                        let is_down =
                            wparam as u32 == WM_KEYDOWN || wparam as u32 == WM_SYSKEYDOWN;
                        let is_up = wparam as u32 == WM_KEYUP || wparam as u32 == WM_SYSKEYUP;

                        if vk == VK_LCONTROL || vk == VK_RCONTROL {
                            if is_down {
                                st.ctrl_down.store(true, Ordering::SeqCst);
                                // Resync Win state in case a previous Win-up happened in UAC/lock screen
                                let win_now = (GetAsyncKeyState(VK_LWIN as i32) as u16 & 0x8000) != 0
                                    || (GetAsyncKeyState(VK_RWIN as i32) as u16 & 0x8000) != 0;
                                st.win_down.store(win_now, Ordering::SeqCst);
                            } else if is_up {
                                st.ctrl_down.store(false, Ordering::SeqCst);
                            }
                        } else if vk == VK_LWIN || vk == VK_RWIN {
                            if is_down {
                                st.win_down.store(true, Ordering::SeqCst);
                                let ctrl_now = (GetAsyncKeyState(VK_LCONTROL as i32) as u16 & 0x8000) != 0
                                    || (GetAsyncKeyState(VK_RCONTROL as i32) as u16 & 0x8000) != 0;
                                st.ctrl_down.store(ctrl_now, Ordering::SeqCst);
                            } else if is_up {
                                st.win_down.store(false, Ordering::SeqCst);
                            }
                        }

                        let both_now = st.ctrl_down.load(Ordering::SeqCst)
                            && st.win_down.load(Ordering::SeqCst);
                        let was_active = st.combo_active.load(Ordering::SeqCst);

                        if both_now && !was_active {
                            st.combo_active.store(true, Ordering::SeqCst);
                            // Suppress Windows Start Menu popup on Win key release
                            keybd_event(0xFF, 0, KEYEVENTF_KEYUP, 0);
                            let action = if st.flags.hold_mode.load(Ordering::Relaxed) {
                                HotkeyAction::HoldStart
                            } else {
                                HotkeyAction::ToggleDictation
                            };
                            let _ = st.tx.send(action);
                        } else if !both_now && was_active {
                            st.combo_active.store(false, Ordering::SeqCst);
                            if st.flags.hold_mode.load(Ordering::Relaxed) {
                                let _ = st.tx.send(HotkeyAction::HoldStop);
                            }
                        }
                    }
                }
            }
        }
        CallNextHookEx(std::ptr::null_mut(), code, wparam, lparam)
    }

    std::thread::spawn(move || unsafe {
        let hook =
            SetWindowsHookExW(WH_KEYBOARD_LL, Some(ll_keyboard_proc), std::ptr::null_mut(), 0);
        if hook.is_null() {
            eprintln!("[sawt-hotkey] Failed to install Windows WH_KEYBOARD_LL hook");
            return;
        }
        let mut msg: MSG = std::mem::zeroed();
        while GetMessageW(&mut msg, std::ptr::null_mut(), 0, 0) > 0 {
            TranslateMessage(&msg);
            DispatchMessageW(&msg);
        }
    });
}

#[cfg(not(target_os = "windows"))]
pub fn start_windows_ctrl_win_hook<F>(_flags: Arc<HotkeyFlags>, _on_action: F)
where
    F: Fn(HotkeyAction) + Send + Sync + 'static,
{
    // Windows-only low-level modifier hook; macOS/Linux use global-shortcut plugin.
}

use arboard::Clipboard;
use enigo::{Direction, Enigo, Key, Keyboard, Settings};
use std::thread;
use std::time::Duration;

pub fn copy_to_clipboard(text: &str) -> anyhow::Result<()> {
    let mut cb = Clipboard::new()?;
    cb.set_text(text.to_string())?;
    Ok(())
}

/// Snapshot clipboard -> write text -> simulate OS paste (Ctrl+V / Cmd+V) -> optionally restore previous clipboard.
pub fn paste_into_active_window(text: &str, restore_clipboard: bool) -> anyhow::Result<()> {
    let mut cb = Clipboard::new()?;
    let previous = if restore_clipboard {
        cb.get_text().ok()
    } else {
        None
    };

    cb.set_text(text.to_string())?;
    thread::sleep(Duration::from_millis(45));

    send_paste_shortcut()?;

    if let Some(prev_text) = previous {
        thread::sleep(Duration::from_millis(180));
        if let Ok(mut cb2) = Clipboard::new() {
            let _ = cb2.set_text(prev_text);
        }
    }
    Ok(())
}

/// Trigger OS Undo (Ctrl+Z / Cmd+Z) in the active window (layout-independent for Arabic/English keyboards).
pub fn undo_in_active_window() -> anyhow::Result<()> {
    thread::sleep(Duration::from_millis(40));
    let mut enigo = Enigo::new(&Settings::default())
        .map_err(|e| anyhow::anyhow!("Input simulator unavailable: {e:?}"))?;

    #[cfg(target_os = "macos")]
    let (modifier, key_z) = (Key::Meta, Key::Other(6)); // kVK_ANSI_Z
    #[cfg(target_os = "windows")]
    let (modifier, key_z) = (Key::Control, Key::Z); // VK_Z (works under Arabic layout)
    #[cfg(not(any(target_os = "macos", target_os = "windows")))]
    let (modifier, key_z) = (Key::Control, Key::Unicode('z'));

    enigo
        .key(modifier, Direction::Press)
        .map_err(|e| anyhow::anyhow!("Undo modifier press failed: {e:?}"))?;
    enigo
        .key(key_z, Direction::Click)
        .map_err(|e| anyhow::anyhow!("Undo key failed: {e:?}"))?;
    enigo
        .key(modifier, Direction::Release)
        .map_err(|e| anyhow::anyhow!("Undo modifier release failed: {e:?}"))?;
    Ok(())
}

fn send_paste_shortcut() -> anyhow::Result<()> {
    let mut enigo = Enigo::new(&Settings::default())
        .map_err(|e| anyhow::anyhow!("Input simulator unavailable: {e:?}"))?;

    #[cfg(target_os = "macos")]
    let (modifier, key_v) = (Key::Meta, Key::Other(9)); // kVK_ANSI_V
    #[cfg(target_os = "windows")]
    let (modifier, key_v) = (Key::Control, Key::V); // VK_V (works under Arabic layout)
    #[cfg(not(any(target_os = "macos", target_os = "windows")))]
    let (modifier, key_v) = (Key::Control, Key::Unicode('v'));

    enigo
        .key(modifier, Direction::Press)
        .map_err(|e| anyhow::anyhow!("Paste modifier press failed: {e:?}"))?;
    enigo
        .key(key_v, Direction::Click)
        .map_err(|e| anyhow::anyhow!("Paste key failed: {e:?}"))?;
    enigo
        .key(modifier, Direction::Release)
        .map_err(|e| anyhow::anyhow!("Paste modifier release failed: {e:?}"))?;
    Ok(())
}

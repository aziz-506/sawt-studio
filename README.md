**English** · [العربية](README.ar.md)

# Sawt Flow

[![Sawt Flow launch film](docs/showcase/launch.webp)](https://cdn.jsdelivr.net/gh/aziz-506/sawt-studio@7622b662e74466d58040bc732fe2221f307762fd/docs/showcase/launch.mp4)

**[Watch with sound · 30 seconds](https://cdn.jsdelivr.net/gh/aziz-506/sawt-studio@7622b662e74466d58040bc732fe2221f307762fd/docs/showcase/launch.mp4)** · [Vertical video](https://cdn.jsdelivr.net/gh/aziz-506/sawt-studio@7622b662e74466d58040bc732fe2221f307762fd/docs/showcase/launch-vertical.mp4)

**Dictate into the field you’re using.** Keep your Android keyboard or use Ctrl + Win on Windows. The current previews transcribe speech on your device with [Telegram TinyASR](https://huggingface.co/TelegramMessenger/TinyASR).

[Download v1.6.0](https://github.com/aziz-506/sawt-studio/releases/tag/v1.6.0) · [Transcribe files](#sawt-studio) · [Contribute](CONTRIBUTING.md)

> **Private previews** · The guide below covers Android Beta 23 and Windows Beta 19. The public source and v1.6.0 downloads are earlier builds.

## Dictate in the middle of a sentence

Put the cursor after “tomorrow” in “Meet me tomorrow at the office.” Say **at nine** and confirm. The result is “Meet me tomorrow **at nine** at the office.” Select a phrase first to replace it.

### Android 8+ · ARM64 · Beta 23

1. In **Settings → Keyboard**, enable **Insert at the cursor**. Android Accessibility lets Sawt Flow read and edit the active field. Choose manual copy if you prefer to keep this access off.
2. Tap the floating button, wait for the waveform and speak. Switch apps if needed. Focus the destination with the keyboard open, then tap ✓. Tap × to cancel.
3. If Sawt cannot confirm the insertion, **Copy** is available for **15 seconds**. Check the field before pasting to avoid duplicates.

**After a restart** · Enable **Run in background** once. The button can return after the first unlock. In keyboard-only mode, focus a text field. Tap the button and wait for the listening cue. Startup keeps the microphone off.

If the button stays hidden, check Accessibility and **Battery settings**. After a force-stop, reopen Sawt Flow.

Drag the button up or down either edge. Under Settings, adjust the button and recording controls separately. With history on, Home shows your most recent saved text and a seven-day word count.

<details>
<summary>See Android Home, insertion settings and the personal dictionary</summary>

<p>
  <img src="docs/showcase/android.png" width="30%" alt="Latest dictation and word count">
  <img src="docs/showcase/settings.png" width="30%" alt="Cursor insertion, transparency and size settings">
  <img src="docs/showcase/words.png" width="30%" alt="Dictionary sync and local learning">
</p>

</details>

### Windows 10/11 · x64 · Beta 19

Enable **Start with Windows** in Settings to launch Sawt Flow in the system tray at sign-in. The microphone stays off until you dictate. After sleep or unlock, Sawt refreshes the floating button and resets the shortcut state.

| To | Shortcut |
| --- | --- |
| Dictate a short phrase | Hold <kbd>Ctrl</kbd> + <kbd>Win</kbd> and release to insert |
| Speak hands-free | Press the pair twice within half a second, then once to finish |
| Cancel | <kbd>Esc</kbd> |

With history enabled, Home shows your latest dictation and a seven-day word count. In History, select a word and choose **Correct selection** to save its spelling for future dictations.

[View the Windows home screen](docs/showcase/windows.png)

### Your words, on both devices

Save corrections and snippets in **Dictionary**. Create a sync file on Android, open it on Windows and sync the edited device first. Once the file reaches the second device, sync there. Keep the file private because it contains readable words and snippets.

Audio backups are opt-in. History and recordings stay on their original device. Both apps can use frequent words from local history as optional recognition hints. These hints stay on each device. Mixed Arabic and English is experimental. Review names, numbers and technical terms.

## Sawt Studio

Transcribe audio files locally and export TXT, SRT, VTT or JSON. Install Python 3.11+ and FFmpeg, then run these commands in a virtual environment.

```sh
pip install "git+https://github.com/aziz-506/sawt-studio.git"
sawt-ui
```

Open [the local studio](http://127.0.0.1:7860). For file transcription, choose [Nano](https://huggingface.co/aziz506/sawt-transcribe-2.0-nano) or [Full](https://huggingface.co/aziz506/sawt-transcribe-2.0).

[Apache 2.0 license](LICENSE) · [Third-party notices](NOTICE)

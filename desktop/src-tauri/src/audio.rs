use crate::vault::resample_to_16k;
use cpal::traits::{DeviceTrait, HostTrait, StreamTrait};
use parking_lot::Mutex;
use std::sync::atomic::{AtomicBool, Ordering};
use std::sync::Arc;
use std::thread;
use std::time::{Duration, Instant};

pub struct AudioCapture {
    recording: Arc<AtomicBool>,
    buffer: Arc<Mutex<Vec<f32>>>,
    sample_rate: Arc<Mutex<u32>>,
    started_at: Arc<Mutex<Option<Instant>>>,
    worker: Mutex<Option<thread::JoinHandle<()>>>,
}

impl AudioCapture {
    pub fn new() -> Self {
        Self {
            recording: Arc::new(AtomicBool::new(false)),
            buffer: Arc::new(Mutex::new(Vec::new())),
            sample_rate: Arc::new(Mutex::new(16_000)),
            started_at: Arc::new(Mutex::new(None)),
            worker: Mutex::new(None),
        }
    }

    pub fn is_recording(&self) -> bool {
        self.recording.load(Ordering::SeqCst)
    }

    pub fn start<F>(&self, on_level: F) -> anyhow::Result<()>
    where
        F: Fn(f32, f64) + Send + Sync + 'static,
    {
        if self.is_recording() {
            return Ok(());
        }
        if let Some(prev) = self.worker.lock().take() {
            let _ = prev.join();
        }
        self.buffer.lock().clear();
        self.recording.store(true, Ordering::SeqCst);
        let now = Instant::now();
        *self.started_at.lock() = Some(now);

        let recording = self.recording.clone();
        let buffer = self.buffer.clone();
        let sample_rate_ref = self.sample_rate.clone();
        let level_cb = Arc::new(on_level);

        let (tx, rx) = std::sync::mpsc::channel::<Result<(), String>>();

        let handle = thread::spawn(move || {
            let host = cpal::default_host();
            let Some(device) = host.default_input_device() else {
                recording.store(false, Ordering::SeqCst);
                let _ = tx.send(Err("No default microphone device found".to_string()));
                return;
            };

            let supported = match device.default_input_config() {
                Ok(c) => c,
                Err(e) => {
                    recording.store(false, Ordering::SeqCst);
                    let _ = tx.send(Err(format!("Microphone config error: {e}")));
                    return;
                }
            };

            let channels = supported.channels().max(1) as usize;
            let sr = supported.sample_rate().0;
            *sample_rate_ref.lock() = sr;
            let sample_format = supported.sample_format();
            let stream_config: cpal::StreamConfig = supported.into();

            let buf_cb = buffer.clone();
            let lvl_cb = level_cb.clone();
            let last_emit = Arc::new(Mutex::new(Instant::now()));

            let push_mono = move |mono: Vec<f32>| {
                if mono.is_empty() {
                    return;
                }
                let rms = (mono.iter().map(|s| s * s).sum::<f32>() / mono.len() as f32).sqrt();
                buf_cb.lock().extend_from_slice(&mono);
                let mut last = last_emit.lock();
                if last.elapsed() >= Duration::from_millis(45) {
                    *last = Instant::now();
                    let norm = (rms * 6.5).clamp(0.0, 1.0);
                    lvl_cb(norm, now.elapsed().as_secs_f64());
                }
            };

            let err_fn = |err| {
                eprintln!("[sawt-audio] stream error: {err}");
            };

            let stream_res = match sample_format {
                cpal::SampleFormat::F32 => {
                    let cb = push_mono.clone();
                    device.build_input_stream(
                        &stream_config,
                        move |data: &[f32], _| {
                            let mono: Vec<f32> = data
                                .chunks(channels)
                                .map(|c| c.iter().sum::<f32>() / c.len() as f32)
                                .collect();
                            cb(mono);
                        },
                        err_fn,
                        None,
                    )
                }
                cpal::SampleFormat::F64 => {
                    let cb = push_mono.clone();
                    device.build_input_stream(
                        &stream_config,
                        move |data: &[f64], _| {
                            let mono: Vec<f32> = data
                                .chunks(channels)
                                .map(|c| {
                                    (c.iter().sum::<f64>() / c.len() as f64) as f32
                                })
                                .collect();
                            cb(mono);
                        },
                        err_fn,
                        None,
                    )
                }
                cpal::SampleFormat::I16 => {
                    let cb = push_mono.clone();
                    device.build_input_stream(
                        &stream_config,
                        move |data: &[i16], _| {
                            let mono: Vec<f32> = data
                                .chunks(channels)
                                .map(|c| {
                                    c.iter().map(|&s| s as f32 / 32768.0).sum::<f32>()
                                        / c.len() as f32
                                })
                                .collect();
                            cb(mono);
                        },
                        err_fn,
                        None,
                    )
                }
                cpal::SampleFormat::I32 => {
                    let cb = push_mono.clone();
                    device.build_input_stream(
                        &stream_config,
                        move |data: &[i32], _| {
                            let mono: Vec<f32> = data
                                .chunks(channels)
                                .map(|c| {
                                    c.iter().map(|&s| s as f32 / 2_147_483_648.0).sum::<f32>()
                                        / c.len() as f32
                                })
                                .collect();
                            cb(mono);
                        },
                        err_fn,
                        None,
                    )
                }
                cpal::SampleFormat::U16 => {
                    let cb = push_mono.clone();
                    device.build_input_stream(
                        &stream_config,
                        move |data: &[u16], _| {
                            let mono: Vec<f32> = data
                                .chunks(channels)
                                .map(|c| {
                                    c.iter()
                                        .map(|&s| (s as f32 - 32768.0) / 32768.0)
                                        .sum::<f32>()
                                        / c.len() as f32
                                })
                                .collect();
                            cb(mono);
                        },
                        err_fn,
                        None,
                    )
                }
                cpal::SampleFormat::U32 => {
                    let cb = push_mono.clone();
                    device.build_input_stream(
                        &stream_config,
                        move |data: &[u32], _| {
                            let mono: Vec<f32> = data
                                .chunks(channels)
                                .map(|c| {
                                    c.iter()
                                        .map(|&s| (s as f64 - 2_147_483_648.0) as f32 / 2_147_483_648.0)
                                        .sum::<f32>()
                                        / c.len() as f32
                                })
                                .collect();
                            cb(mono);
                        },
                        err_fn,
                        None,
                    )
                }
                cpal::SampleFormat::I8 => {
                    let cb = push_mono.clone();
                    device.build_input_stream(
                        &stream_config,
                        move |data: &[i8], _| {
                            let mono: Vec<f32> = data
                                .chunks(channels)
                                .map(|c| {
                                    c.iter().map(|&s| s as f32 / 128.0).sum::<f32>()
                                        / c.len() as f32
                                })
                                .collect();
                            cb(mono);
                        },
                        err_fn,
                        None,
                    )
                }
                cpal::SampleFormat::U8 => {
                    let cb = push_mono.clone();
                    device.build_input_stream(
                        &stream_config,
                        move |data: &[u8], _| {
                            let mono: Vec<f32> = data
                                .chunks(channels)
                                .map(|c| {
                                    c.iter().map(|&s| (s as f32 - 128.0) / 128.0).sum::<f32>()
                                        / c.len() as f32
                                })
                                .collect();
                            cb(mono);
                        },
                        err_fn,
                        None,
                    )
                }
                other => {
                    recording.store(false, Ordering::SeqCst);
                    let _ = tx.send(Err(format!("Unsupported mic sample format: {other:?}")));
                    return;
                }
            };

            let stream = match stream_res {
                Ok(s) => s,
                Err(e) => {
                    recording.store(false, Ordering::SeqCst);
                    let _ = tx.send(Err(format!("Failed to open mic stream: {e}")));
                    return;
                }
            };

            if let Err(e) = stream.play() {
                recording.store(false, Ordering::SeqCst);
                let _ = tx.send(Err(format!("Failed to start mic stream: {e}")));
                return;
            }

            let _ = tx.send(Ok(()));

            while recording.load(Ordering::SeqCst) {
                thread::sleep(Duration::from_millis(25));
            }
            drop(stream);
        });

        *self.worker.lock() = Some(handle);
        match rx.recv_timeout(Duration::from_secs(3)) {
            Ok(Ok(())) => Ok(()),
            Ok(Err(msg)) => Err(anyhow::anyhow!(msg)),
            Err(_) => {
                self.recording.store(false, Ordering::SeqCst);
                Err(anyhow::anyhow!("Timed out opening microphone"))
            }
        }
    }

    pub fn stop(&self) -> (Vec<f32>, f64) {
        self.recording.store(false, Ordering::SeqCst);
        if let Some(handle) = self.worker.lock().take() {
            let _ = handle.join();
        }
        let raw = std::mem::take(&mut *self.buffer.lock());
        let sr = *self.sample_rate.lock();
        let pcm16k = resample_to_16k(&raw, sr);
        let duration = pcm16k.len() as f64 / 16_000.0;
        (pcm16k, duration)
    }

    pub fn cancel(&self) {
        self.recording.store(false, Ordering::SeqCst);
        if let Some(handle) = self.worker.lock().take() {
            let _ = handle.join();
        }
        self.buffer.lock().clear();
    }
}

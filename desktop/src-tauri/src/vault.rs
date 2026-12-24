use crate::config::app_data_dir;
use chrono::Utc;
use serde::{Deserialize, Serialize};
use std::fs;
use std::path::{Path, PathBuf};
use uuid::Uuid;

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct WordStamp {
    pub text: String,
    pub start: f64,
    pub end: f64,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct DictationEntry {
    pub id: String,
    pub text: String,
    pub created_at: String,
    pub duration_sec: f64,
    pub elapsed_sec: f64,
    pub model_id: String,
    pub language: String,
    pub style: String,
    pub pasted: bool,
    pub audio_path: Option<String>,
    pub words: Vec<WordStamp>,
}

pub struct DictationVault {
    history_path: PathBuf,
    recordings_dir: PathBuf,
    entries: Vec<DictationEntry>,
}

impl DictationVault {
    pub fn open() -> Self {
        let root = app_data_dir();
        let recordings_dir = root.join("recordings");
        let _ = fs::create_dir_all(&recordings_dir);
        let history_path = root.join("history.json");

        let entries = fs::read_to_string(&history_path)
            .ok()
            .and_then(|s| serde_json::from_str::<Vec<DictationEntry>>(&s).ok())
            .unwrap_or_default();

        Self {
            history_path,
            recordings_dir,
            entries,
        }
    }

    pub fn recordings_dir(&self) -> &Path {
        &self.recordings_dir
    }

    pub fn list(&self) -> Vec<DictationEntry> {
        self.entries.clone()
    }

    pub fn latest(&self) -> Option<DictationEntry> {
        self.entries.first().cloned()
    }

    pub fn get(&self, id: &str) -> Option<DictationEntry> {
        self.entries.iter().find(|e| e.id == id).cloned()
    }

    pub fn add_entry(
        &mut self,
        text: String,
        duration_sec: f64,
        elapsed_sec: f64,
        model_id: String,
        language: String,
        style: String,
        pasted: bool,
        audio_path: Option<String>,
        words: Vec<WordStamp>,
    ) -> DictationEntry {
        let entry = DictationEntry {
            id: Uuid::new_v4().to_string(),
            text,
            created_at: Utc::now().to_rfc3339(),
            duration_sec,
            elapsed_sec,
            model_id,
            language,
            style,
            pasted,
            audio_path,
            words,
        };
        self.entries.insert(0, entry.clone());
        // Keep the latest 250 dictations safely stored locally
        if self.entries.len() > 250 {
            let removed = self.entries.split_off(250);
            for old in removed {
                if let Some(path) = old.audio_path {
                    let _ = fs::remove_file(path);
                }
            }
        }
        let _ = self.persist();
        entry
    }

    pub fn update_text(&mut self, id: &str, text: String, words: Vec<WordStamp>, model_id: String, elapsed_sec: f64) -> Option<DictationEntry> {
        let mut updated = None;
        for entry in &mut self.entries {
            if entry.id == id {
                entry.text = text;
                entry.words = words;
                entry.model_id = model_id;
                entry.elapsed_sec = elapsed_sec;
                updated = Some(entry.clone());
                break;
            }
        }
        if updated.is_some() {
            let _ = self.persist();
        }
        updated
    }

    pub fn delete(&mut self, id: &str) -> bool {
        if let Some(pos) = self.entries.iter().position(|e| e.id == id) {
            let entry = self.entries.remove(pos);
            if let Some(path) = entry.audio_path {
                let _ = fs::remove_file(path);
            }
            let _ = self.persist();
            return true;
        }
        false
    }

    pub fn save_wav_16k(&self, pcm: &[f32]) -> anyhow::Result<String> {
        let filename = format!("rec_{}.wav", Uuid::new_v4().simple());
        let path = self.recordings_dir.join(filename);
        let spec = hound::WavSpec {
            channels: 1,
            sample_rate: 16_000,
            bits_per_sample: 16,
            sample_format: hound::SampleFormat::Int,
        };
        let mut writer = hound::WavWriter::create(&path, spec)?;
        for &s in pcm {
            let clamped = s.clamp(-1.0, 1.0);
            writer.write_sample((clamped * 32767.0) as i16)?;
        }
        writer.finalize()?;
        Ok(path.to_string_lossy().to_string())
    }

    pub fn load_wav_16k(path: &str) -> anyhow::Result<Vec<f32>> {
        let mut reader = hound::WavReader::open(path)?;
        let spec = reader.spec();
        let channels = spec.channels.max(1) as usize;
        let raw_mono: Vec<f32> = match spec.sample_format {
            hound::SampleFormat::Int => {
                let max_val = (1_i64 << (spec.bits_per_sample.saturating_sub(1))) as f32;
                let samples: Vec<f32> = reader
                    .samples::<i32>()
                    .filter_map(|s| s.ok())
                    .map(|v| (v as f32) / max_val)
                    .collect();
                samples
                    .chunks(channels)
                    .map(|c| c.iter().sum::<f32>() / c.len() as f32)
                    .collect()
            }
            hound::SampleFormat::Float => {
                let samples: Vec<f32> = reader.samples::<f32>().filter_map(|s| s.ok()).collect();
                samples
                    .chunks(channels)
                    .map(|c| c.iter().sum::<f32>() / c.len() as f32)
                    .collect()
            }
        };
        Ok(resample_to_16k(&raw_mono, spec.sample_rate))
    }

    fn persist(&self) -> anyhow::Result<()> {
        let json = serde_json::to_string_pretty(&self.entries)?;
        fs::write(&self.history_path, json)?;
        Ok(())
    }
}

pub fn resample_to_16k(input: &[f32], src_rate: u32) -> Vec<f32> {
    if input.is_empty() || src_rate == 16_000 || src_rate == 0 {
        return input.to_vec();
    }
    let ratio = src_rate as f64 / 16_000.0;
    let out_len = ((input.len() as f64) / ratio).round().max(1.0) as usize;
    let mut out = Vec::with_capacity(out_len);
    for i in 0..out_len {
        let src_pos = (i as f64) * ratio;
        let idx = src_pos.floor() as usize;
        let frac = (src_pos - idx as f64) as f32;
        let s0 = input.get(idx).copied().unwrap_or(0.0);
        let s1 = input.get(idx + 1).copied().unwrap_or(s0);
        out.push(s0 + (s1 - s0) * frac);
    }
    out
}

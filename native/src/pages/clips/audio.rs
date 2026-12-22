// Clip audio: WASAPI process loopback, so the game's sound is its own track (no Spotify or Discord in it unless you
// want them: "Other apps" is the same capture with the game excluded), plus the default microphone. Every source is
// 48 kHz stereo f32. One writer paces all of them against the wall clock and feeds ffmpeg 6 interleaved channels
// (game L R, other L R, mic L R): a source with nothing to say gets silence, one that runs ahead is trimmed, so sample N
// always belongs at t0 + N/48000 and the picture (anchored to the same t0) stays in sync for hours.
use std::collections::VecDeque;
use std::io::Write;
use std::sync::atomic::{AtomicBool, Ordering};
use std::sync::{Arc, Mutex};
use std::time::{Duration, Instant};

pub const RATE: u64 = 48_000;
pub const CHANNELS: usize = 6;
type Queue = Arc<Mutex<VecDeque<f32>>>;

#[derive(Clone, Copy, PartialEq)]
pub enum Source { Game, Others, Mic }

/// Runs one capture into `q` until `stop`. An error (the headset was unplugged) ends only this source: start() opens it again.
fn capture(src: Source, pid: u32, q: &Queue, stop: &AtomicBool) -> Result<(), String> {
    use wasapi::*;
    let _ = initialize_mta();
    let fmt = WaveFormat::new(32, 32, SampleType::Float, RATE as usize, 2, None);
    let mut client = match src {
        Source::Game => AudioClient::new_application_loopback_client(pid, true).map_err(|e| e.to_string())?,
        Source::Others => AudioClient::new_application_loopback_client(pid, false).map_err(|e| e.to_string())?,
        Source::Mic => DeviceEnumerator::new().and_then(|e| e.get_default_device(Direction::Capture)).and_then(|d| d.get_iaudioclient()).map_err(|e| e.to_string())?,
    };
    let mode = StreamMode::EventsShared { autoconvert: true, buffer_duration_hns: 200_000 };
    client.initialize_client(&fmt, Direction::Capture, mode, None).map_err(|e| e.to_string())?;
    let ev = client.set_get_eventhandle().map_err(|e| e.to_string())?;
    let cap = client.get_audiocaptureclient().map_err(|e| e.to_string())?;
    client.start_stream().map_err(|e| e.to_string())?;
    let mut raw: VecDeque<u8> = VecDeque::new();
    while !stop.load(Ordering::Relaxed) {
        let _ = ev.wait_for_event(100); // no event = nothing playing; keep waiting
        loop {
            match cap.get_next_packet_size() { Ok(Some(n)) if n > 0 => {} Ok(_) => break, Err(e) => return Err(e.to_string()) }
            cap.read_from_device_to_deque(&mut raw).map_err(|e| e.to_string())?;
        }
        if raw.len() >= 4 {
            let n = raw.len() / 4 * 4;
            let bytes: Vec<u8> = raw.drain(..n).collect();
            let mut g = q.lock().unwrap();
            g.extend(bytes.chunks_exact(4).map(|b| f32::from_le_bytes([b[0], b[1], b[2], b[3]])));
        }
    }
    let _ = client.stop_stream();
    Ok(())
}

pub struct Audio { stop: Arc<AtomicBool>, pub errors: Arc<Mutex<Vec<String>>> }
impl Drop for Audio { fn drop(&mut self) { self.stop.store(true, Ordering::Relaxed); } }

/// Starts the sources and the paced writer into `out` (ffmpeg's stdin). `t0` = the instant sample 0 belongs to.
pub fn start(pid: u32, sources: &[Source], mut out: impl Write + Send + 'static, t0: Instant) -> Audio {
    let stop = Arc::new(AtomicBool::new(false));
    let errors = Arc::new(Mutex::new(Vec::new()));
    let mut queues: [Option<Queue>; 3] = [None, None, None];
    for &s in sources {
        let q: Queue = Arc::default();
        queues[s as usize] = Some(q.clone());
        let (st, er) = (stop.clone(), errors.clone());
        std::thread::Builder::new().name("orbit-clip-audio".into()).spawn(move || {
            while let Err(e) = capture(s, pid, &q, &st) {
                let e = format!("{}: {e}", ["game audio", "other apps", "microphone"][s as usize]);
                { let mut er = er.lock().unwrap(); if !er.contains(&e) { eprintln!("[Orbit] clips audio: {e}"); er.push(e); } }
                for _ in 0..20 { if st.load(Ordering::Relaxed) { return; } std::thread::sleep(Duration::from_millis(100)); }
            }
        }).ok();
    }
    let st = stop.clone();
    std::thread::Builder::new().name("orbit-clip-mix".into()).spawn(move || {
        let mut written: u64 = 0;
        let mut buf: Vec<u8> = Vec::new();
        while !st.load(Ordering::Relaxed) {
            std::thread::sleep(Duration::from_millis(10));
            let due = (t0.elapsed().as_micros() as u64) * RATE / 1_000_000;
            if due <= written { continue; }
            let n = (due - written) as usize;
            buf.clear();
            buf.reserve(n * CHANNELS * 4);
            let mut frames: [Vec<f32>; 3] = Default::default();
            for (i, q) in queues.iter().enumerate() {
                let Some(q) = q else { continue };
                let mut g = q.lock().unwrap();
                // More than 100 ms queued beyond what is due: the device clock ran fast or we stalled. Drop the oldest.
                let max = (n + 4800) * 2;
                if g.len() > max { let cut = (g.len() - max) / 2 * 2; g.drain(..cut); }
                let take = g.len().min(n * 2) / 2 * 2;
                frames[i] = g.drain(..take).collect();
            }
            for f in 0..n {
                for src in &frames {
                    for c in 0..2 { buf.extend_from_slice(&src.get(f * 2 + c).copied().unwrap_or(0.0).to_le_bytes()); }
                }
            }
            if out.write_all(&buf).is_err() { break; } // ffmpeg ended
            written = due;
        }
    }).ok();
    Audio { stop, errors }
}

//! Hears speech in audio with the 16 kHz network of [Silero VAD v5](https://github.com/snakers4/silero-vad)
//! (Copyright (c) 2020-present Silero Team, MIT License).
//!
//! The network is a 256-point spectrum, four convolutions, one LSTM cell and a projection.

use std::f32::consts::PI;
use std::sync::Arc;

use realfft::{RealFftPlanner, RealToComplex, num_complex::Complex};

/// Samples per step: 32 ms at 16 kHz.
pub const CHUNK: usize = 512;
const CONTEXT: usize = 64;
const FFT: usize = 256;
const HOP: usize = 128;
const BINS: usize = FFT / 2 + 1;
const FRAMES: usize = 4;
const HIDDEN: usize = 128;

/// The network's memory between chunks. All zero at the start of a stretch of audio.
#[derive(Debug, Clone)]
pub struct State {
    context: [f32; CONTEXT],
    hidden: [f32; HIDDEN],
    cell: [f32; HIDDEN],
}

impl Default for State {
    fn default() -> Self {
        Self { context: [0.0; CONTEXT], hidden: [0.0; HIDDEN], cell: [0.0; HIDDEN] }
    }
}

impl State {
    pub const LEN: usize = CONTEXT + 2 * HIDDEN;

    /// Restores what [`State::write`] stored. `None` when the length is wrong.
    pub fn read(values: &[f32]) -> Option<Self> {
        let (context, values) = values.split_first_chunk()?;
        let (hidden, cell) = values.split_first_chunk()?;
        Some(Self { context: *context, hidden: *hidden, cell: cell.try_into().ok()? })
    }

    pub fn write(&self) -> Vec<f32> {
        [&self.context[..], &self.hidden, &self.cell].concat()
    }
}

/// The network's weights. Read once and share.
pub struct Detector {
    convolutions: [Convolution; 4],
    /// `[4 * HIDDEN][2 * HIDDEN]`: input then recurrent weights, gates in the order i, f, g, o.
    lstm: Vec<f32>,
    lstm_bias: Vec<f32>,
    projection: Vec<f32>,
    projection_bias: f32,
    window: [f32; FFT],
    fft: Arc<dyn RealToComplex<f32>>,
}

/// Kernel 3, padding 1, then ReLU.
struct Convolution {
    /// `[outputs][inputs][3]`
    weights: Vec<f32>,
    bias: Vec<f32>,
    stride: usize,
}

impl Detector {
    /// Reads the app's float16 weight file. `None` when it is damaged or another version.
    pub fn read(file: &[u8]) -> Option<Self> {
        let mut file = file.strip_prefix(b"NSVAD16\0")?;
        let mut tensors = Vec::new();
        let count = read_u32(&mut file)?;
        for _ in 0..count {
            let size = read_u32(&mut file)? as usize;
            let (values, rest) = file.split_at_checked(size.checked_mul(2)?)?;
            tensors.push(values.as_chunks().0.iter().map(|&half| half_to_f32(u16::from_le_bytes(half))).collect());
            file = rest;
        }
        let mut tensors: [Vec<f32>; 14] = tensors.try_into().ok()?;
        let sizes = [BINS * 3 * 128, 128, 128 * 3 * 64, 64, 64 * 3 * 64, 64, 64 * 3 * 128, 128];
        let sizes = sizes.into_iter().chain([4 * HIDDEN * HIDDEN; 2]).chain([4 * HIDDEN; 2]).chain([HIDDEN, 1]);
        if !tensors.iter().map(Vec::len).eq(sizes) {
            return None;
        }
        let mut take = |index: usize| std::mem::take(&mut tensors[index]);
        let convolutions = [(0, 1), (2, 2), (4, 2), (6, 1)].map(|(index, stride)| Convolution {
            weights: take(index),
            bias: take(index + 1),
            stride,
        });
        let (input, recurrent) = (take(8), take(9));
        let rows = input.chunks(HIDDEN).zip(recurrent.chunks(HIDDEN));
        Some(Self {
            convolutions,
            lstm: rows.flat_map(|(input, recurrent)| [input, recurrent].concat()).collect(),
            lstm_bias: take(10).iter().zip(take(11)).map(|(input, recurrent)| input + recurrent).collect(),
            projection: take(12),
            projection_bias: take(13)[0],
            window: std::array::from_fn(|i| 0.5 - 0.5 * (2.0 * PI * i as f32 / FFT as f32).cos()),
            fft: RealFftPlanner::new().plan_fft_forward(FFT),
        })
    }

    /// The probability that the next `chunk` of 16 kHz audio holds speech.
    pub fn hear(&self, state: &mut State, chunk: &[f32; CHUNK]) -> f32 {
        let mut signal = self.spectrum(state, chunk);
        let mut length = FRAMES;
        for convolution in &self.convolutions {
            (signal, length) = convolution.run(&signal, length);
        }
        state.context.copy_from_slice(&chunk[CHUNK - CONTEXT..]);
        self.remember(state, &signal)
    }

    /// Loudness per frequency and frame, as `[BINS][FRAMES]`.
    fn spectrum(&self, state: &State, chunk: &[f32; CHUNK]) -> Vec<f32> {
        // The end is padded with its own mirror image, as in the original model.
        let mut audio = [&state.context[..], chunk].concat();
        let mirrored =
            audio[CONTEXT + CHUNK - CONTEXT - 1..CONTEXT + CHUNK - 1].iter().rev().copied().collect::<Vec<_>>();
        audio.extend(mirrored);

        let mut out = vec![0.0; BINS * FRAMES];
        let mut windowed = [0.0; FFT];
        let mut bins = [Complex::default(); BINS];
        for frame in 0..FRAMES {
            let samples = &audio[frame * HOP..][..FFT];
            for (out, (sample, window)) in windowed.iter_mut().zip(samples.iter().zip(&self.window)) {
                *out = sample * window;
            }
            self.fft.process(&mut windowed, &mut bins).expect("buffers have the planned sizes");
            for (bin, value) in bins.iter().enumerate() {
                out[bin * FRAMES + frame] = value.norm_sqr().sqrt();
            }
        }
        out
    }

    /// One step of the LSTM, then the projection to a probability.
    fn remember(&self, state: &mut State, input: &[f32]) -> f32 {
        let input = [input, &state.hidden].concat();
        let mut gates = [0.0; 4 * HIDDEN];
        for ((gate, weights), bias) in gates.iter_mut().zip(self.lstm.chunks(2 * HIDDEN)).zip(&self.lstm_bias) {
            *gate = bias + dot(weights, &input);
        }
        let mut score = self.projection_bias;
        for i in 0..HIDDEN {
            let [enter, forget, value, leave] = [0, 1, 2, 3].map(|gate| gates[gate * HIDDEN + i]);
            state.cell[i] = sigmoid(forget) * state.cell[i] + sigmoid(enter) * value.tanh();
            state.hidden[i] = sigmoid(leave) * state.cell[i].tanh();
            score += self.projection[i] * state.hidden[i].max(0.0);
        }
        sigmoid(score)
    }
}

impl Convolution {
    /// `input` is `[inputs][length]`. Returns `[outputs][new length]` and the new length.
    fn run(&self, input: &[f32], length: usize) -> (Vec<f32>, usize) {
        let inputs = input.len() / length;
        let outputs = self.bias.len();
        let new_length = (length - 1) / self.stride + 1;
        let mut out = vec![0.0; outputs * new_length];
        let mut around = vec![0.0; inputs * 3];
        for time in 0..new_length {
            let center = time * self.stride;
            for (around, channel) in around.as_chunks_mut::<3>().0.iter_mut().zip(input.chunks(length)) {
                *around = [
                    if center > 0 { channel[center - 1] } else { 0.0 },
                    channel[center],
                    channel.get(center + 1).copied().unwrap_or(0.0),
                ];
            }
            for (output, (weights, bias)) in self.weights.chunks(inputs * 3).zip(&self.bias).enumerate() {
                out[output * new_length + time] = (bias + dot(weights, &around)).max(0.0);
            }
        }
        (out, new_length)
    }
}

/// Sums in independent lanes, which the compiler turns into vector instructions.
fn dot(a: &[f32], b: &[f32]) -> f32 {
    const LANES: usize = 16;
    let (a, a_rest) = a.as_chunks::<LANES>();
    let (b, b_rest) = b.as_chunks::<LANES>();
    let mut sums = [0.0; LANES];
    for (a, b) in a.iter().zip(b) {
        for lane in 0..LANES {
            sums[lane] = multiply_add(a[lane], b[lane], sums[lane]);
        }
    }
    sums.iter().sum::<f32>() + a_rest.iter().zip(b_rest).map(|(a, b)| a * b).sum::<f32>()
}

/// One instruction on every 64-bit phone. Elsewhere it may be a slow function call.
fn multiply_add(a: f32, b: f32, sum: f32) -> f32 {
    if cfg!(target_arch = "aarch64") { a.mul_add(b, sum) } else { a * b + sum }
}

fn sigmoid(x: f32) -> f32 {
    1.0 / (1.0 + (-x).exp())
}

fn read_u32(file: &mut &[u8]) -> Option<u32> {
    let (bytes, rest) = file.split_first_chunk()?;
    *file = rest;
    Some(u32::from_le_bytes(*bytes))
}

fn half_to_f32(half: u16) -> f32 {
    let sign = if half & 0x8000 == 0 { 1.0 } else { -1.0 };
    let (exponent, mantissa) = (i32::from(half >> 10 & 0x1f), f32::from(half & 0x3ff));
    sign * match exponent {
        0 => mantissa * 2f32.powi(-24),
        0x1f if mantissa == 0.0 => f32::INFINITY,
        0x1f => f32::NAN,
        _ => (1.0 + mantissa / 1024.0) * 2f32.powi(exponent - 15),
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn the_state_survives_being_stored() {
        let values: Vec<f32> = (0..State::LEN).map(|value| value as f32).collect();
        assert_eq!(State::read(&values).unwrap().write(), values);
        assert!(State::read(&values[1..]).is_none());
    }

    #[test]
    fn refuses_a_damaged_file() {
        assert!(Detector::read(&[]).is_none());
        assert!(Detector::read(&[7; 5_000]).is_none());
    }
}

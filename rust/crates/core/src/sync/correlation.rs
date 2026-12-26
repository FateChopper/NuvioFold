//! How well a subtitle file fits detected speech, for every delay and playback rate asked for.

use std::cell::RefCell;

use realfft::{RealFftPlanner, num_complex::Complex};

/// Length of one frame of detected speech.
pub const FRAME_MS: f64 = 32.0;

/// Speech probabilities from `from_frame` on, NaN where nothing was heard yet.
#[derive(Debug, Clone, Copy)]
pub struct Segment<'a> {
    pub from_frame: i32,
    pub probabilities: &'a [f32],
}

/// When the lines of a subtitle file are on screen, in subtitle time.
#[derive(Debug, Clone, Copy)]
pub struct Lines<'a> {
    pub starts_ms: &'a [i64],
    pub ends_ms: &'a [i64],
}

/// The delays to try, in frames, both included.
#[derive(Debug, Clone, Copy)]
pub struct Lags {
    pub min: i32,
    pub max: i32,
}

impl Lags {
    fn count(self) -> usize {
        usize::try_from(i64::from(self.max) - i64::from(self.min) + 1).unwrap_or(0)
    }
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum Center {
    /// Compare against the mean of all known speech.
    Overall,
    /// Compare each segment against its own mean, so a silent opening can't dominate.
    PerSegment,
}

/// The Pearson correlation of `lines` with the known speech, as one row per scale. Index `k` of a
/// row is lag `lags.max - k`, and subtitle time `t` plays at `t * scale + lag * FRAME_MS`. NaN
/// marks lags without enough of both.
pub fn correlate(segments: &[Segment], lines: Lines, scales: &[f64], lags: Lags, center: Center) -> Vec<f64> {
    let lag_count = lags.count();
    let least_known = if center == Center::PerSegment { 2 } else { 1 };
    let segments: Vec<_> = segments.iter().map(|segment| (segment, known(segment))).collect();
    let segments: Vec<_> = segments.into_iter().filter(|(_, known)| known.count >= least_known).collect();
    let count: usize = segments.iter().map(|(_, known)| known.count).sum();
    if count < 2 || lag_count == 0 {
        return vec![f64::NAN; scales.len() * lag_count];
    }
    let overall_mean = segments.iter().map(|(_, known)| known.sum).sum::<f64>() / count as f64;

    let mut energy = 0.0;
    let mut rows: Vec<Sums> = scales.iter().map(|_| Sums::new(lag_count)).collect();
    let mut window = Sums::new(lag_count);
    for (segment, known) in segments {
        let mean = if center == Center::PerSegment { known.sum / known.count as f64 } else { overall_mean };
        let mut speech = Speech::new(segment.probabilities, mean);
        energy += speech.centered.iter().map(|value| value * value).sum::<f64>();
        let mut coverage = vec![0.0; speech.centered.len() + lag_count - 1];
        for (row, &scale) in rows.iter_mut().zip(scales) {
            render(lines, segment.from_frame.wrapping_sub(lags.max), scale, &mut coverage);
            speech.add_products(&coverage, &mut row.products);
            if center == Center::Overall {
                speech.add_coverage(&coverage, &mut row.coverage, &mut row.squares);
                continue;
            }
            window.coverage.fill(0.0);
            window.squares.fill(0.0);
            speech.add_coverage(&coverage, &mut window.coverage, &mut window.squares);
            for k in 0..lag_count {
                let sum = window.coverage[k];
                row.coverage[k] += sum;
                row.squares[k] += (window.squares[k] - sum * sum / known.count as f64).max(0.0);
            }
        }
    }
    if energy <= 1e-9 {
        return vec![f64::NAN; scales.len() * lag_count];
    }
    let (norm, count) = (energy.sqrt(), count as f64);
    rows.into_iter()
        .flat_map(|row| {
            (0..lag_count).map(move |k| {
                let sum = row.coverage[k];
                let variance =
                    if center == Center::PerSegment { row.squares[k] } else { row.squares[k] - sum * sum / count };
                if variance > 1e-6 * count && sum > 0.5 { row.products[k] / (norm * variance.sqrt()) } else { f64::NAN }
            })
        })
        .collect()
}

struct Known {
    count: usize,
    sum: f64,
}

fn known(segment: &Segment) -> Known {
    let values = segment.probabilities.iter().filter(|value| !value.is_nan());
    values.fold(Known { count: 0, sum: 0.0 }, |known, &value| Known {
        count: known.count + 1,
        sum: known.sum + f64::from(value),
    })
}

/// Running totals per lag.
struct Sums {
    products: Vec<f64>,
    coverage: Vec<f64>,
    squares: Vec<f64>,
}

impl Sums {
    fn new(lag_count: usize) -> Self {
        Self { products: vec![0.0; lag_count], coverage: vec![0.0; lag_count], squares: vec![0.0; lag_count] }
    }
}

/// How much of each frame has a line on screen, from `from_frame` on.
fn render(lines: Lines, from_frame: i32, scale: f64, out: &mut [f64]) {
    out.fill(0.0);
    let length = out.len() as f64;
    for (&start, &end) in lines.starts_ms.iter().zip(lines.ends_ms) {
        let start = start as f64 * scale / FRAME_MS - f64::from(from_frame);
        let end = end as f64 * scale / FRAME_MS - f64::from(from_frame);
        if end <= 0.0 || start >= length {
            continue;
        }
        let (start, end) = (start.max(0.0), end.min(length));
        let (first, last) = (start as usize, end as usize);
        if first == last {
            out[first] += end - start;
            continue;
        }
        out[first] += (first + 1) as f64 - start;
        out[first + 1..last].iter_mut().for_each(|value| *value += 1.0);
        if let Some(value) = out.get_mut(last) {
            *value += end - last as f64;
        }
    }
    out.iter_mut().for_each(|value| *value = value.min(1.0));
}

/// One segment, ready to be compared with several rates.
struct Speech {
    /// Probabilities minus the mean, 0 where unknown.
    centered: Vec<f64>,
    /// The same backwards, so that both sides of a product run forward.
    reversed: Vec<f64>,
    /// Stretches of known frames, as start and end.
    runs: Vec<(usize, usize)>,
    speech: Transformed,
    /// 1 where known. Only needed for its transform, when `runs` are too many to add one by one.
    mask: Transformed,
}

impl Speech {
    fn new(probabilities: &[f32], mean: f64) -> Self {
        let centered: Vec<f64> =
            probabilities.iter().map(|&value| if value.is_nan() { 0.0 } else { f64::from(value) - mean }).collect();
        let mut runs: Vec<(usize, usize)> = Vec::new();
        for (index, _) in probabilities.iter().enumerate().filter(|(_, value)| !value.is_nan()) {
            match runs.last_mut() {
                Some((_, end)) if *end == index => *end += 1,
                _ => runs.push((index, index + 1)),
            }
        }
        let reversed = centered.iter().rev().copied().collect();
        let speech = Transformed::new(centered.clone());
        let mask = probabilities.iter().map(|value| if value.is_nan() { 0.0 } else { 1.0 }).collect();
        Self { centered, reversed, runs, speech, mask: Transformed::new(mask) }
    }

    /// Adds `sum(centered[i] * coverage[i + k])` for every `k`.
    fn add_products(&mut self, coverage: &[f64], out: &mut [f64]) {
        // Coverage only changes where lines start and end, so few lines are cheapest to add one
        // change at a time. The transform's cost doesn't depend on the lines.
        let changes = coverage.windows(2).filter(|pair| pair[0] != pair[1]).count();
        if changes * out.len().min(self.centered.len()) <= transform_cost(coverage.len()) {
            self.add_products_by_change(coverage, out);
        } else {
            self.speech.add_products(coverage, out);
        }
    }

    /// A change of coverage at frame `j` adds `change * centered[j - k]` to every total from `k` on.
    fn add_products_by_change(&self, coverage: &[f64], out: &mut [f64]) {
        let n = self.reversed.len();
        let mut steps = vec![0.0; out.len()];
        steps[0] = self.centered.iter().zip(coverage).map(|(speech, coverage)| speech * coverage).sum();
        for j in 1..coverage.len() {
            let change = coverage[j] - coverage[j - 1];
            if change == 0.0 {
                continue;
            }
            // `reversed[n - 1 - j + k]` for every k from 1 that stays inside the segment.
            let first = (j + 1).saturating_sub(n).max(1);
            let last = (j + 1).min(steps.len());
            if first < last {
                let speech = &self.reversed[n + first - 1 - j..n + last - 1 - j];
                steps[first..last].iter_mut().zip(speech).for_each(|(step, speech)| *step += change * speech);
            }
        }
        let mut sum = 0.0;
        for (out, step) in out.iter_mut().zip(steps) {
            sum += step;
            *out += sum;
        }
    }

    /// Adds the coverage, and its square, over the known frames for every lag.
    fn add_coverage(&mut self, coverage: &[f64], sums: &mut [f64], squares: &mut [f64]) {
        let squared: Vec<f64> = coverage.iter().map(|value| value * value).collect();
        if self.runs.len() * sums.len() > transform_cost(coverage.len()) {
            self.mask.add_products(coverage, sums);
            self.mask.add_products(&squared, squares);
            return;
        }
        let mut totals = vec![0.0; coverage.len() + 1];
        for (values, out) in [(coverage, sums), (&squared, squares)] {
            let mut total = 0.0;
            for (slot, value) in totals[1..].iter_mut().zip(values) {
                total += value;
                *slot = total;
            }
            for &(start, end) in &self.runs {
                let known = totals[start..].iter().zip(&totals[end..]);
                out.iter_mut().zip(known).for_each(|(out, (before, after))| *out += after - before);
            }
        }
    }
}

/// A signal whose Fourier transform is kept once computed.
struct Transformed {
    signal: Vec<f64>,
    /// The size and values of the transform.
    spectrum: Option<(usize, Vec<Complex<f64>>)>,
}

impl Transformed {
    fn new(signal: Vec<f64>) -> Self {
        Self { signal, spectrum: None }
    }

    /// Adds `sum(signal[i] * other[i + k])` for every `k`.
    fn add_products(&mut self, other: &[f64], out: &mut [f64]) {
        thread_local! {
            static PLANNER: RefCell<RealFftPlanner<f64>> = RefCell::new(RealFftPlanner::new());
        }
        let size = transform_size(other.len());
        let (forward, inverse) =
            PLANNER.with_borrow_mut(|planner| (planner.plan_fft_forward(size), planner.plan_fft_inverse(size)));
        let transform = |values: &[f64]| {
            let mut input = vec![0.0; size];
            input[..values.len()].copy_from_slice(values);
            let mut output = forward.make_output_vec();
            forward.process(&mut input, &mut output).expect("buffers have the planned sizes");
            output
        };
        if self.spectrum.as_ref().is_none_or(|(planned, _)| *planned != size) {
            self.spectrum = Some((size, transform(&self.signal)));
        }
        let (_, spectrum) = self.spectrum.as_ref().expect("transformed above");
        let mut product = transform(other);
        product.iter_mut().zip(spectrum).for_each(|(value, signal)| *value *= signal.conj());
        // Both are real by definition. Rounding leaves traces that the inverse would refuse.
        product[0].im = 0.0;
        product[size / 2].im = 0.0;
        let mut totals = inverse.make_output_vec();
        inverse.process(&mut product, &mut totals).expect("buffers have the planned sizes");
        out.iter_mut().zip(totals).for_each(|(out, total)| *out += total / size as f64);
    }
}

/// How many additions a pair of transforms is worth, found by measuring.
fn transform_cost(length: usize) -> usize {
    3 * length * length.ilog2() as usize
}

/// The smallest quick, even transform size that holds `length` values.
fn transform_size(length: usize) -> usize {
    [1, 3, 5, 9, 15]
        .map(|factor| factor * length.div_ceil(factor).next_power_of_two().max(2))
        .into_iter()
        .min()
        .unwrap_or(2)
}

#[cfg(test)]
mod tests {
    use super::*;

    /// Repeatable noise from 0 to 1.
    fn noise(seed: u64) -> impl FnMut() -> f64 {
        let mut state = seed;
        move || {
            state = state.wrapping_mul(6_364_136_223_846_793_005).wrapping_add(1_442_695_040_888_963_407);
            (state >> 40) as f64 / (1u64 << 24) as f64
        }
    }

    /// The definition: one lag at a time, one frame at a time.
    fn plainly(segments: &[Segment], lines: Lines, scale: f64, lag: i32, center: Center) -> f64 {
        let mut windows: Vec<Vec<(f64, f64)>> = segments
            .iter()
            .map(|segment| {
                let mut coverage = vec![0.0; segment.probabilities.len()];
                render(lines, segment.from_frame - lag, scale, &mut coverage);
                let heard = segment.probabilities.iter().map(|&value| f64::from(value));
                heard.zip(coverage).filter(|(heard, _)| !heard.is_nan()).collect()
            })
            .collect();
        if center == Center::Overall {
            windows = vec![windows.concat()];
        }
        let (mut products, mut speech, mut shown) = (0.0, 0.0, 0.0);
        for window in windows {
            let count = window.len() as f64;
            let mean_a = window.iter().map(|(a, _)| a).sum::<f64>() / count;
            let mean_b = window.iter().map(|(_, b)| b).sum::<f64>() / count;
            for (a, b) in window {
                products += (a - mean_a) * (b - mean_b);
                speech += (a - mean_a).powi(2);
                shown += (b - mean_b).powi(2);
            }
        }
        products / (speech * shown).sqrt()
    }

    fn check(frames: usize, gap_chance: f64, line_count: usize) {
        let mut random = noise(frames as u64);
        let mut listen = |length: usize| -> Vec<f32> {
            (0..length).map(|_| if random() < gap_chance { f32::NAN } else { random() as f32 }).collect()
        };
        let heard = [listen(frames), listen(frames / 3)];
        let segments = [
            Segment { from_frame: 40, probabilities: &heard[0] },
            Segment { from_frame: 90 + frames as i32, probabilities: &heard[1] },
        ];
        let mut random = noise(7);
        let spacing = 2.0 * frames as f64 * FRAME_MS / line_count as f64;
        let starts: Vec<_> = (0..line_count).map(|line| (line as f64 * spacing) as i64).collect();
        let ends: Vec<_> = starts.iter().map(|start| start + (random() * spacing) as i64).collect();
        let lines = Lines { starts_ms: &starts, ends_ms: &ends };
        let (lags, scales) = (Lags { min: -30, max: 170 }, [1.0, 25.0 / 24.0]);
        for center in [Center::Overall, Center::PerSegment] {
            let rows = correlate(&segments, lines, &scales, lags, center);
            assert_eq!(rows.len(), 2 * lags.count());
            for (row, &scale) in rows.chunks(lags.count()).zip(&scales) {
                for (lag, &value) in (lags.min..=lags.max).rev().zip(row) {
                    let expected = plainly(&segments, lines, scale, lag, center);
                    assert!((value - expected).abs() < 1e-6, "{center:?}, lag {lag}: {value} instead of {expected}");
                }
            }
        }
    }

    #[test]
    fn sums_give_the_same_as_the_definition() {
        check(300, 0.0, 12);
        check(300, 0.02, 12);
    }

    #[test]
    fn transforms_give_the_same_as_the_definition() {
        check(6_000, 0.0, 2_000);
        check(6_000, 0.4, 2_000);
    }

    #[test]
    fn too_little_speech_gives_no_answer() {
        let lines = Lines { starts_ms: &[0], ends_ms: &[1_000] };
        let lags = Lags { min: 0, max: 3 };
        for probabilities in [&[][..], &[f32::NAN; 9], &[0.5], &[0.5; 9]] {
            let segments = [Segment { from_frame: 0, probabilities }];
            let row = correlate(&segments, lines, &[1.0], lags, Center::Overall);
            assert!(row.len() == 4 && row.iter().all(|value| value.is_nan()));
        }
    }
}

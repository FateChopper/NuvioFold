//! Decides where a subtitle file belongs on the speech that was heard, or that it can't be told yet.

use super::correlation::{Center, FRAME_MS, Lags, Lines, Segment, correlate};

/// Playback rates that differ between the releases of a film.
const SCALES: [f64; 7] =
    [1.0, 24_000.0 / 23_976.0, 23_976.0 / 24_000.0, 25.0 / 23.976, 23.976 / 25.0, 25.0 / 24.0, 24.0 / 25.0];
/// The furthest that a file is looked for from its own times.
const MAX_SHIFT_MS: f64 = 60_000.0;
/// The network hears speech a little late, and lines come up a little early. Measured for the phone app.
const HEARD_LATE_MS: f64 = 200.0;
/// A peak this close to the end of the search may not be one.
const EDGE_MS: f64 = 1_500.0;
/// How much the best place has to stand out from the next one.
const SEPARATION: f64 = 0.12;
/// Added for a rate other than the file's own, and for a place far from its own.
const UNLIKELY: f64 = 0.04;
const FAR_MS: f64 = 8_000.0;
/// What a rate that is almost the file's own has to gain.
const RATE_GAIN: f64 = 0.01;
const HALVES_AGREE_MS: f64 = 400.0;
const LEAST_SECONDS: f64 = 60.0;
const LEAST_SPEECH: f64 = 12.0;
const LEAST_LINES: usize = 20;

/// A line at `t` in the file belongs at `t * scale + shift_ms` in the video.
#[derive(Debug, Clone, Copy, PartialEq)]
pub struct Fit {
    pub scale: f64,
    pub shift_ms: f64,
}

impl Default for Fit {
    fn default() -> Self {
        Self { scale: 1.0, shift_ms: 0.0 }
    }
}

impl Fit {
    pub fn place(&self, ms: f64) -> f64 {
        ms * self.scale + self.shift_ms
    }

    /// Whether the file already fits as it is, as far as anyone would notice.
    pub fn is_none(&self) -> bool {
        self.scale == 1.0 && self.shift_ms.abs() < 250.0
    }
}

struct Peak {
    fit: Fit,
    height: f64,
    /// Above the best other place at the same rate.
    separation: f64,
}

/// Where the lines belong. `None` while there is too little speech, and when no place stands out.
pub fn fit(segments: &[Segment], lines: Lines) -> Option<Fit> {
    let heard = segments.iter().flat_map(|segment| segment.probabilities).filter(|value| !value.is_nan());
    let (count, speech) = heard.fold((0u32, 0.0), |(count, sum), value| (count + 1, sum + f64::from(*value)));
    let second = 1000.0 / FRAME_MS;
    if f64::from(count) < LEAST_SECONDS * second || speech < LEAST_SPEECH * second {
        return None;
    }
    let peaks = peaks(segments, lines, &SCALES);
    let own = peaks.iter().find(|peak| peak.fit.scale == 1.0);
    let best = peaks.iter().max_by(|a, b| a.height.total_cmp(&b.height))?;
    let almost = (best.fit.scale - 1.0).abs() < 0.002;
    let best = own.filter(|own| almost && own.height >= best.height - RATE_GAIN).unwrap_or(best);

    let mut needed = SEPARATION;
    if (best.fit.scale - 1.0).abs() >= 0.002 {
        needed += UNLIKELY;
    }
    if best.fit.shift_ms.abs() > FAR_MS {
        needed += UNLIKELY;
    }
    if best.separation < needed
        || best.fit.shift_ms.abs() > MAX_SHIFT_MS - EDGE_MS
        || lines_in(segments, lines, best.fit) < LEAST_LINES
    {
        return None;
    }
    // A place found by chance rarely comes up again in each half of the sound.
    let agree = halves(segments).iter().all(|half| {
        peaks_of(half, lines, &[best.fit.scale])
            .is_some_and(|peak| (peak.fit.shift_ms - best.fit.shift_ms).abs() <= HALVES_AGREE_MS)
    });
    agree.then_some(best.fit)
}

fn peaks_of(segments: &[Segment], lines: Lines, scales: &[f64; 1]) -> Option<Peak> {
    peaks(segments, lines, scales).pop()
}

fn peaks(segments: &[Segment], lines: Lines, scales: &[f64]) -> Vec<Peak> {
    let furthest = (MAX_SHIFT_MS / FRAME_MS) as i32;
    let late = (HEARD_LATE_MS / FRAME_MS) as i32;
    let lags = Lags { min: late - furthest, max: late + furthest };
    let rows = correlate(segments, lines, scales, lags, Center::Overall);
    let count = (lags.max - lags.min + 1) as usize;
    let peak = |(row, scale): (&[f64], &f64)| {
        let at = (0..row.len()).filter(|&i| !row[i].is_nan()).max_by(|&a, &b| row[a].total_cmp(&row[b]))?;
        let height = row[at];
        // Everything that falls off from the peak without rising again belongs to it.
        let falls = |a: &f64, b: &f64| b.is_nan() || *b <= *a + 0.002;
        let from = (1..=at).rev().find(|&i| !falls(&row[i], &row[i - 1])).unwrap_or(0);
        let to = (at..row.len() - 1).find(|&i| !falls(&row[i], &row[i + 1])).unwrap_or(row.len() - 1);
        let others = row[..from].iter().chain(&row[to + 1..]).filter(|value| !value.is_nan());
        let next = others.fold(0.0, |most: f64, value| most.max(*value));
        // Between two frames, as the top of a curve through three of them.
        let side = |i: usize| row.get(i).copied().filter(|value| !value.is_nan());
        let bend = at.checked_sub(1).and_then(side).zip(side(at + 1)).map_or(0.0, |(before, after)| {
            let curve = before - 2.0 * height + after;
            if curve < 0.0 { (0.5 * (before - after) / curve).clamp(-0.5, 0.5) } else { 0.0 }
        });
        let lag = f64::from(lags.max) - (at as f64 + bend);
        let fit = Fit { scale: *scale, shift_ms: lag * FRAME_MS - HEARD_LATE_MS };
        Some(Peak { fit, height, separation: height - next })
    };
    rows.chunks(count).zip(scales).filter_map(peak).collect()
}

fn lines_in(segments: &[Segment], lines: Lines, fit: Fit) -> usize {
    let heard = |start: &&i64| {
        let frame = fit.place(**start as f64) / FRAME_MS;
        segments.iter().any(|segment| {
            let at = frame - f64::from(segment.from_frame);
            at >= 0.0 && segment.probabilities.get(at as usize).is_some_and(|value| !value.is_nan())
        })
    };
    lines.starts_ms.iter().filter(heard).count()
}

/// Two parts with about as much sound each.
fn halves<'a>(segments: &[Segment<'a>]) -> [Vec<Segment<'a>>; 2] {
    let known = |values: &[f32]| values.iter().filter(|value| !value.is_nan()).count();
    let mut left = segments.iter().map(|segment| known(segment.probabilities)).sum::<usize>() / 2;
    let mut halves = [Vec::new(), Vec::new()];
    for segment in segments {
        let count = known(segment.probabilities);
        if count <= left {
            left -= count;
            halves[0].push(*segment);
            continue;
        }
        let mut seen = 0;
        let split = segment.probabilities.iter().take_while(|value| {
            seen += usize::from(!value.is_nan());
            seen <= left
        });
        let (first, second) = segment.probabilities.split_at(split.count());
        left = 0;
        if !first.is_empty() {
            halves[0].push(Segment { from_frame: segment.from_frame, probabilities: first });
        }
        halves[1].push(Segment { from_frame: segment.from_frame + first.len() as i32, probabilities: second });
    }
    halves
}

#[cfg(test)]
mod tests {
    use super::*;

    /// Lines of uneven length and distance, the same each time.
    fn lines(count: usize, seed: u64) -> (Vec<i64>, Vec<i64>) {
        let mut seed = seed;
        let mut next = |most: u64| {
            seed = seed.wrapping_mul(6_364_136_223_846_793_005).wrapping_add(1_442_695_040_888_963_407);
            ((seed >> 33) % most) as i64
        };
        let mut at = 5_000;
        (0..count)
            .map(|_| {
                at += 900 + next(4_000);
                let start = at;
                at += 700 + next(2_800);
                (start, at)
            })
            .unzip()
    }

    fn speech(starts: &[i64], ends: &[i64], fit: Fit, seconds: usize) -> Vec<f32> {
        let mut heard = vec![0.05; seconds * 1000 / FRAME_MS as usize];
        for (start, end) in starts.iter().zip(ends) {
            let frame = |ms: i64| ((fit.place(ms as f64) + HEARD_LATE_MS) / FRAME_MS).max(0.0) as usize;
            let (from, to) = (frame(*start).min(heard.len()), frame(*end).min(heard.len()));
            heard[from..to].fill(0.9);
        }
        heard
    }

    #[test]
    fn finds_a_delay_and_another_rate() {
        let (starts, ends) = lines(120, 7);
        for wanted in [
            Fit::default(),
            Fit { scale: 1.0, shift_ms: -3_700.0 },
            Fit { scale: 1.0, shift_ms: 21_000.0 },
            Fit { scale: 25.0 / 23.976, shift_ms: 2_000.0 },
        ] {
            let heard = speech(&starts, &ends, wanted, 240);
            let segments = [Segment { from_frame: 0, probabilities: &heard }];
            let found = fit(&segments, Lines { starts_ms: &starts, ends_ms: &ends }).expect("it stands out");
            assert_eq!(found.scale, wanted.scale);
            assert!((found.shift_ms - wanted.shift_ms).abs() < 60.0, "{found:?} for {wanted:?}");
        }
    }

    #[test]
    fn leaves_the_file_of_another_film_alone() {
        let (starts, ends) = lines(120, 7);
        for seed in 20..40 {
            let (other, other_ends) = lines(120, seed);
            let heard = speech(&other, &other_ends, Fit::default(), 240);
            let segments = [Segment { from_frame: 0, probabilities: &heard }];
            assert_eq!(fit(&segments, Lines { starts_ms: &starts, ends_ms: &ends }), None, "seed {seed}");
        }
    }

    #[test]
    fn waits_for_enough_speech() {
        let (starts, ends) = lines(120, 7);
        let heard = speech(&starts, &ends, Fit::default(), 40);
        let segments = [Segment { from_frame: 0, probabilities: &heard }];
        assert_eq!(fit(&segments, Lines { starts_ms: &starts, ends_ms: &ends }), None);
    }
}

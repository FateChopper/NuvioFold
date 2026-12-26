//! How near each part of a picture is, guessed from the picture alone: what is low, sharp and stands out is near, and
//! what is high, smooth and like its edges is far. It is very soft, so a wrong guess only bends the picture a little.

/// The map is this small, because it holds nothing finer.
const WIDE: usize = 64;
const HIGH: usize = 36;

fn blurred(values: &[f32], reach: isize) -> Vec<f32> {
    let along = |values: &[f32], step: (isize, isize)| -> Vec<f32> {
        (0..WIDE * HIGH)
            .map(|at| {
                let (x, y) = ((at % WIDE) as isize, (at / WIDE) as isize);
                let sum: f32 = (-reach..=reach)
                    .map(|off| {
                        let x = (x + off * step.0).clamp(0, WIDE as isize - 1) as usize;
                        let y = (y + off * step.1).clamp(0, HIGH as isize - 1) as usize;
                        values[y * WIDE + x]
                    })
                    .sum();
                sum / (2 * reach + 1) as f32
            })
            .collect()
    };
    along(&along(values, (1, 0)), (0, 1))
}

/// Adds how near each place is, from 0 to 255, to a picture of red, green and blue.
pub fn with_depth(pixels: &[[u8; 3]], width: usize, height: usize) -> Vec<u8> {
    let light: Vec<f32> = (0..WIDE * HIGH)
        .map(|at| {
            let (x, y) = ((at % WIDE) * width / WIDE, (at / WIDE) * height / HIGH);
            let [red, green, blue] = pixels[y * width + x].map(f32::from);
            (0.3 * red + 0.59 * green + 0.11 * blue) / 255.0
        })
        .collect();
    // What differs from what is around it.
    let around = blurred(&light, 9);
    let apart: Vec<f32> = light.iter().zip(&around).map(|(light, around)| (light - around).abs()).collect();
    let apart = blurred(&blurred(&apart, 3), 3);
    let most = apart.iter().copied().fold(0.02, f32::max);
    let near: Vec<f32> = apart
        .iter()
        .enumerate()
        .map(|(at, apart)| {
            let down = (at / WIDE) as f32 / (HIGH - 1) as f32;
            0.10 + 0.55 * apart / most + 0.40 * down * down
        })
        .collect();
    let near = blurred(&near, 2);
    let mut out = Vec::with_capacity(width * height * 4);
    for (at, pixel) in pixels.iter().enumerate() {
        let x = (at % width) as f32 / width as f32 * WIDE as f32 - 0.5;
        let y = (at / width) as f32 / height as f32 * HIGH as f32 - 0.5;
        let (left, top) = (x.max(0.0) as usize, y.max(0.0) as usize);
        let (right, bottom) = ((left + 1).min(WIDE - 1), (top + 1).min(HIGH - 1));
        let (across, down) = ((x - left as f32).clamp(0.0, 1.0), (y - top as f32).clamp(0.0, 1.0));
        let row = |y: usize| near[y * WIDE + left] * (1.0 - across) + near[y * WIDE + right] * across;
        let near = row(top) * (1.0 - down) + row(bottom) * down;
        out.extend([pixel[0], pixel[1], pixel[2], (near.clamp(0.0, 1.0) * 255.0) as u8]);
    }
    out
}

#[cfg(test)]
mod tests {
    use super::*;

    /// A bright figure right of the middle, in front of a dark sky.
    fn picture() -> Vec<[u8; 3]> {
        (0..320 * 180)
            .map(|at| if (180..230).contains(&(at % 320)) && at / 320 > 60 { [220, 190, 160] } else { [20, 24, 40] })
            .collect()
    }

    #[test]
    fn a_figure_is_nearer_than_the_sky_and_nothing_is_torn() {
        let made = with_depth(&picture(), 320, 180);
        let near = |x: usize, y: usize| f32::from(made[(y * 320 + x) * 4 + 3]);
        assert!(near(205, 110) > near(40, 20) + 60.0, "{} {}", near(205, 110), near(40, 20));
        for at in 0..320 * 180 - 1 {
            if at % 320 < 319 {
                assert!((f32::from(made[at * 4 + 3]) - f32::from(made[at * 4 + 7])).abs() < 8.0);
            }
        }
    }

    #[test]
    fn the_colours_stay() {
        let made = with_depth(&picture(), 320, 180);
        assert_eq!(made[..3], [20, 24, 40]);
        assert_eq!(made.len(), 320 * 180 * 4);
    }
}

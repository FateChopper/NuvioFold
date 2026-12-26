//! Multiplying small whole numbers, where nearly all the time goes.

/// For each row of `a`, its product with each row of `b`. Both have `width` numbers in a row.
pub fn multiply(a: &[i8], b: &[i8], width: usize, out: &mut Vec<i32>) {
    out.clear();
    #[cfg(target_arch = "x86_64")]
    if std::arch::is_x86_feature_detected!("avx2") {
        // SAFETY: this processor has what the function was compiled for.
        return unsafe { multiply_avx2(a, b, width, out) };
    }
    #[cfg(target_arch = "aarch64")]
    if std::arch::is_aarch64_feature_detected!("dotprod") {
        // SAFETY: as above.
        return unsafe { multiply_dotprod(a, b, width, out) };
    }
    multiply_anywhere(a, b, width, out);
}

#[cfg(target_arch = "x86_64")]
#[target_feature(enable = "avx2")]
fn multiply_avx2(a: &[i8], b: &[i8], width: usize, out: &mut Vec<i32>) {
    multiply_anywhere(a, b, width, out);
}

#[cfg(target_arch = "aarch64")]
#[target_feature(enable = "dotprod")]
fn multiply_dotprod(a: &[i8], b: &[i8], width: usize, out: &mut Vec<i32>) {
    multiply_anywhere(a, b, width, out);
}

/// The compiler turns this into the vector instructions of whichever function it is inlined in.
#[inline(always)]
fn multiply_anywhere(a: &[i8], b: &[i8], width: usize, out: &mut Vec<i32>) {
    for row in a.chunks_exact(width) {
        out.extend(b.chunks_exact(width).map(|other| dot(row, other)));
    }
}

#[inline(always)]
fn dot(a: &[i8], b: &[i8]) -> i32 {
    let ((a, a_rest), (b, b_rest)) = (a.as_chunks::<32>(), b.as_chunks::<32>());
    let mut sum = 0;
    for (a, b) in a.iter().zip(b) {
        let mut part = 0;
        for index in 0..32 {
            part += i32::from(i16::from(a[index]) * i16::from(b[index]));
        }
        sum += part;
    }
    sum + a_rest.iter().zip(b_rest).map(|(a, b)| i32::from(*a) * i32::from(*b)).sum::<i32>()
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn multiplies_like_by_hand() {
        let numbers = |seed: i32, count: i32| -> Vec<i8> {
            (0..count).map(|index| ((index * 7919 + seed) % 255 - 127) as i8).collect()
        };
        let width = 70;
        let (a, b) = (numbers(3, 3 * 70), numbers(11, 5 * 70));
        let mut out = Vec::new();
        multiply(&a, &b, width, &mut out);
        let by_hand: Vec<i32> = (0..15)
            .map(|index| {
                let (row, other) = (index / 5, index % 5);
                (0..width).map(|at| i32::from(a[row * width + at]) * i32::from(b[other * width + at])).sum()
            })
            .collect();
        assert_eq!(out, by_hand);
    }
}

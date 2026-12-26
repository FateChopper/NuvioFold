//! Asks a language model that runs on the computer itself: no account, and nothing leaves it. The model is Gemma 4 by
//! Google (Apache License 2.0), and llama.cpp runs it (MIT License).

use std::num::NonZeroU32;
use std::path::Path;

use anyhow::{Context, Result, ensure};
use llama_cpp_2::context::params::LlamaContextParams;
use llama_cpp_2::llama_backend::LlamaBackend;
use llama_cpp_2::llama_batch::LlamaBatch;
use llama_cpp_2::model::LlamaModel;
use llama_cpp_2::model::params::LlamaModelParams;
use llama_cpp_2::sampling::LlamaSampler;

/// How much a question and its answer can hold together. A token is about three quarters of a word.
const ROOM: usize = 4096;
/// The question is read in parts, so that a new one doesn't have to wait for all of it.
const PART: usize = 256;
const LONGEST_ANSWER: usize = 600;
const HAS_GRAPHICS: bool = cfg!(all(target_os = "macos", target_arch = "aarch64"));

/// Whether this processor has what the model is built for. Every Mac with Apple silicon does, and PCs since about 2013.
pub fn supported() -> bool {
    #[cfg(target_arch = "x86_64")]
    {
        is_x86_feature_detected!("avx2")
            && is_x86_feature_detected!("fma")
            && is_x86_feature_detected!("f16c")
            && is_x86_feature_detected!("bmi2")
    }
    #[cfg(not(target_arch = "x86_64"))]
    {
        cfg!(target_arch = "aarch64")
    }
}

/// A model in memory. It takes about as much of it as its file is large.
pub struct Model {
    // Dropped in this order: the model needs the backend.
    model: LlamaModel,
    backend: LlamaBackend,
}

impl Model {
    /// Only one can be open at a time.
    pub fn open(file: &Path) -> Result<Self> {
        ensure!(supported(), "This processor can't run the model");
        let mut backend = LlamaBackend::init()?;
        backend.void_logs();
        let parameters = LlamaModelParams::default().with_n_gpu_layers(if HAS_GRAPHICS { 999 } else { 0 });
        let model = LlamaModel::load_from_file(&backend, file, &parameters).context("The model can't be read")?;
        Ok(Self { model, backend })
    }

    /// Gives the answer to `tell` as it is written, some letters at a time. Stops once that returns false; between two
    /// parts of a long question it is asked with nothing new.
    pub fn answer(&self, instructions: &str, question: &str, mut tell: impl FnMut(&str) -> bool) -> Result<()> {
        let words = self.model.vocab();
        // Only the marks around the texts have a meaning, not marks that somebody typed.
        let mut tokens = words.tokenize(b"<|turn>system\n", true, true);
        tokens.extend(words.tokenize(instructions.trim().as_bytes(), false, false));
        tokens.extend(words.tokenize(b"<turn|>\n<|turn>user\n", false, true));
        tokens.extend(words.tokenize(question.trim().as_bytes(), false, false));
        tokens.extend(words.tokenize(b"<turn|>\n<|turn>model\n", false, true));
        ensure!(tokens.len() + LONGEST_ANSWER <= ROOM, "The question is too long");

        let threads = threads(std::thread::available_parallelism().map_or(4, usize::from)) as i32;
        let parameters = LlamaContextParams::default()
            .with_n_ctx(NonZeroU32::new(ROOM as u32))
            .with_n_batch(PART as u32)
            .with_n_threads(threads)
            .with_n_threads_batch(threads);
        let mut context = self.model.new_context(&self.backend, parameters)?;
        for part in tokens.chunks(PART) {
            if !tell("") {
                return Ok(());
            }
            context.decode(&mut LlamaBatch::get_one(part)?)?;
        }

        // As on the phone: nearly always the likeliest word.
        let mut choice = LlamaSampler::chain_simple([
            LlamaSampler::top_k(40),
            LlamaSampler::top_p(0.95, 1),
            LlamaSampler::temp(0.2),
            LlamaSampler::dist(1),
        ]);
        let mut whole = Letters::default();
        for _ in 0..LONGEST_ANSWER {
            let token = choice.sample(&context, -1);
            if words.is_eog(token) {
                break;
            }
            if !tell(&whole.add(&words.detokenize(&[token], false, false))) {
                return Ok(());
            }
            context.decode(&mut LlamaBatch::get_one(&[token])?)?;
        }
        Ok(())
    }
}

/// Half of what the processor offers is its real cores, and more than eight only wait for the memory. A small one
/// keeps a core for drawing the app: the threads wait for each other, so a late one holds up all.
fn threads(offered: usize) -> usize {
    (offered / 2).max(offered.saturating_sub(1).min(3)).clamp(1, 8)
}

/// A letter can come in several pieces. This keeps the start of one until the rest is there.
#[derive(Default)]
struct Letters(Vec<u8>);

impl Letters {
    fn add(&mut self, bytes: &[u8]) -> String {
        self.0.extend_from_slice(bytes);
        let whole = match std::str::from_utf8(&self.0) {
            Err(problem) if problem.error_len().is_none() => problem.valid_up_to(),
            _ => self.0.len(),
        };
        let rest = self.0.split_off(whole);
        String::from_utf8_lossy(&std::mem::replace(&mut self.0, rest)).into_owned()
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn letters_stay_whole() {
        let mut letters = Letters::default();
        let [first, second] = "é".as_bytes() else { panic!("é has two bytes") };
        assert_eq!(letters.add(&[b'a', *first]), "a");
        assert_eq!(letters.add(&[*second, b'b']), "éb");
        assert_eq!(letters.add(&[0xff, b'c']), "\u{fffd}c");
    }

    #[test]
    fn small_and_large_processors_are_used_well() {
        assert_eq!([1, 2, 4, 8, 12, 16, 64].map(threads), [1, 1, 3, 4, 6, 8, 8]);
    }

    /// NUVIO_MAX_MODEL=model.gguf cargo test --release -p nuvio-ask -- --ignored --nocapture
    #[test]
    #[ignore = "needs the model, which is 3.3 GB"]
    fn it_answers() {
        let model = Model::open(Path::new(&std::env::var("NUVIO_MAX_MODEL").expect("the model's file"))).unwrap();
        let mut answer = String::new();
        let say = |piece: &str| {
            answer += piece;
            true
        };
        model.answer("Answer with one word.", "What is the capital of France?", say).unwrap();
        println!("{answer}");
        assert!(answer.contains("Paris"));
        let mut asked = 0;
        model
            .answer("Count.", "Count to a hundred.", |_| {
                asked += 1;
                asked < 5
            })
            .unwrap();
        assert_eq!(asked, 5);
    }
}

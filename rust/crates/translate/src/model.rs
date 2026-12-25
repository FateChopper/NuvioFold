//! The network itself: a small transformer whose decoder remembers with a simple recurrent unit (SSRU), stored with
//! 8-bit weights in Marian's file format.

use std::collections::HashMap;

use anyhow::{Context, Result, bail, ensure};

use crate::kernel::multiply;
use crate::vocabulary::{END, UNKNOWN};

const HEADS: usize = 8;
const FLOATS: u64 = 0x0404;
const WEIGHTS: u64 = 0x4101;
const SETTINGS: &str = "special:model.yml";

/// What a weight file holds under each name.
struct Files<'a>(HashMap<&'a str, Item<'a>>);

struct Item<'a> {
    kind: u64,
    rows: usize,
    columns: usize,
    data: &'a [u8],
}

impl<'a> Files<'a> {
    fn read(file: &'a [u8]) -> Result<Self> {
        let mut rest = file;
        let mut take = |length: u64| -> Result<&'a [u8]> {
            let (taken, left) = usize::try_from(length)
                .ok()
                .and_then(|length| rest.split_at_checked(length))
                .context("This model is cut off")?;
            rest = left;
            Ok(taken)
        };
        let number = |bytes: &[u8]| u64::from_le_bytes(bytes.try_into().unwrap_or_default());
        ensure!(number(take(8)?) == 1, "This isn't a model");
        let count = number(take(8)?);
        ensure!(count < 10_000, "This isn't a model");
        let mut headers = Vec::new();
        for _ in 0..count {
            headers.push(take(32)?.as_chunks::<8>().0.iter().map(|part| number(part)).collect::<Vec<_>>());
        }
        let mut names = Vec::new();
        for header in &headers {
            names.push(std::str::from_utf8(take(header[0])?)?.trim_end_matches('\0'));
        }
        let mut shapes = Vec::new();
        for header in &headers {
            ensure!(header[2] <= 4, "This isn't a model");
            let shape = take(header[2] * 4)?;
            shapes.push(
                shape.as_chunks::<4>().0.iter().map(|size| u32::from_le_bytes(*size) as usize).collect::<Vec<_>>(),
            );
        }
        let padding = number(take(8)?);
        take(padding)?;
        let mut items = HashMap::new();
        for ((header, name), shape) in headers.iter().zip(names).zip(shapes) {
            let data = take(header[3])?;
            let columns = shape.last().copied().unwrap_or(0);
            let rows = shape.iter().rev().skip(1).product();
            items.insert(name, Item { kind: header[1], rows, columns, data });
        }
        Ok(Self(items))
    }

    fn get(&self, name: &str) -> Result<&Item<'a>> {
        self.0.get(name).with_context(|| format!("The model lacks {name}"))
    }

    fn floats(&self, name: &str) -> Result<Vec<f32>> {
        let item = self.get(name)?;
        ensure!(item.kind == FLOATS, "{name} is of another kind");
        let values = item.data.as_chunks::<4>().0.get(..item.rows * item.columns).context("This model is cut off")?;
        Ok(values.iter().map(|value| f32::from_le_bytes(*value)).collect())
    }

    /// The file holds them turned already: first all that the first output needs, then the second's.
    fn weights(&self, name: &str) -> Result<Weights> {
        let (columns, data, scale) = self.small_numbers(name)?;
        let input = self.input_scale(&format!("{name}_QuantMultA"))?;
        Ok(Weights {
            width: data.len() / columns,
            data: data.iter().map(|value| *value as i8).collect(),
            input,
            output: 1.0 / (input * scale),
        })
    }

    /// The scale that was measured for what goes into a multiplication. Older files keep it with the weights' kind.
    fn input_scale(&self, name: &str) -> Result<f32> {
        let bytes = self.get(name)?.data.first_chunk::<4>().context("This model is cut off")?;
        let scale = f32::from_le_bytes(*bytes);
        ensure!(scale.is_finite() && scale > 0.0, "{name} makes no sense");
        Ok(scale)
    }

    /// The columns, the numbers and what they were multiplied by.
    fn small_numbers(&self, name: &str) -> Result<(usize, &'a [u8], f32)> {
        let item = self.get(name)?;
        ensure!(item.kind == WEIGHTS, "{name} is of another kind");
        let size = item.rows * item.columns;
        ensure!(size > 0, "{name} is empty");
        let data = item.data.get(..size).context("This model is cut off")?;
        let scale = item.data.get(size..).and_then(|rest| rest.first_chunk::<4>()).context("This model is cut off")?;
        Ok((item.columns, data, f32::from_le_bytes(*scale)))
    }
}

/// A matrix of 8-bit weights, one row for each output.
struct Weights {
    width: usize,
    data: Vec<i8>,
    /// What the input is multiplied by before rounding.
    input: f32,
    /// What brings a product back to its real size.
    output: f32,
}

/// Room for the numbers in between, kept so that it isn't asked for thousands of times.
#[derive(Default)]
struct Room {
    small: Vec<i8>,
    products: Vec<i32>,
}

fn shrink(input: &[f32], scale: f32, small: &mut Vec<i8>) {
    small.clear();
    small.extend(input.iter().map(|value| (value * scale).round_ties_even().clamp(-127.0, 127.0) as i8));
}

impl Weights {
    fn apply(&self, input: &[f32], bias: Option<&[f32]>, room: &mut Room) -> Vec<f32> {
        shrink(input, self.input, &mut room.small);
        multiply(&room.small, &self.data, self.width, &mut room.products);
        let mut output: Vec<f32> = room.products.iter().map(|product| *product as f32 * self.output).collect();
        if let Some(bias) = bias {
            for row in output.chunks_exact_mut(bias.len()) {
                add(row, bias);
            }
        }
        output
    }
}

struct Layer {
    weights: Weights,
    bias: Vec<f32>,
}

impl Layer {
    fn apply(&self, input: &[f32], room: &mut Room) -> Vec<f32> {
        self.weights.apply(input, Some(&self.bias), room)
    }
}

fn add(to: &mut [f32], from: &[f32]) {
    for (to, from) in to.iter_mut().zip(from) {
        *to += from;
    }
}

struct Norm {
    scale: Vec<f32>,
    bias: Vec<f32>,
}

impl Norm {
    fn read(files: &Files, name: &str) -> Result<Self> {
        Ok(Self { scale: files.floats(&format!("{name}_ln_scale"))?, bias: files.floats(&format!("{name}_ln_bias"))? })
    }

    /// Adds what a part of the network worked out to what it was given, and evens the sum out.
    fn join(&self, given: &mut [f32], found: &[f32]) {
        add(given, found);
        let size = self.scale.len();
        for row in given.chunks_exact_mut(size) {
            let mean = row.iter().sum::<f32>() / size as f32;
            let spread = row.iter().map(|value| (value - mean).powi(2)).sum::<f32>() / size as f32;
            let by = 1.0 / (spread + 1e-6).sqrt();
            for ((value, scale), bias) in row.iter_mut().zip(&self.scale).zip(&self.bias) {
                *value = (*value - mean) * by * scale + bias;
            }
        }
    }
}

struct Attention {
    query: Layer,
    key: Layer,
    value: Layer,
    output: Layer,
    norm: Norm,
}

/// The words looked at, prepared once for all the words that look at them.
struct Seen {
    keys: Vec<f32>,
    values: Vec<f32>,
}

impl Attention {
    fn read(files: &Files, name: &str) -> Result<Self> {
        let layer = |part: &str| -> Result<Layer> {
            Ok(Layer {
                weights: files.weights(&format!("{name}_W{part}"))?,
                bias: files.floats(&format!("{name}_b{part}"))?,
            })
        };
        let norm = Norm::read(files, &format!("{name}_Wo"))?;
        Ok(Self { query: layer("q")?, key: layer("k")?, value: layer("v")?, output: layer("o")?, norm })
    }

    fn look_at(&self, words: &[f32], room: &mut Room) -> Seen {
        Seen { keys: self.key.apply(words, room), values: self.value.apply(words, room) }
    }

    fn apply(&self, words: &mut [f32], seen: &Seen, room: &mut Room) {
        let size = self.norm.scale.len();
        let head = size / HEADS;
        let queries = self.query.apply(words, room);
        let mut mixed = vec![0.0; queries.len()];
        let mut shares = Vec::with_capacity(seen.keys.len() / size);
        let calm = 1.0 / (head as f32).sqrt();
        for (query, mixed) in queries.chunks_exact(size).zip(mixed.chunks_exact_mut(size)) {
            for part in (0..size).step_by(head) {
                let query = &query[part..part + head];
                shares.clear();
                shares.extend(
                    seen.keys
                        .chunks_exact(size)
                        .map(|key| query.iter().zip(&key[part..part + head]).map(|(a, b)| a * b).sum::<f32>() * calm),
                );
                softmax(&mut shares);
                for (share, value) in shares.iter().zip(seen.values.chunks_exact(size)) {
                    for (to, from) in mixed[part..part + head].iter_mut().zip(&value[part..part + head]) {
                        *to += share * from;
                    }
                }
            }
        }
        self.norm.join(words, &self.output.apply(&mixed, room));
    }
}

fn softmax(values: &mut [f32]) {
    let most = values.iter().copied().fold(f32::NEG_INFINITY, f32::max);
    let mut sum = 0.0;
    for value in values.iter_mut() {
        *value = (*value - most).exp();
        sum += *value;
    }
    for value in values {
        *value /= sum;
    }
}

struct FeedForward {
    first: Layer,
    second: Layer,
    norm: Norm,
}

impl FeedForward {
    fn read(files: &Files, name: &str) -> Result<Self> {
        let layer = |part: u8| -> Result<Layer> {
            Ok(Layer {
                weights: files.weights(&format!("{name}_ffn_W{part}"))?,
                bias: files.floats(&format!("{name}_ffn_b{part}"))?,
            })
        };
        Ok(Self { first: layer(1)?, second: layer(2)?, norm: Norm::read(files, &format!("{name}_ffn_ffn"))? })
    }

    fn apply(&self, words: &mut [f32], room: &mut Room) {
        let mut wide = self.first.apply(words, room);
        for value in &mut wide {
            *value = value.max(0.0);
        }
        self.norm.join(words, &self.second.apply(&wide, room));
    }
}

/// Remembers the words so far.
struct Memory {
    input: Weights,
    forget: Layer,
    norm: Norm,
}

impl Memory {
    fn apply(&self, word: &mut [f32], cell: &mut [f32], room: &mut Room) {
        let forget = self.forget.apply(word, room);
        let input = self.input.apply(word, None, room);
        for ((cell, forget), input) in cell.iter_mut().zip(forget).zip(input) {
            let keep = 1.0 / (1.0 + (-forget).exp());
            *cell = keep * *cell + (1.0 - keep) * input;
        }
        let shown: Vec<f32> = cell.iter().map(|value| value.max(0.0)).collect();
        self.norm.join(word, &shown);
    }
}

struct EncoderLayer {
    attention: Attention,
    forward: FeedForward,
}

struct DecoderLayer {
    memory: Memory,
    attention: Attention,
    forward: FeedForward,
}

/// What each word means, as one row of small numbers.
struct Words {
    data: Vec<i8>,
    scale: f32,
}

impl Words {
    fn read(files: &Files, name: &str) -> Result<(Self, usize)> {
        let (size, data, scale) = files.small_numbers(name)?;
        Ok((Self { data: data.iter().map(|value| *value as i8).collect(), scale }, size))
    }
}

pub struct Model {
    size: usize,
    source: Words,
    /// None when both languages share the words of `source`.
    target: Option<Words>,
    encoder: Vec<EncoderLayer>,
    decoder: Vec<DecoderLayer>,
    /// What the last step's input is multiplied by before rounding. Models with two vocabularies don't say.
    output_scale: Option<f32>,
    /// How likely each word is by itself.
    output_bias: Vec<f32>,
}

impl Model {
    pub fn read(file: &[u8]) -> Result<Self> {
        let files = Files::read(file)?;
        let settings = std::str::from_utf8(files.get(SETTINGS)?.data)?;
        let setting = |name: &str| {
            settings
                .lines()
                .find_map(|line| line.strip_prefix(name)?.strip_prefix(':'))
                .map(str::trim)
                .unwrap_or_default()
        };
        // Anything else would be worked out wrongly without an error.
        for (name, wanted) in [
            ("type", "transformer"),
            ("dec-cell", "ssru"),
            ("transformer-decoder-autoreg", "rnn"),
            ("transformer-heads", "8"),
            ("transformer-postprocess", "dan"),
            ("transformer-preprocess", "\"\""),
            ("transformer-ffn-activation", "relu"),
            ("transformer-ffn-depth", "2"),
        ] {
            if setting(name) != wanted {
                bail!("This kind of model isn't known: {name} is {}", setting(name));
            }
        }
        let depth = |name: &str| {
            setting(name)
                .parse::<usize>()
                .ok()
                .filter(|depth| (1..=24).contains(depth))
                .context("The model has no depth")
        };
        let shared = files.0.contains_key("Wemb");
        let (source, size) = Words::read(&files, if shared { "Wemb" } else { "encoder_Wemb" })?;
        ensure!(size.is_multiple_of(2 * HEADS), "This kind of model isn't known");
        let target = if shared { None } else { Some(Words::read(&files, "decoder_Wemb")?.0) };
        let encoder = (1..=depth("enc-depth")?)
            .map(|layer| {
                Ok(EncoderLayer {
                    attention: Attention::read(&files, &format!("encoder_l{layer}_self"))?,
                    forward: FeedForward::read(&files, &format!("encoder_l{layer}"))?,
                })
            })
            .collect::<Result<_>>()?;
        let decoder = (1..=depth("dec-depth")?)
            .map(|layer| {
                let name = format!("decoder_l{layer}");
                Ok(DecoderLayer {
                    memory: Memory {
                        input: files.weights(&format!("{name}_rnn_W"))?,
                        forget: Layer {
                            weights: files.weights(&format!("{name}_rnn_Wf"))?,
                            bias: files.floats(&format!("{name}_rnn_bf"))?,
                        },
                        norm: Norm::read(&files, &format!("{name}_rnn_ffn"))?,
                    },
                    attention: Attention::read(&files, &format!("{name}_context"))?,
                    forward: FeedForward::read(&files, &name)?,
                })
            })
            .collect::<Result<_>>()?;
        Ok(Self {
            size,
            source,
            target,
            encoder,
            decoder,
            output_scale: files.input_scale("none_QuantMultA").ok(),
            output_bias: files.floats("decoder_ff_logit_out_b")?,
        })
    }

    pub fn shares_words(&self) -> bool {
        self.target.is_none()
    }

    /// How many words the translation is made of.
    pub fn words(&self) -> usize {
        self.output_bias.len()
    }

    fn target(&self) -> &Words {
        self.target.as_ref().unwrap_or(&self.source)
    }

    /// What a word means and where it stands.
    fn place(&self, words: &Words, word: Option<u32>, position: usize) -> Vec<f32> {
        let mut row = vec![0.0; self.size];
        if let Some(word) = word {
            let by = (self.size as f32).sqrt() / words.scale;
            let start = word as usize * self.size;
            for (value, small) in row.iter_mut().zip(&words.data[start..start + self.size]) {
                *value = f32::from(*small) * by;
            }
        }
        let half = self.size / 2;
        let step = 10_000_f32.ln() / (half as f32 - 1.0);
        for index in 0..half {
            let angle = position as f32 * (index as f32 * -step).exp();
            row[index] += angle.sin();
            row[half + index] += angle.cos();
        }
        row
    }

    /// The likeliest translation of a sentence into words out of `choice`, one word after another.
    pub fn translate(&self, sentence: &[u32], choice: &[u32]) -> Vec<u32> {
        let mut room = Room::default();
        let known = self.source.data.len() / self.size;
        let mut words: Vec<f32> = Vec::with_capacity(sentence.len() * self.size);
        for (position, word) in sentence.iter().chain([&END]).enumerate() {
            words.extend(self.place(
                &self.source,
                Some(if (*word as usize) < known { *word } else { UNKNOWN }),
                position,
            ));
        }
        for layer in &self.encoder {
            let seen = layer.attention.look_at(&words, &mut room);
            layer.attention.apply(&mut words, &seen, &mut room);
            layer.forward.apply(&mut words, &mut room);
        }
        let seen: Vec<Seen> = self.decoder.iter().map(|layer| layer.attention.look_at(&words, &mut room)).collect();

        let target = self.target();
        let mut offered = Vec::with_capacity(choice.len() * self.size);
        for word in choice {
            let start = *word as usize * self.size;
            offered.extend_from_slice(&target.data[start..start + self.size]);
        }
        let mut cells = vec![vec![0.0; self.size]; self.decoder.len()];
        let mut translation = Vec::new();
        let most = 3 * sentence.len() + 8;
        while translation.len() < most {
            let mut state = self.place(target, translation.last().copied(), translation.len());
            for ((layer, cell), seen) in self.decoder.iter().zip(&mut cells).zip(&seen) {
                layer.memory.apply(&mut state, cell, &mut room);
                layer.attention.apply(&mut state, seen, &mut room);
                layer.forward.apply(&mut state, &mut room);
            }
            let largest = || state.iter().fold(f32::MIN_POSITIVE, |most, value| value.abs().max(most));
            let scale = self.output_scale.unwrap_or_else(|| 127.0 / largest());
            let to_real = 1.0 / (scale * target.scale);
            shrink(&state, scale, &mut room.small);
            multiply(&room.small, &offered, self.size, &mut room.products);
            let likely = |(product, word): (&i32, &u32)| *product as f32 * to_real + self.output_bias[*word as usize];
            let next = room
                .products
                .iter()
                .zip(choice)
                .filter(|(_, word)| **word != UNKNOWN)
                .map(|both| (likely(both), *both.1))
                .max_by(|a, b| a.0.total_cmp(&b.0));
            match next {
                Some((_, word)) if word != END => translation.push(word),
                _ => break,
            }
        }
        translation
    }
}

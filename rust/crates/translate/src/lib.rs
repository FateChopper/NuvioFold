//! Translates subtitles on the device: no account, no key, and nothing leaves it but the download of a model.
//!
//! [`languages`] says which files are needed, [`Chain`] translates with them and [`captions`] does what is special about
//! subtitles. The models are made by Mozilla for the page translation of Firefox (Mozilla Public License 2.0).

pub mod captions;
pub mod detection;
mod kernel;
pub mod languages;
mod model;
mod shortlist;
mod vocabulary;

use anyhow::{Context, Result, ensure};
use captions::{Cue, translate_cues};
use languages::{Kind, Language, Pair};
use model::Model;
use shortlist::Shortlist;
use vocabulary::Vocabulary;

/// Translates from one language to another.
pub struct Translator {
    model: Model,
    shortlist: Option<Shortlist>,
    source: Vocabulary,
    /// None when both languages use the same.
    target: Option<Vocabulary>,
}

impl Translator {
    /// From the contents of the files.
    pub fn read(model: &[u8], shortlist: Option<&[u8]>, source: &[u8], target: Option<&[u8]>) -> Result<Self> {
        let translator = Self {
            model: Model::read(model)?,
            shortlist: shortlist.map(Shortlist::read).transpose()?,
            source: Vocabulary::read(source)?,
            target: target.map(Vocabulary::read).transpose()?,
        };
        let words = translator.target.as_ref().unwrap_or(&translator.source).len();
        ensure!(words >= translator.model.words(), "The model and its vocabulary don't belong together");
        Ok(translator)
    }

    /// Translates sentences that belong together. They share the words to choose from, which suits them better than
    /// what the word list has for each sentence alone.
    pub fn translate(&self, texts: &[&str]) -> Vec<String> {
        let sentences: Vec<_> = texts.iter().map(|text| self.source.encode(text)).collect();
        let words = self.model.words();
        let choice = match &self.shortlist {
            Some(list) => list.choose(&sentences.concat(), self.model.shares_words(), words),
            None => (0..words as u32).collect(),
        };
        let target = self.target.as_ref().unwrap_or(&self.source);
        let translate = |sentence: &Vec<u32>| match sentence.is_empty() {
            true => String::new(),
            false => target.decode(&self.model.translate(sentence, &choice)),
        };
        sentences.iter().map(translate).collect()
    }
}

/// How many captions share the words to choose from.
const TOGETHER: usize = 24;

/// The way from one language to another, over English when neither is English.
pub struct Chain {
    steps: Vec<Translator>,
    to: Language,
}

impl Chain {
    /// `file` gives the uncompressed contents of each file of `route`.
    pub fn read(
        route: &[&Pair],
        to: Language,
        mut file: impl FnMut(&languages::File) -> Result<Vec<u8>>,
    ) -> Result<Self> {
        let mut steps = Vec::new();
        for pair in route {
            let mut get = |kind| pair.files.iter().find(|file| file.kind == kind).map(&mut file).transpose();
            let model = get(Kind::Model)?.context("There is no model")?;
            let words = get(Kind::Words)?;
            let source = match get(Kind::Vocabulary)? {
                Some(both) => both,
                None => get(Kind::SourceVocabulary)?.context("There is no vocabulary")?,
            };
            steps.push(Translator::read(&model, words.as_deref(), &source, get(Kind::TargetVocabulary)?.as_deref())?);
        }
        Ok(Self { steps, to })
    }

    /// Translates captions that follow each other, on up to `threads` threads. Gives as many texts as there are captions.
    pub fn translate(&self, cues: &[Cue], threads: usize) -> Vec<String> {
        translate_cues(cues, self.to, |sentences| {
            let mut texts: Vec<String> = sentences.iter().map(|sentence| (*sentence).to_owned()).collect();
            for step in &self.steps {
                texts = step.translate_many(&texts, threads);
            }
            texts
        })
    }
}

impl Translator {
    fn translate_many(&self, texts: &[String], threads: usize) -> Vec<String> {
        // A few captions are shared out too, so that the first ones are there soon.
        let size = texts.len().div_ceil(threads.max(1)).clamp(TOGETHER / 3, TOGETHER);
        let groups: Vec<Vec<&str>> =
            texts.chunks(size).map(|group| group.iter().map(String::as_str).collect()).collect();
        let each = groups.len().div_ceil(threads.max(1)).max(1);
        std::thread::scope(|scope| {
            let work = groups.chunks(each).map(|groups| {
                scope.spawn(move || groups.iter().flat_map(|group| self.translate(group)).collect::<Vec<_>>())
            });
            let work: Vec<_> = work.collect();
            work.into_iter().flat_map(|thread| thread.join().unwrap_or_default()).collect()
        })
    }
}

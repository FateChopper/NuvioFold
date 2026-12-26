//! The languages there are models for, and how to get from one to another.

use std::sync::LazyLock;

/// Where the files are, each at its path. Mozilla's own store for the models of Firefox.
pub const BASE: &str = "https://storage.googleapis.com/moz-fx-translations-data--303e-prod-translations-data";

/// The language that all models translate to or from.
const MIDDLE: &str = "en";

/// Code, English name, own name, and the other codes that subtitles use for it.
const LANGUAGES: &[(&str, &str, &str, &str)] = &[
    ("af", "Afrikaans", "Afrikaans", "afr"),
    ("sq", "Albanian", "Shqip", "sqi alb"),
    ("ar", "Arabic", "العربية", "ara"),
    ("az", "Azerbaijani", "Azərbaycanca", "aze"),
    ("eu", "Basque", "Euskara", "eus baq"),
    ("be", "Belarusian", "Беларуская", "bel"),
    ("bn", "Bengali", "বাংলা", "ben"),
    ("bs", "Bosnian", "Bosanski", "bos"),
    ("bg", "Bulgarian", "Български", "bul"),
    ("ca", "Catalan", "Català", "cat"),
    ("zh", "Chinese (simplified)", "简体中文", "zho chi chs zhs cmn zh_cn zh_sg zh_hans ze"),
    ("zh_hant", "Chinese (traditional)", "繁體中文", "cht zht zh_tw zh_hk zh_mo yue"),
    ("hr", "Croatian", "Hrvatski", "hrv scr"),
    ("cs", "Czech", "Čeština", "ces cze"),
    ("da", "Danish", "Dansk", "dan"),
    ("nl", "Dutch", "Nederlands", "nld dut"),
    ("en", "English", "English", "eng"),
    ("et", "Estonian", "Eesti", "est"),
    ("tl", "Filipino", "Filipino", "tgl fil"),
    ("fi", "Finnish", "Suomi", "fin"),
    ("fr", "French", "Français", "fra fre"),
    ("gl", "Galician", "Galego", "glg"),
    ("de", "German", "Deutsch", "deu ger"),
    ("el", "Greek", "Ελληνικά", "ell gre gr"),
    ("gu", "Gujarati", "ગુજરાતી", "guj"),
    ("he", "Hebrew", "עברית", "heb iw"),
    ("hi", "Hindi", "हिन्दी", "hin"),
    ("hu", "Hungarian", "Magyar", "hun"),
    ("is", "Icelandic", "Íslenska", "isl ice"),
    ("id", "Indonesian", "Bahasa Indonesia", "ind in"),
    ("it", "Italian", "Italiano", "ita"),
    ("ja", "Japanese", "日本語", "jpn jp"),
    ("kn", "Kannada", "ಕನ್ನಡ", "kan"),
    ("ko", "Korean", "한국어", "kor kr"),
    ("lv", "Latvian", "Latviešu", "lav"),
    ("lt", "Lithuanian", "Lietuvių", "lit"),
    ("ms", "Malay", "Bahasa Melayu", "msa may zsm"),
    ("ml", "Malayalam", "മലയാളം", "mal"),
    ("mr", "Marathi", "मराठी", "mar"),
    ("no", "Norwegian", "Norsk", "nor nb nob nn nno"),
    ("fa", "Persian", "فارسی", "fas per"),
    ("pl", "Polish", "Polski", "pol"),
    ("pt", "Portuguese", "Português", "por pob pb"),
    ("ro", "Romanian", "Română", "ron rum mo mol"),
    ("ru", "Russian", "Русский", "rus"),
    ("sr", "Serbian", "Српски", "srp scc"),
    ("sk", "Slovak", "Slovenčina", "slk slo"),
    ("sl", "Slovenian", "Slovenščina", "slv"),
    ("es", "Spanish", "Español", "spa spl spn ea"),
    ("sv", "Swedish", "Svenska", "swe"),
    ("ta", "Tamil", "தமிழ்", "tam"),
    ("te", "Telugu", "తెలుగు", "tel"),
    ("th", "Thai", "ไทย", "tha"),
    ("tr", "Turkish", "Türkçe", "tur"),
    ("uk", "Ukrainian", "Українська", "ukr"),
    ("ur", "Urdu", "اردو", "urd"),
    ("ug", "Uyghur", "ئۇيغۇرچە", "uig"),
    ("vi", "Vietnamese", "Tiếng Việt", "vie"),
];

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub struct Language {
    pub code: &'static str,
    pub name: &'static str,
    /// What its speakers call it.
    pub own_name: &'static str,
}

impl Language {
    /// By any code that add-ons and video files use, such as `el`, `ell`, `gre` or `el-GR`.
    pub fn find(code: &str) -> Option<Self> {
        let code = code.trim().to_lowercase().replace('-', "_");
        let by = |code: &str| {
            LANGUAGES.iter().find(|(known, name, own, others)| {
                *known == code
                    || others.split(' ').any(|other| other == code)
                    || name.eq_ignore_ascii_case(code)
                    || own.to_lowercase() == code
            })
        };
        let found = by(&code).or_else(|| {
            let (language, region) = code.split_once('_')?;
            by(if matches!(language, "zh" | "zho" | "chi") && region.contains("hant") { "zh_hant" } else { language })
        })?;
        Some(Self::of(found))
    }

    fn of(&(code, name, own_name, _): &(&'static str, &'static str, &'static str, &'static str)) -> Self {
        Self { code, name, own_name }
    }

    /// All of them, by their English names.
    pub fn all() -> impl Iterator<Item = Self> {
        LANGUAGES.iter().map(Self::of)
    }

    /// What its models call it when it is translated from.
    fn as_source(self) -> &'static str {
        // One model reads all three, in both alphabets.
        if matches!(self.code, "sr" | "hr" | "bs") { "hbs" } else { self.code }
    }

    /// Whether it is written without spaces and can be broken anywhere. Thai has spaces between phrases, and words
    /// that mustn't be broken.
    pub fn is_unspaced(self) -> bool {
        matches!(self.code, "ja" | "zh" | "zh_hant")
    }
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum Kind {
    Model,
    Words,
    /// For both languages.
    Vocabulary,
    SourceVocabulary,
    TargetVocabulary,
}

/// One compressed file of a model.
#[derive(Debug, Clone, Copy)]
pub struct File {
    pub kind: Kind,
    pub path: &'static str,
    pub bytes: u64,
    pub sha256: &'static str,
}

/// What translates between one pair of languages.
#[derive(Debug, Clone)]
pub struct Pair {
    pub from: &'static str,
    pub to: &'static str,
    pub files: Vec<File>,
}

impl Pair {
    pub fn bytes(&self) -> u64 {
        self.files.iter().map(|file| file.bytes).sum()
    }
}

static PAIRS: LazyLock<Vec<Pair>> = LazyLock::new(|| {
    let mut pairs: Vec<Pair> = Vec::new();
    for line in include_str!("models.tsv").lines() {
        let mut parts = line.split('\t');
        let mut next = || parts.next().unwrap_or_default();
        let (from, to, kind) = (next(), next(), next());
        let kind = match kind {
            "model" => Kind::Model,
            "words" => Kind::Words,
            "source" => Kind::SourceVocabulary,
            "target" => Kind::TargetVocabulary,
            _ => Kind::Vocabulary,
        };
        let file = File { kind, path: next(), bytes: next().parse().unwrap_or_default(), sha256: next() };
        match pairs.last_mut().filter(|pair| pair.from == from && pair.to == to) {
            Some(pair) => pair.files.push(file),
            None => pairs.push(Pair { from, to, files: vec![file] }),
        }
    }
    pairs
});

/// The models that lead from one language to another, one after the other. Empty when nothing has to be done, None when
/// there is no way.
pub fn route(from: Language, to: Language) -> Option<Vec<&'static Pair>> {
    if from == to {
        return Some(Vec::new());
    }
    let pair = |from: &str, to: &str| PAIRS.iter().find(|pair| pair.from == from && pair.to == to);
    let mut steps = Vec::new();
    if from.code != MIDDLE {
        steps.push(pair(from.as_source(), MIDDLE)?);
    }
    if to.code != MIDDLE {
        steps.push(pair(MIDDLE, to.code)?);
    }
    Some(steps)
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn every_language_leads_to_every_other() {
        for from in Language::all() {
            for to in Language::all() {
                let steps = route(from, to).unwrap_or_else(|| panic!("{} to {}", from.name, to.name));
                assert!(steps.len() <= 2);
                for pair in steps {
                    let has = |kind| pair.files.iter().any(|file| file.kind == kind);
                    assert!(has(Kind::Model) && has(Kind::Words), "{} to {}", pair.from, pair.to);
                    assert!(has(Kind::Vocabulary) || has(Kind::SourceVocabulary) && has(Kind::TargetVocabulary));
                    assert!(pair.files.iter().all(|file| file.sha256.len() == 64 && file.bytes > 0));
                }
            }
        }
    }

    #[test]
    fn finds_a_language_by_the_codes_in_use() {
        let code = |text| Language::find(text).map(|language| language.code);
        assert_eq!(code("ell"), Some("el"));
        assert_eq!(code("gre"), Some("el"));
        assert_eq!(code("el-GR"), Some("el"));
        assert_eq!(code("Greek"), Some("el"));
        assert_eq!(code("pt-BR"), Some("pt"));
        assert_eq!(code("pob"), Some("pt"));
        assert_eq!(code("zh-TW"), Some("zh_hant"));
        assert_eq!(code("zh-Hant-HK"), Some("zh_hant"));
        assert_eq!(code("zh-CN"), Some("zh"));
        assert_eq!(code("nob"), Some("no"));
        assert_eq!(code("und"), None);
        assert_eq!(code(""), None);
        let mut codes: Vec<_> =
            LANGUAGES.iter().flat_map(|(code, _, _, others)| others.split(' ').chain([*code])).collect();
        let all = codes.len();
        codes.sort_unstable();
        codes.dedup();
        assert_eq!(codes.len(), all, "one code for two languages");
    }
}

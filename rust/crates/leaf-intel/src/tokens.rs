//! Words for keyword search, and a cautious token estimate for context budgets.

use unicode_segmentation::UnicodeSegmentation;

/// Common English words that carry no meaning for search.
const STOPWORDS: &[&str] = &[
    "a", "an", "and", "are", "as", "at", "be", "but", "by", "for", "from", "has", "have", "in", "is", "it",
    "its", "of", "on", "or", "that", "the", "this", "to", "was", "were", "which", "with",
];

/// Search terms in [text]: Unicode words, lowercased, without stopwords. Words in every script
/// are kept as they are (no stemming), so Indian-language text is searchable too.
pub fn terms(text: &str) -> Vec<String> {
    text.unicode_words()
        .map(str::to_lowercase)
        .filter(|w| !STOPWORDS.contains(&w.as_str()))
        .collect()
}

/// Characters per token for each writing system, rounded towards more tokens. Small on-device
/// models' tokenizers split Indic and CJK text far finer than English, so one rate for all
/// scripts would overflow the context. Phase 2 recalibrates these against the real tokenizer.
const LATIN_CHARS_PER_TOKEN: f32 = 4.0;
const INDIC_CHARS_PER_TOKEN: f32 = 1.5;
const CJK_CHARS_PER_TOKEN: f32 = 1.2;
const OTHER_CHARS_PER_TOKEN: f32 = 2.0;
const SAFETY: f32 = 1.1;

/// Estimated model tokens for [text]; never less than the real count for typical text.
pub fn estimate_tokens(text: &str) -> u32 {
    let (mut latin, mut indic, mut cjk, mut other) = (0u32, 0u32, 0u32, 0u32);
    for c in text.chars() {
        let u = c as u32;
        match u {
            0..=0x058F | 0x1E00..=0x1EFF | 0x2000..=0x206F => latin += 1,
            0x0900..=0x0DFF => indic += 1,
            0x3040..=0x30FF | 0x3400..=0x4DBF | 0x4E00..=0x9FFF | 0xAC00..=0xD7AF | 0xF900..=0xFAFF => cjk += 1,
            _ => other += 1,
        }
    }
    let est = latin as f32 / LATIN_CHARS_PER_TOKEN
        + indic as f32 / INDIC_CHARS_PER_TOKEN
        + cjk as f32 / CJK_CHARS_PER_TOKEN
        + other as f32 / OTHER_CHARS_PER_TOKEN;
    (est * SAFETY).ceil() as u32
}

/// Splits [text] into sentences (keeping their punctuation and trailing space).
pub fn sentences(text: &str) -> Vec<&str> {
    text.split_sentence_bounds().filter(|s| !s.trim().is_empty()).collect()
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn terms_lowercase_and_drop_stopwords() {
        assert_eq!(terms("The Penalty clause, in Section 4.2"), ["penalty", "clause", "section", "4.2"]);
        assert_eq!(terms("किराया का भुगतान"), ["किराया", "का", "भुगतान"]);
    }

    #[test]
    fn estimate_is_script_aware() {
        let english = "The quick brown fox jumps over the lazy dog."; // 44 chars
        assert_eq!(estimate_tokens(english), 13);
        let hindi = "किराया का भुगतान"; // 16 chars: 14 Devanagari + 2 spaces
        let h = estimate_tokens(hindi);
        assert!(h >= 10, "{h}");
        assert_eq!(estimate_tokens(""), 0);
    }

    #[test]
    fn splits_sentences() {
        assert_eq!(sentences("One. Two? Three"), ["One. ", "Two? ", "Three"]);
    }
}

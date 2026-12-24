use crate::config::{DictionaryEntry, VoiceSnippet};

/// Apply local deterministic post-processing to raw transcription output:
/// 1. Clean Style filler removal (Arabic + English hesitations) when `style == "clean"`.
/// 2. Custom Dictionary replacements (longest-match-first, case-insensitive & Arabic-diacritic-safe,
///    single non-overlapping pass so `"Sawt" -> "Sawt Flow"` never loops).
/// 3. Spoken Voice Snippet expansion (full-utterance exact match ignoring outer punctuation, plus
///    inline boundary-aware single non-overlapping pass preserving multiline `\n`).
pub fn apply(
    raw_text: &str,
    style: &str,
    dictionary: &[DictionaryEntry],
    snippets: &[VoiceSnippet],
) -> String {
    let trimmed = raw_text.trim();
    if trimmed.is_empty() {
        return String::new();
    }

    let mut text = trimmed.to_string();

    if style.eq_ignore_ascii_case("clean") {
        text = strip_fillers(&text);
    }

    if !dictionary.is_empty() {
        text = apply_dictionary(&text, dictionary);
    }

    if !snippets.is_empty() {
        text = apply_snippets(&text, snippets);
    }

    tidy_whitespace_preserve_newlines(&text)
}

#[derive(Debug, Clone, Copy)]
struct NormChar {
    ch: char,
    start: usize,
    end: usize,
}

#[inline]
fn is_arabic_diacritic(ch: char) -> bool {
    matches!(ch, '\u{064B}'..='\u{065F}' | '\u{0670}' | '\u{0640}')
}

#[inline]
fn is_word_char(ch: char) -> bool {
    ch.is_alphanumeric() || ch == '_' || is_arabic_diacritic(ch)
}

fn normalize_with_spans(s: &str) -> Vec<NormChar> {
    let mut out: Vec<NormChar> = Vec::with_capacity(s.len());
    for (start, ch) in s.char_indices() {
        let end = start + ch.len_utf8();
        if is_arabic_diacritic(ch) {
            if let Some(last) = out.last_mut() {
                last.end = end;
            }
            continue;
        }
        if ch == ' ' || ch == '\t' {
            if let Some(last) = out.last_mut() {
                if last.ch == ' ' {
                    last.end = end;
                    continue;
                }
            }
            out.push(NormChar {
                ch: ' ',
                start,
                end,
            });
            continue;
        }
        match ch {
            'أ' | 'إ' | 'آ' | 'ٱ' => out.push(NormChar {
                ch: 'ا',
                start,
                end,
            }),
            _ => {
                for lc in ch.to_lowercase() {
                    out.push(NormChar { ch: lc, start, end });
                }
            }
        }
    }
    out
}

fn normalize_pattern(s: &str) -> Vec<char> {
    let mut out = Vec::with_capacity(s.len());
    let mut prev_space = false;
    for ch in s.trim().chars() {
        if is_arabic_diacritic(ch) {
            continue;
        }
        if ch == ' ' || ch == '\t' {
            if !prev_space {
                out.push(' ');
                prev_space = true;
            }
            continue;
        }
        prev_space = false;
        match ch {
            'أ' | 'إ' | 'آ' | 'ٱ' => out.push('ا'),
            _ => {
                for lc in ch.to_lowercase() {
                    out.push(lc);
                }
            }
        }
    }
    out
}

fn matches_at_with_boundaries(norm: &[NormChar], idx: usize, pat: &[char]) -> bool {
    let pat_len = pat.len();
    if pat_len == 0 || idx + pat_len > norm.len() {
        return false;
    }

    // Forbid matching across a partial original source character (e.g., 'İ'.to_lowercase() -> 'i' + '\u{0307}')
    if idx > 0 && norm[idx - 1].start == norm[idx].start {
        return false;
    }
    if idx + pat_len < norm.len() && norm[idx + pat_len].start == norm[idx + pat_len - 1].start {
        return false;
    }

    // Check preceding boundary when pattern begins with a word char
    if is_word_char(pat[0]) && idx > 0 && is_word_char(norm[idx - 1].ch) {
        return false;
    }

    // Check trailing boundary when pattern ends with a word char
    if is_word_char(pat[pat_len - 1])
        && idx + pat_len < norm.len()
        && is_word_char(norm[idx + pat_len].ch)
    {
        return false;
    }

    for (offset, &expected) in pat.iter().enumerate() {
        if norm[idx + offset].ch != expected {
            return false;
        }
    }
    true
}

fn preceding_word_normalized(norm: &[NormChar], idx: usize) -> Option<String> {
    let mut end = idx;
    while end > 0 && !is_word_char(norm[end - 1].ch) {
        end -= 1;
    }
    if end == 0 {
        return None;
    }
    let mut start = end;
    while start > 0 && is_word_char(norm[start - 1].ch) {
        start -= 1;
    }
    Some(norm[start..end].iter().map(|n| n.ch).collect())
}

fn strip_fillers(input: &str) -> String {
    const ALWAYS_FILLERS: &[&str] = &[
        // Arabic hesitation fillers (normalized alef)
        "امممم", "اممم", "امم", "اههه", "اهه", "ااه", "اها", "هاه", "اه",
        // English hesitation fillers
        "ummm", "umm", "um", "uhhh", "uhh", "uh", "erm", "er", "hmmm", "hmm",
    ];
    const YANI_PROTECTED_PREV: &[&str] = &["هذا", "ماذا", "وش", "شو", "لا", "ما", "الي", "اللي"];

    let patterns: Vec<Vec<char>> = ALWAYS_FILLERS.iter().map(|p| normalize_pattern(p)).collect();
    let yani_pat = normalize_pattern("يعني");

    let norm = normalize_with_spans(input);
    if norm.is_empty() {
        return String::new();
    }

    let mut out = String::with_capacity(input.len());
    let mut last_byte = 0usize;
    let mut i = 0usize;
    let mut emitted_any_word = false;

    while i < norm.len() {
        let cur_ch = norm[i].ch;
        let can_start_word = !is_word_char(cur_ch) || i == 0 || !is_word_char(norm[i - 1].ch);
        let mid_source_char = i > 0 && norm[i - 1].start == norm[i].start;
        let mut matched_len: Option<usize> = None;

        if can_start_word && !mid_source_char {
            for pat in &patterns {
                if pat[0] == cur_ch && matches_at_with_boundaries(&norm, i, pat) {
                    matched_len = Some(pat.len());
                    break;
                }
            }

            // Contextual Arabic filler "يعني" (only when punctuated or leading in multi-word phrase
            // and NOT preceded by meaningful demonstrative/question words like "هذا يعني")
            if matched_len.is_none()
                && yani_pat.first() == Some(&cur_ch)
                && matches_at_with_boundaries(&norm, i, &yani_pat)
            {
                let after_idx = i + yani_pat.len();
                let prev_word = preceding_word_normalized(&norm, i);
                let is_protected = prev_word
                    .as_deref()
                    .map(|w| YANI_PROTECTED_PREV.contains(&w))
                    .unwrap_or(false);
                let followed_by_comma = after_idx < norm.len()
                    && matches!(norm[after_idx].ch, '،' | ',');
                let has_following_word = norm[after_idx..].iter().any(|n| is_word_char(n.ch));
                let is_leading_clause = !emitted_any_word && has_following_word;

                if !is_protected && (followed_by_comma || is_leading_clause) {
                    matched_len = Some(yani_pat.len());
                }
            }
        }

        if let Some(len) = matched_len {
            let mut next_i = i + len;
            // Also drop an immediately following comma attached to the removed filler
            if next_i < norm.len() && matches!(norm[next_i].ch, '،' | ',') {
                next_i += 1;
            }
            // Advance byte cursor past the removed filler span
            last_byte = norm[next_i - 1].end;
            i = next_i;
        } else {
            let item = norm[i];
            if is_word_char(item.ch) {
                emitted_any_word = true;
            }
            if item.end > last_byte {
                let slice_start = item.start.max(last_byte);
                if slice_start < item.end {
                    out.push_str(&input[slice_start..item.end]);
                }
                last_byte = item.end;
            }
            i += 1;
        }
    }

    if last_byte < input.len() {
        out.push_str(&input[last_byte..]);
    }

    tidy_punctuation(&out)
}

fn replace_all_non_overlapping(input: &str, rules: &[(Vec<char>, &str)]) -> String {
    if rules.is_empty() || input.is_empty() {
        return input.to_string();
    }

    let norm = normalize_with_spans(input);
    if norm.is_empty() {
        return input.to_string();
    }

    // Index rules by first normalized character (preserving longest-match-first ordering)
    let mut by_first_char: std::collections::HashMap<char, Vec<usize>> =
        std::collections::HashMap::with_capacity(rules.len().min(64));
    for (idx, (pat, _)) in rules.iter().enumerate() {
        if let Some(&first) = pat.first() {
            by_first_char.entry(first).or_default().push(idx);
        }
    }

    let mut out = String::with_capacity(input.len());
    let mut last_byte = 0usize;
    let mut i = 0usize;

    while i < norm.len() {
        let cur_ch = norm[i].ch;
        let can_start = !is_word_char(cur_ch) || i == 0 || !is_word_char(norm[i - 1].ch);
        let mid_source_char = i > 0 && norm[i - 1].start == norm[i].start;

        let mut matched: Option<(usize, &str)> = None;
        if can_start && !mid_source_char {
            if let Some(candidates) = by_first_char.get(&cur_ch) {
                for &rule_idx in candidates {
                    let (pat, replacement) = &rules[rule_idx];
                    if matches_at_with_boundaries(&norm, i, pat) {
                        matched = Some((pat.len(), *replacement));
                        break;
                    }
                }
            }
        }

        if let Some((len, replacement)) = matched {
            let span_start = norm[i].start;
            if span_start > last_byte {
                out.push_str(&input[last_byte..span_start]);
            }
            out.push_str(replacement);
            last_byte = norm[i + len - 1].end;
            i += len;
        } else {
            let item = norm[i];
            if item.end > last_byte {
                let slice_start = item.start.max(last_byte);
                if slice_start < item.end {
                    out.push_str(&input[slice_start..item.end]);
                }
                last_byte = item.end;
            }
            i += 1;
        }
    }

    if last_byte < input.len() {
        out.push_str(&input[last_byte..]);
    }

    out
}

fn apply_dictionary(input: &str, dictionary: &[DictionaryEntry]) -> String {
    let mut rules: Vec<(Vec<char>, &str)> = dictionary
        .iter()
        .filter_map(|e| {
            let pat = normalize_pattern(&e.spoken);
            if pat.is_empty() {
                None
            } else {
                Some((pat, e.replacement.as_str()))
            }
        })
        .collect();

    // Longest-match-first so multi-word entries beat shorter prefix entries
    rules.sort_by(|a, b| b.0.len().cmp(&a.0.len()));
    replace_all_non_overlapping(input, &rules)
}

fn strip_outer_punctuation(s: &str) -> &str {
    const OUTER_PUNCT: &[char] = &['.', ',', '!', '?', '؟', '،', '؛', ':', '…', '"', '\''];
    s.trim().trim_matches(OUTER_PUNCT).trim()
}

fn apply_snippets(input: &str, snippets: &[VoiceSnippet]) -> String {
    let mut rules: Vec<(Vec<char>, &str)> = snippets
        .iter()
        .filter_map(|s| {
            let pat = normalize_pattern(&s.trigger);
            if pat.is_empty() {
                None
            } else {
                Some((pat, s.expansion.as_str()))
            }
        })
        .collect();

    if rules.is_empty() {
        return input.to_string();
    }

    rules.sort_by(|a, b| b.0.len().cmp(&a.0.len()));

    // 1. Exact full-utterance match ignoring outer punctuation
    let stripped = strip_outer_punctuation(input);
    let whole_norm = normalize_pattern(stripped);
    if !whole_norm.is_empty() {
        for (pat, expansion) in &rules {
            if *pat == whole_norm {
                return (*expansion).to_string();
            }
        }
    }

    // 2. Inline boundary-aware expansion (single non-overlapping pass)
    replace_all_non_overlapping(input, &rules)
}

fn tidy_punctuation(input: &str) -> String {
    let mut s = input.to_string();
    for (bad, good) in [
        (" ،", "،"),
        (" ,", ","),
        (" .", "."),
        (" ؟", "؟"),
        (" ?", "?"),
        (" !", "!"),
        (" ؛", "؛"),
        (" :", ":"),
        ("،،", "،"),
        (",,", ","),
    ] {
        while s.contains(bad) {
            s = s.replace(bad, good);
        }
    }
    let trimmed = s.trim();
    let stripped = trimmed
        .trim_start_matches(|c| matches!(c, '،' | ',' | '؛'))
        .trim();
    stripped.to_string()
}

fn tidy_whitespace_preserve_newlines(input: &str) -> String {
    let lines: Vec<String> = input
        .split('\n')
        .map(|line| {
            let mut collapsed = String::with_capacity(line.len());
            let mut prev_space = false;
            for ch in line.trim().chars() {
                if ch == ' ' || ch == '\t' {
                    if !prev_space {
                        collapsed.push(' ');
                        prev_space = true;
                    }
                } else {
                    collapsed.push(ch);
                    prev_space = false;
                }
            }
            collapsed
        })
        .collect();

    lines.join("\n").trim().to_string()
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn clean_style_removes_fillers_and_verbatim_preserves_them() {
        let raw = "اممم، أرسل التقرير um قبل الساعة أربعة uh اليوم.";
        let cleaned = apply(raw, "clean", &[], &[]);
        assert_eq!(cleaned, "أرسل التقرير قبل الساعة أربعة اليوم.");

        let verbatim = apply(raw, "verbatim", &[], &[]);
        assert!(verbatim.contains("اممم"));
        assert!(verbatim.contains("um"));
        assert!(verbatim.contains("uh"));

        // Meaningful Arabic "هذا يعني" must NOT be stripped in clean mode
        let meaningful = apply("هذا يعني أن النظام جاهز.", "clean", &[], &[]);
        assert_eq!(meaningful, "هذا يعني أن النظام جاهز.");
    }

    #[test]
    fn dictionary_replaces_case_insensitive_and_arabic_diacritics_without_looping() {
        let dict = vec![
            DictionaryEntry {
                id: "1".into(),
                spoken: "كوهير".into(),
                replacement: "Cohere".into(),
            },
            DictionaryEntry {
                id: "2".into(),
                spoken: "Sawt".into(),
                replacement: "Sawt Flow".into(),
            },
        ];

        // Arabic tashkeel/tanween + English case-insensitivity + non-looping self-containing replacement
        let out = apply("نستخدم كوهِيرٌ داخل sawt اليوم", "clean", &dict, &[]);
        assert_eq!(out, "نستخدم Cohere داخل Sawt Flow اليوم");
    }

    #[test]
    fn snippets_expand_exact_and_inline_after_clean_and_dictionary() {
        let snippets = vec![
            VoiceSnippet {
                id: "s1".into(),
                trigger: "إيميلي".into(),
                expansion: "aziz@sawtstudio.dev".into(),
            },
            VoiceSnippet {
                id: "s2".into(),
                trigger: "توقيعي".into(),
                expansion: "تحياتي،\nعزيز".into(),
            },
        ];

        // Exact full-utterance match AFTER clean filler removal & outer punctuation trim
        let exact = apply("اممم إيميلي.", "clean", &[], &snippets);
        assert_eq!(exact, "aziz@sawtstudio.dev");

        // Inline expansion preserving multiline newline
        let inline = apply("ممتاز، أرسله على إيميلي وختمها بـ توقيعي", "clean", &[], &snippets);
        assert_eq!(inline, "ممتاز، أرسله على aziz@sawtstudio.dev وختمها بـ تحياتي،\nعزيز");
    }

    #[test]
    fn word_boundaries_prevent_mid_word_corruption() {
        let dict = vec![DictionaryEntry {
            id: "1".into(),
            spoken: "flow".into(),
            replacement: "Flow".into(),
        }];

        let out = apply("Check overflow and flow state", "clean", &dict, &[]);
        assert_eq!(out, "Check overflow and Flow state");
    }

    #[test]
    fn clean_style_strips_chained_arabic_fillers_and_preserves_standalone_yani() {
        // Chained leading fillers strip both "اممم،" and "يعني"
        assert_eq!(apply("اممم، يعني سلام", "clean", &[], &[]), "سلام");
        assert_eq!(apply("اممم، اه، يعني، سلام", "clean", &[], &[]), "سلام");

        // Standalone Arabic question "يعني؟" must NOT be stripped down to "؟"
        assert_eq!(apply("يعني؟", "clean", &[], &[]), "يعني؟");

        // Protected meaningful phrases remain untouched
        assert_eq!(apply("هذا يعني نجاح", "clean", &[], &[]), "هذا يعني نجاح");
        assert_eq!(apply("ماذا يعني هذا؟", "clean", &[], &[]), "ماذا يعني هذا؟");
        assert_eq!(apply("وش يعني؟", "clean", &[], &[]), "وش يعني؟");
    }

    #[test]
    fn multiword_dictionary_and_snippets_normalize_whitespace_and_preserve_multiline_continuation() {
        let dict = vec![DictionaryEntry {
            id: "1".into(),
            spoken: "صوت فلو".into(),
            replacement: "Sawt Flow".into(),
        }];
        let snippets = vec![VoiceSnippet {
            id: "s1".into(),
            trigger: "تحية العمل".into(),
            expansion: "مرحبا،\n، مرفق التحديث".into(),
        }];

        assert_eq!(apply("صوت اممم فلو", "clean", &dict, &[]), "Sawt Flow");
        assert_eq!(apply("صوت  فلو", "clean", &dict, &[]), "Sawt Flow");
        assert_eq!(apply("صوت\tفلو", "clean", &dict, &[]), "Sawt Flow");

        // Multi-word snippet with double space + leading comma on continuation line preserved untouched
        assert_eq!(
            apply("تحية  العمل", "clean", &[], &snippets),
            "مرحبا،\n، مرفق التحديث"
        );
    }

    #[test]
    fn verbatim_preserves_punctuation_and_unicode_multichar_lowercase_guard_protects_istanbul() {
        // Verbatim mode must never alter punctuation spacing or leading commas
        assert_eq!(
            apply(", hello , world", "verbatim", &[], &[]),
            ", hello , world"
        );

        // 'İ'.to_lowercase() -> 'i' + '\u{0307}'; dict "i" -> "I" must NOT split 'İ'
        let dict = vec![DictionaryEntry {
            id: "1".into(),
            spoken: "i".into(),
            replacement: "I".into(),
        }];
        assert_eq!(apply("İstanbul", "clean", &dict, &[]), "İstanbul");
        assert_eq!(
            apply("i am in İstanbul", "clean", &dict, &[]),
            "I am in İstanbul"
        );
    }
}

//! Text records for Java: one line each, fields split by tabs. A field never holds a tab or a line break (they're
//! turned into spaces), so Java splits plainly.

pub fn field(s: &str) -> String {
    s.replace(['\t', '\n', '\r'], " ")
}

pub fn line(fields: &[&str]) -> String {
    let mut out = fields
        .iter()
        .map(|f| field(f))
        .collect::<Vec<_>>()
        .join("\t");
    out.push('\n');
    out
}

/// The lines of a record text, each split into its fields (the reverse of `line`).
pub fn read(text: &str) -> Vec<Vec<&str>> {
    text.lines()
        .filter(|l| !l.is_empty())
        .map(|l| l.split('\t').collect())
        .collect()
}

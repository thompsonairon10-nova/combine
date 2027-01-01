//! Protocol v2. Read stderr then stdout, separated by the stderr byte count.
use std::io::{self, BufRead, BufReader, Read};

fn classify(line: &str) -> Option<&'static str> {
    let s = line.trim_start().to_ascii_lowercase();
    if s.starts_with(['"', '\'', '>', '$', '#', '\x60']) ||
        ["echo ", "printf ", "ok ", "info:", "info ", "example:", "expected:"]
            .iter().any(|p| s.starts_with(*p)) { return None; }
    let head = s.split(['"', '\'', '\x60']).next().unwrap_or("");
    if head.contains("no space left on device") || head.contains("enospc") { Some("storage") }
    else if head.contains("permission denied") || head.contains("eacces:") { Some("permission") }
    else if ["command not found", "cannot find module", "modulenotfounderror:",
             "could not resolve all files", "no such file or directory"]
             .iter().any(|p| head.contains(*p)) { Some("dependency") }
    else if s.starts_with("error[") || s.starts_with("e: file:") ||
        head.contains(": error:") || head.contains("unresolved reference") ||
        head.contains("syntaxerror:") || head.contains("error ts") { Some("compiler") }
    else if head.contains("assertionerror") || head.contains("assertion failed") ||
        s.starts_with("not ok ") || (s.starts_with("thread ") && s.contains("panicked at")) { Some("test") }
    else if s.starts_with("error:") || s.starts_with("caused by:") { Some("error") }
    else { None }
}

// Consume both streams even after a match, keeping at most 16 KiB per line.
fn scan(mut reader: impl BufRead) -> io::Result<Option<(&'static str, usize)>> {
    let mut found = None;
    let mut line = Vec::with_capacity(16384);
    let mut n = 1;
    loop {
        let buf = reader.fill_buf()?;
        let eof = buf.is_empty();
        let end = buf.iter().position(|b| *b == b'\n');
        let size = end.unwrap_or(buf.len());
        let take = size.min(16384 - line.len());
        line.extend_from_slice(&buf[..take]);
        reader.consume(size + if end.is_some() { 1 } else { 0 });
        if end.is_some() || eof {
            if found.is_none() || matches!(found, Some(("error", _))) {
                if let Some(kind) = classify(&String::from_utf8_lossy(&line)) {
                    if found.is_none() || kind != "error" { found = Some((kind, n)); }
                }
            }
            if eof { break; }
            n += 1;
            line.clear();
        }
    }
    Ok(found)
}

fn main() -> io::Result<()> {
    let arg = std::env::args().nth(1).unwrap_or_default();
    let len: u64 = arg.parse().map_err(|_| io::Error::from(io::ErrorKind::InvalidInput))?;
    let mut input = BufReader::new(io::stdin().lock());
    let mut first = (&mut input).take(len);
    let err = scan(&mut first)?;
    if first.limit() != 0 { return Err(io::ErrorKind::UnexpectedEof.into()); }
    let out = scan(input)?;
    let pick = match (err, out) {
        (Some(("error", _)), Some((k, n))) if k != "error" => Some(("stdout", k, n)),
        (Some((k, n)), _) => Some(("stderr", k, n)),
        (_, Some((k, n))) => Some(("stdout", k, n)),
        _ => None,
    };
    if let Some((stream, kind, n)) = pick { println!("v2 {} {} {}", stream, kind, n); }
    Ok(())
}

//! Powers diagnostic scanner. Input is a bounded, redacted UTF-8 log.
//! Output is a category and a 1-based line number, never log content.
use std::io::{self, Read};

fn classify(line: &str) -> Option<&'static str> {
    let s = line.trim_start().to_ascii_lowercase();
    if s.contains("no space left on device") || s.contains("enospc") {
        Some("storage")
    } else if s.contains("permission denied") || s.contains("eacces:") {
        Some("permission")
    } else if s.contains("command not found") || s.contains("cannot find module")
        || s.contains("modulenotfounderror:") || s.contains("could not resolve all files")
        || s.contains("no such file or directory") {
        Some("dependency")
    } else if s.starts_with("error[") || s.starts_with("e: file:")
        || s.contains(": error:") || s.contains("unresolved reference")
        || s.contains("syntaxerror:") || s.contains("error ts") {
        Some("compiler")
    } else if s.contains("assertionerror") || s.contains("assertion failed")
        || s.starts_with("not ok ") || s.contains("panicked at") {
        Some("test")
    } else if s.starts_with("error:") || s.starts_with("caused by:") {
        Some("error")
    } else {
        None
    }
}

fn main() -> io::Result<()> {
    let mut input = String::new();
    io::stdin().lock().take(1_048_577).read_to_string(&mut input)?;
    if input.len() > 1_048_576 { return Ok(()); }
    let mut generic = None;
    for (i, line) in input.lines().enumerate() {
        if let Some(kind) = classify(line) {
            if kind == "error" {
                generic.get_or_insert(i + 1);
            } else {
                println!("{} {}", kind, i + 1);
                return Ok(());
            }
        }
    }
    if let Some(n) = generic { println!("error {}", n); }
    Ok(())
}

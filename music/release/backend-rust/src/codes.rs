use rand::rngs::OsRng;
use rand::Rng;

pub const ALPHABET: &[u8] = b"0123456789ABCDEFGHJKMNPQRSTUVWXYZ";
pub const CODE_LENGTH: usize = 6;

pub fn new_code() -> String {
    let mut rng = OsRng;
    let mut out = String::with_capacity(CODE_LENGTH);
    for _ in 0..CODE_LENGTH {
        let idx = rng.gen_range(0..ALPHABET.len());
        out.push(ALPHABET[idx] as char);
    }
    out
}

pub fn normalise(raw: &str) -> String {
    let mut out = String::with_capacity(raw.len());
    for ch in raw.trim().to_uppercase().chars() {
        if !ch.is_alphanumeric() {
            continue;
        }
        match ch {
            'I' | 'L' => out.push('1'),
            'O' => out.push('0'),
            other => out.push(other),
        }
    }
    out
}

pub fn is_valid(code: &str) -> bool {
    if code.len() != CODE_LENGTH {
        return false;
    }
    code.bytes().all(|b| ALPHABET.contains(&b))
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn generates_valid_codes_and_normalises_confusables() {
        for _ in 0..25 {
            let code = new_code();
            assert_eq!(code.len(), CODE_LENGTH);
            assert!(is_valid(&code));
        }
        assert_eq!(normalise(" iL-o23 "), "11023");
        assert!(is_valid(&normalise("ab-ilo2")));
        assert!(!is_valid("ABC12"));
    }
}

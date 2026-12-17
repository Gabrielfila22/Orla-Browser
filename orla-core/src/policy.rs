#![forbid(unsafe_code)]
// Permission bits: location, camera, microphone, persistent storage, DRM.
// A positive decision only permits asking the user, never grants access.
const KNOWN: i32 = 0b11111;
const TRUSTED_FOREGROUND: i32 = 0b111; // visible, secure, same top-level origin
pub fn may_prompt(kind: i32, context: i32, blocked: i32) -> bool {
    context == TRUSTED_FOREGROUND
        && matches!(kind, 1 | 2 | 4 | 6 | 8 | 16)
        && blocked & !KNOWN == 0
        && kind & blocked == 0
}

// HTTP(S) only. Exactly the parsed scheme and host bits; reject any warning
// (userinfo, control characters, ambiguous authority, malformed URI) or unknown flags.
pub fn address(flags: i32, port: i32) -> bool {
    flags == 0b11 && (port == -1 || (1..=65535).contains(&port))
}

// Conservative thresholds. Caller must supply an actual snapshot, and skip media,
// prompts, protected pages and tabs still loading. Always retain the foreground tab.
pub fn suspend(protected: i32, idle_ms: i64, live: i32, pressure: i32) -> bool {
    let (budget, timeout) = match pressure {
        0 => (6, 600_000),
        1 => (3, 120_000),
        2 => (1, 30_000),
        _ => return false,
    };
    protected == 0 && live > budget && idle_ms >= timeout
}

#[cfg(test)]
mod tests {
    use super::*;
    #[test]
    fn all_permissions_require_foreground_and_origin() {
        for k in -1..=32 {
            for ctx in -1..=8 {
                for mask in -1..=32 {
                    let allow = may_prompt(k, ctx, mask);
                    if allow {
                        assert_eq!(ctx, 7);
                        assert_eq!(k & mask, 0);
                        assert!([1, 2, 4, 6, 8, 16].contains(&k));
                    }
                }
            }
        }
        assert!(may_prompt(6, 7, 1));
        assert!(!may_prompt(6, 7, 4));
        assert!(!may_prompt(1, 7, i32::MIN));
    }
    #[test]
    fn no_ambiguous_addresses() {
        for flag in [0, 1, 2, 7, 11, 15, i32::MIN, i32::MAX] {
            assert!(!address(flag, 443));
        }
        for port in [i32::MIN, -2, 0, 65536, i32::MAX] {
            assert!(!address(3, port));
        }
        for port in [-1, 1, 443, 65535] {
            assert!(address(3, port));
        }
    }
    #[test]
    fn suspension_boundary_and_guards() {
        for (pressure, cap, delay) in [(0, 6, 600_000), (1, 3, 120_000), (2, 1, 30_000)] {
            assert!(!suspend(0, delay, cap, pressure));
            assert!(!suspend(0, delay - 1, cap + 1, pressure));
            assert!(suspend(0, delay, cap + 1, pressure));
            assert!(!suspend(1, i64::MAX, i32::MAX, pressure));
        }
        assert!(!suspend(0, i64::MIN, 9, 2));
        assert!(!suspend(0, i64::MAX, 9, -1));
    }
}

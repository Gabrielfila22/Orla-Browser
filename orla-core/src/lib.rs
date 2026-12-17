//! Primitive-only boundary: no Java references are dereferenced, no allocation or global state.
#![deny(unsafe_code)]
pub mod policy;

#[cfg(any(target_os = "android", feature = "host-fuzz"))]
#[allow(unsafe_code)]
mod bridge {
    use super::policy;
    use std::ffi::c_void;
    // SAFETY: symbols are unique, static methods of br.com.orla.browser.OrlaCore.
    // The first two opaque ABI arguments are never read; JNI jint/jlong map to i32/i64.
    #[unsafe(no_mangle)]
    pub extern "system" fn Java_br_com_orla_browser_OrlaCore_authorize(
        _: *mut c_void,
        _: *mut c_void,
        kind: i32,
        context: i32,
        blocked: i32,
    ) -> i32 {
        i32::from(policy::may_prompt(kind, context, blocked))
    }

    // SAFETY: see above. No panic paths, even for invalid input.
    #[unsafe(no_mangle)]
    pub extern "system" fn Java_br_com_orla_browser_OrlaCore_allowAddress(
        _: *mut c_void,
        _: *mut c_void,
        flags: i32,
        port: i32,
    ) -> i32 {
        i32::from(policy::address(flags, port))
    }

    // SAFETY: see above. No session handles or references cross the boundary.
    #[unsafe(no_mangle)]
    pub extern "system" fn Java_br_com_orla_browser_OrlaCore_shouldSuspend(
        _: *mut c_void,
        _: *mut c_void,
        protected: i32,
        idle_ms: i64,
        live: i32,
        pressure: i32,
    ) -> i32 {
        i32::from(policy::suspend(protected, idle_ms, live, pressure))
    }
}

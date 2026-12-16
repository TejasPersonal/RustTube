//! Keeps the display awake while video plays in the main or picture-in-picture window.

use gpui_kit::{App, Global, Window};

#[cfg(target_os = "linux")]
#[derive(Clone, Copy, PartialEq, Eq)]
struct RawSurface {
    display: usize,
    surface: usize,
}

#[cfg(target_os = "linux")]
#[derive(Clone, Copy, PartialEq, Eq)]
enum WindowTarget {
    Wayland(RawSurface),
    X11,
}

#[derive(Default)]
struct IdleState {
    main_hidden: bool,
    main_playing: bool,
    pip_playing: bool,
    #[cfg(target_os = "linux")]
    main: Option<WindowTarget>,
    #[cfg(target_os = "linux")]
    pip: Option<WindowTarget>,
    #[cfg(target_os = "linux")]
    wayland: Option<Wayland>,
    #[cfg(target_os = "linux")]
    guard: Option<InhibitorGuard>,
    #[cfg(target_os = "linux")]
    x11_guard: Option<x11rb::rust_connection::RustConnection>,
    #[cfg(any(target_os = "macos", windows))]
    guard: Option<display::AssertionGuard>,
    #[cfg(target_os = "linux")]
    failed: bool,
}

impl IdleState {
    fn visible_main_playing(&self) -> bool {
        self.main_playing && !self.main_hidden
    }

    #[cfg(any(not(target_os = "linux"), test))]
    fn should_inhibit(&self) -> bool {
        self.pip_playing || self.visible_main_playing()
    }
}

/// App-global playback inhibition state.
#[derive(Default)]
pub struct IdleInhibit(IdleState);
impl Global for IdleInhibit {}

fn state(cx: &mut App) -> &mut IdleState {
    &mut cx.default_global::<IdleInhibit>().0
}

pub fn set_main_window(cx: &mut App, window: &Window) {
    #[cfg(target_os = "linux")]
    {
        let s = state(cx);
        s.main = window_target(window);
        apply(s);
    }
    #[cfg(not(target_os = "linux"))]
    let _ = (cx, window);
}

pub fn set_pip_window(cx: &mut App, window: Option<&Window>) {
    let s = state(cx);
    if window.is_none() {
        s.pip_playing = false;
    }
    #[cfg(target_os = "linux")]
    {
        s.pip = window.and_then(window_target);
    }
    apply(s);
}

pub fn set_main_visible(cx: &mut App, visible: bool) {
    let s = state(cx);
    let hidden = !visible;
    if s.main_hidden == hidden {
        return;
    }
    s.main_hidden = hidden;
    apply(s);
}

/// A player only updates the surfaces it owns.
pub fn set_playing(cx: &mut App, main: Option<bool>, pip: Option<bool>) {
    let s = state(cx);
    let main = main.unwrap_or(s.main_playing);
    let pip = pip.unwrap_or(s.pip_playing);
    if (s.main_playing, s.pip_playing) != (main, pip) {
        s.main_playing = main;
        s.pip_playing = pip;
        apply(s);
    }
}

/// Explicit release, used when the app is about to quit.
pub fn release(cx: &mut App) {
    let s = state(cx);
    s.main_playing = false;
    s.pip_playing = false;
    apply(s);
    // Drop the inhibitor and the guest connection before GPUI tears down the
    // display it borrows; keeping Wayland proxies alive past that point can
    // crash on quit.
    #[cfg(target_os = "linux")]
    {
        s.wayland = None;
    }
}

#[cfg(target_os = "linux")]
fn window_target(window: &Window) -> Option<WindowTarget> {
    use raw_window_handle::{HasDisplayHandle, HasWindowHandle, RawDisplayHandle, RawWindowHandle};
    let display = window.display_handle().ok()?;
    let surface = HasWindowHandle::window_handle(window).ok()?;
    match (display.as_raw(), surface.as_raw()) {
        (RawDisplayHandle::Wayland(d), RawWindowHandle::Wayland(w)) => {
            Some(WindowTarget::Wayland(RawSurface {
                display: d.display.as_ptr() as usize,
                surface: w.surface.as_ptr() as usize,
            }))
        }
        (RawDisplayHandle::Xcb(_) | RawDisplayHandle::Xlib(_), _) => Some(WindowTarget::X11),
        _ => None,
    }
}

#[cfg(not(any(target_os = "linux", target_os = "macos", windows)))]
fn apply(_: &mut IdleState) {}

#[cfg(windows)]
mod display {
    use windows::Win32::Foundation::HANDLE;
    use windows::Win32::System::Power::{
        PowerClearRequest, PowerCreateRequest, PowerRequestDisplayRequired,
        PowerRequestSystemRequired, PowerSetRequest,
    };
    use windows::Win32::System::Threading::{
        POWER_REQUEST_CONTEXT_SIMPLE_STRING, REASON_CONTEXT, REASON_CONTEXT_0,
    };
    use windows::core::{Owned, PWSTR, Result, w};

    pub(super) struct AssertionGuard(Owned<HANDLE>);

    impl AssertionGuard {
        pub(super) fn new() -> Result<Self> {
            let context = REASON_CONTEXT {
                Version: 0,
                Flags: POWER_REQUEST_CONTEXT_SIMPLE_STRING,
                Reason: REASON_CONTEXT_0 {
                    SimpleReasonString: PWSTR(w!("RustTube video playback").as_ptr().cast_mut()),
                },
            };
            // The API reads the reason string during creation. The owned handle
            // also cleans up a partially established request if either call fails.
            unsafe {
                let request = Owned::new(PowerCreateRequest(&context)?);
                PowerSetRequest(*request, PowerRequestSystemRequired)?;
                PowerSetRequest(*request, PowerRequestDisplayRequired)?;
                Ok(Self(request))
            }
        }
    }

    impl Drop for AssertionGuard {
        fn drop(&mut self) {
            unsafe {
                let _ = PowerClearRequest(*self.0, PowerRequestDisplayRequired);
                let _ = PowerClearRequest(*self.0, PowerRequestSystemRequired);
            }
        }
    }
}

#[cfg(any(target_os = "macos", windows))]
fn apply(s: &mut IdleState) {
    if !s.should_inhibit() {
        s.guard = None;
        return;
    }
    if s.guard.is_some() {
        return;
    }
    match display::AssertionGuard::new() {
        Ok(g) => s.guard = Some(g),
        Err(e) => eprintln!("streamtube: display idle inhibit unavailable: {e}"),
    }
}

#[cfg(target_os = "macos")]
mod display {
    use anyhow::{Result, bail};
    use std::ffi::{CStr, c_char, c_void};

    type CFStringRef = *const c_void;
    type CFAllocatorRef = *const c_void;
    type IOPMAssertionID = u32;
    type IOReturn = i32;

    const K_CF_STRING_ENCODING_UTF8: u32 = 0x0800_0100;
    const K_IO_PM_ASSERTION_LEVEL_ON: u32 = 255;

    #[link(name = "CoreFoundation", kind = "framework")]
    unsafe extern "C" {
        fn CFStringCreateWithCString(
            alloc: CFAllocatorRef,
            c_str: *const c_char,
            encoding: u32,
        ) -> CFStringRef;
        fn CFRelease(cf: *const c_void);
    }

    #[link(name = "IOKit", kind = "framework")]
    unsafe extern "C" {
        fn IOPMAssertionCreateWithName(
            assertion_type: CFStringRef,
            assertion_level: u32,
            assertion_name: CFStringRef,
            assertion_id: *mut IOPMAssertionID,
        ) -> IOReturn;
        fn IOPMAssertionRelease(assertion_id: IOPMAssertionID) -> IOReturn;
    }

    struct CfString(CFStringRef);

    impl CfString {
        fn from_cstr(s: &CStr) -> Option<Self> {
            let ptr = unsafe {
                CFStringCreateWithCString(std::ptr::null(), s.as_ptr(), K_CF_STRING_ENCODING_UTF8)
            };
            if ptr.is_null() { None } else { Some(Self(ptr)) }
        }
    }

    impl Drop for CfString {
        fn drop(&mut self) {
            unsafe { CFRelease(self.0) };
        }
    }

    pub(super) struct AssertionGuard {
        id: IOPMAssertionID,
    }

    impl AssertionGuard {
        pub(super) fn new() -> Result<Self> {
            let assertion_type = CfString::from_cstr(c"PreventUserIdleDisplaySleep")
                .ok_or_else(|| anyhow::anyhow!("CFStringCreateWithCString failed for type"))?;
            let assertion_name = CfString::from_cstr(c"RustTube video playback")
                .ok_or_else(|| anyhow::anyhow!("CFStringCreateWithCString failed for name"))?;
            let mut id: IOPMAssertionID = 0;
            let rc = unsafe {
                IOPMAssertionCreateWithName(
                    assertion_type.0,
                    K_IO_PM_ASSERTION_LEVEL_ON,
                    assertion_name.0,
                    &mut id,
                )
            };
            if rc != 0 {
                bail!("IOPMAssertionCreateWithName returned {rc:#x}");
            }
            Ok(Self { id })
        }
    }

    impl Drop for AssertionGuard {
        fn drop(&mut self) {
            unsafe {
                IOPMAssertionRelease(self.id);
            }
        }
    }
}

#[cfg(target_os = "linux")]
fn apply(s: &mut IdleState) {
    let pip = if s.pip_playing { s.pip } else { None };
    let main = if s.visible_main_playing() { s.main } else { None };
    let active = pip.or(main);
    let active = match active {
        Some(WindowTarget::Wayland(surface)) => surface,
        Some(WindowTarget::X11) => {
            s.guard = None;
            if s.x11_guard.is_none() && !s.failed {
                match inhibit_x11() {
                    Ok(connection) => s.x11_guard = Some(connection),
                    Err(e) => {
                        s.failed = true;
                        eprintln!("streamtube: X11 idle inhibit unavailable: {e}");
                    }
                }
            }
            return;
        }
        None => {
            s.guard = None;
            s.x11_guard = None;
            s.failed = false;
            return;
        }
    };
    s.x11_guard = None;
    if s.failed {
        return;
    }
    if s.guard.as_ref().is_some_and(|g| g.surface == active) {
        return;
    }
    if s.wayland
        .as_ref()
        .map_or(true, |w| w.display != active.display)
    {
        s.guard = None;
        s.wayland = None;
        match Wayland::new(active) {
            Ok(w) => s.wayland = Some(w),
            Err(e) => {
                s.failed = true;
                eprintln!("streamtube: idle inhibit unavailable: {e}");
                return;
            }
        }
    }
    let Some(w) = s.wayland.as_ref() else { return };
    match w.inhibit(active) {
        Ok(g) => s.guard = Some(g),
        Err(e) => {
            s.guard = None;
            s.failed = true;
            eprintln!("streamtube: idle inhibit unavailable: {e}");
        }
    }
}

#[cfg(target_os = "linux")]
fn inhibit_x11() -> anyhow::Result<x11rb::rust_connection::RustConnection> {
    use x11rb::protocol::screensaver::ConnectionExt;
    // The X server releases the suspension when this dedicated connection closes.
    let (connection, _) = x11rb::connect(None)?;
    connection.screensaver_suspend(1)?.check()?;
    Ok(connection)
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn visible_playback_in_either_window_keeps_the_display_awake() {
        let mut state = IdleState::default();
        assert!(!state.should_inhibit());

        state.main_playing = true;
        assert!(state.should_inhibit());
        state.main_hidden = true;
        assert!(!state.should_inhibit());

        state.pip_playing = true;
        assert!(state.should_inhibit());
        state.main_playing = false;
        assert!(state.should_inhibit());
        state.pip_playing = false;
        assert!(!state.should_inhibit());

        state.main_hidden = false;
        state.main_playing = true;
        assert!(state.should_inhibit());
        state.main_playing = false;
        assert!(!state.should_inhibit());
    }
}

#[cfg(target_os = "linux")]
mod linux {
    use super::RawSurface;
    use anyhow::{Result, ensure};
    use std::ffi::c_void;
    use wayland_client::{
        Connection, Dispatch, Proxy, QueueHandle,
        backend::{Backend, ObjectId},
        delegate_noop,
        globals::{GlobalListContents, registry_queue_init},
        protocol::{wl_registry, wl_surface::WlSurface},
    };
    use wayland_protocols::wp::idle_inhibit::zv1::client::{
        zwp_idle_inhibit_manager_v1::ZwpIdleInhibitManagerV1,
        zwp_idle_inhibitor_v1::ZwpIdleInhibitorV1,
    };

    /// Empty state for the private event queue used to bind the protocol.
    #[derive(Default)]
    pub(super) struct IdleEvents;

    impl Dispatch<wl_registry::WlRegistry, GlobalListContents> for IdleEvents {
        fn event(
            _: &mut Self,
            _: &wl_registry::WlRegistry,
            _: wl_registry::Event,
            _: &GlobalListContents,
            _: &Connection,
            _: &QueueHandle<Self>,
        ) {
        }
    }
    delegate_noop!(IdleEvents: ZwpIdleInhibitManagerV1);
    delegate_noop!(IdleEvents: ZwpIdleInhibitorV1);

    pub(super) struct Wayland {
        pub(super) display: usize,
        conn: Connection,
        // The queue must stay alive for the manager/inhibitor proxies to work.
        _queue: wayland_client::EventQueue<IdleEvents>,
        qh: QueueHandle<IdleEvents>,
        manager: ZwpIdleInhibitManagerV1,
    }

    impl Wayland {
        pub(super) fn new(raw: RawSurface) -> Result<Self> {
            // GPUI already owns this display: wrap it as a guest so we never
            // close or replace its connection.
            let backend = unsafe { Backend::from_foreign_display(raw.display as *mut _) };
            let conn = Connection::from_backend(backend);
            let (globals, queue) = registry_queue_init::<IdleEvents>(&conn)?;
            let qh = queue.handle();
            let manager = globals.bind::<ZwpIdleInhibitManagerV1, IdleEvents, _>(&qh, 1..=1, ())?;
            Ok(Self {
                display: raw.display,
                conn,
                _queue: queue,
                qh,
                manager,
            })
        }

        pub(super) fn inhibit(&self, raw: RawSurface) -> Result<InhibitorGuard> {
            ensure!(raw.display == self.display, "Wayland display changed");
            let ptr = raw.surface as *mut c_void;
            let id = unsafe { ObjectId::from_ptr(WlSurface::interface(), ptr.cast()) }?;
            let surface = WlSurface::from_id(&self.conn, id)?;
            let inhibitor = self.manager.create_inhibitor(&surface, &self.qh, ());
            self.conn.flush()?;
            Ok(InhibitorGuard {
                inhibitor,
                conn: self.conn.clone(),
                surface: raw,
            })
        }
    }

    pub(super) struct InhibitorGuard {
        inhibitor: ZwpIdleInhibitorV1,
        conn: Connection,
        pub(super) surface: RawSurface,
    }

    impl Drop for InhibitorGuard {
        fn drop(&mut self) {
            self.inhibitor.destroy();
            let _ = self.conn.flush();
        }
    }
}

#[cfg(target_os = "linux")]
use linux::{InhibitorGuard, Wayland};

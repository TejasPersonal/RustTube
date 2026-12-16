# Patches to `gpui-pre`

Copy of [gpui-pre 0.3.12](https://crates.io/crates/gpui-pre) (Zed's `gpui`
crate, Apache-2.0) with one fix in `src/gestures.rs`.

`TouchGestureRecognizer` picked a pan's axis from the first `touch_slop` (8px)
of movement and kept it for the whole pan. On a touchscreen the finger often
wobbles sideways as it lands, so a mostly vertical swipe could lock
horizontal and scroll nothing on a vertical page (seen on a laptop
touchscreen under Wayland).

A pan now switches axis when the finger's travel since the touch started is at
least 1.9 times (and at least 24px) further along the other axis, the same
ratio `OngoingScroll` uses to unlock trackpad scrolls. The content then catches
up with the finger's whole travel along the new axis. Test:
`pan_switches_axis_when_finger_turns`.

Right-to-left lines that wrap (`src/text_system/line_layout.rs`): the Windows and
WGPU text backends hand over right-to-left runs in visual order, so wrapping by glyph
position put the end of the text on the first line. When such a line is wider than its
wrap width, `layout_wrapped_line` now wraps it in logical order (UAX #14 break
opportunities, honouring `max_lines`), shapes every line on its own and joins them with
wrap boundaries. Test: `right_to_left_lines_wrap_in_logical_order`.

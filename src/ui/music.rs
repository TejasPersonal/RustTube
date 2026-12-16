//! Music mode: listening the way YouTube Music does it. The player becomes a bar
//! along the bottom of the window on every page (instead of the floating mini
//! player), and the watch page becomes "Now playing": the song's cover art or
//! its video, with the queue beside it. It is offered when a mix starts and can
//! be left from the bar.
use crate::i18n::t as translate;
use crate::player::controller::{Player, PlayerHandle, player};
use crate::player::view::{chapter_spans, hovered_sb_categories, sb_segment_bg, visible_sb_spans};
use crate::store;
use crate::ui::app::{Route, navigate};
use crate::ui::{icon, pal, toast_with_actions};
use gpui_kit::prelude::FluentBuilder;
use gpui_kit::*;
use std::cell::Cell;
use std::rc::Rc;
use std::sync::Arc;

pub const BAR_HEIGHT: f32 = 72.0;

#[derive(Clone, Default)]
pub struct MusicMode {
    pub on: bool,
    /// "Now playing" shows the video instead of the cover art.
    pub video: bool,
    /// The mix the current queue came from, to reopen "Now playing" with it.
    pub playlist: Option<String>,
    /// A list's id and title, shown as "Playing from" while the next song's
    /// page is still loading.
    pub playlist_title: Option<(String, String)>,
    /// Music mode was offered (or turned on) this session, so it isn't offered again.
    offered: bool,
}

impl Global for MusicMode {}

pub fn init(cx: &mut App) {
    cx.set_global(MusicMode::default());
}

pub fn state(cx: &App) -> MusicMode {
    cx.try_global::<MusicMode>().cloned().unwrap_or_default()
}

pub fn on(cx: &App) -> bool {
    cx.try_global::<MusicMode>().is_some_and(|m| m.on)
}

pub fn set(on: bool, cx: &mut App) {
    let m = cx.global_mut::<MusicMode>();
    m.on = on;
    m.offered |= on;
}

pub fn set_video(video: bool, cx: &mut App) {
    cx.global_mut::<MusicMode>().video = video;
}

/// Remembers the YouTube list a watch page opened with, for reopening "Now playing".
pub fn note_playlist(playlist: Option<&str>, cx: &mut App) {
    if let Some(list) = playlist.filter(|l| !l.starts_with("local:")) {
        if cx.global::<MusicMode>().playlist.as_deref() != Some(list) {
            cx.global_mut::<MusicMode>().playlist = Some(list.to_string());
        }
    }
}

/// Remembers a YouTube list's title for "Playing from".
pub fn note_playlist_title(playlist: &str, title: &str, cx: &mut App) {
    let known = cx.global::<MusicMode>().playlist_title.as_ref().is_some_and(|(id, t)| id == playlist && t == title);
    if !known {
        cx.global_mut::<MusicMode>().playlist_title = Some((playlist.to_string(), title.to_string()));
    }
}

/// When a mix starts, offers music mode once per session.
pub fn offer(cx: &mut App) {
    let m = cx.global::<MusicMode>();
    if m.on || m.offered {
        return;
    }
    cx.global_mut::<MusicMode>().offered = true;
    toast_with_actions(
        cx,
        translate("Listening to music? Music mode shows the cover art and keeps the player at the bottom."),
        vec![(
            translate("Music mode").into(),
            Arc::new(|window: &mut Window, cx: &mut App| {
                crate::ui::app::exit_fullscreen(window, cx);
                set(true, cx);
            }) as Arc<dyn Fn(&mut Window, &mut App)>,
        )],
    );
}

thread_local! {
    static WHEEL_ACC: Cell<f32> = const { Cell::new(0.0) };
}

fn wheel_step(delta: ScrollDelta, acc: &mut f32) -> Option<f64> {
    const STEP: f64 = 5.0;
    const PIXEL_THRESHOLD: f32 = 12.0;
    match delta {
        ScrollDelta::Lines(pt) => {
            *acc = 0.0;
            if pt.y > 0.0 {
                Some(STEP)
            } else if pt.y < 0.0 {
                Some(-STEP)
            } else {
                None
            }
        }
        ScrollDelta::Pixels(pt) => {
            let y: f32 = pt.y.into();
            if y == 0.0 {
                return None;
            }
            if (*acc > 0.0 && y < 0.0) || (*acc < 0.0 && y > 0.0) {
                *acc = 0.0;
            }
            *acc += y;
            if acc.abs() >= PIXEL_THRESHOLD {
                let dir = if *acc > 0.0 { STEP } else { -STEP };
                *acc = 0.0;
                Some(dir)
            } else {
                None
            }
        }
    }
}

pub fn scroll_volume(ev: &ScrollEvent, cx: &mut App) {
    let target = player(cx);
    scroll_volume_of(ev, &target, cx);
}

/// One wheel event over a volume control: steps the volume of `target` and keeps
/// the wheel from scrolling whatever lies behind the control. Returns whether the
/// volume was set.
pub fn scroll_volume_of(ev: &ScrollEvent, target: &Entity<Player>, cx: &mut App) -> bool {
    let delta = WHEEL_ACC.with(|cell| {
        let mut acc = cell.get();
        let step = wheel_step(ev.delta, &mut acc);
        cell.set(acc);
        step
    });
    let Some(delta) = delta else {
        let vertical = match ev.delta {
            ScrollDelta::Lines(pt) => pt.y != 0.0,
            ScrollDelta::Pixels(pt) => f32::from(pt.y) != 0.0,
        };
        if vertical {
            cx.stop_propagation();
        }
        return false;
    };
    cx.stop_propagation();
    target.update(cx, |p, cx| {
        if p.muted && delta < 0.0 {
            return false;
        }
        let next = if delta > 0.0 {
            (p.volume + delta).min(p.volume.max(100.0))
        } else {
            (p.volume + delta).max(0.0)
        };
        p.set_volume(next);
        cx.notify();
        true
    })
}

fn clock(secs: f64) -> String {
    crate::api::json::format_duration(secs.max(0.0) as u64)
}

/// The cover art for a video: the full-resolution frame, else the medium one
/// (both 16:9 without letterbox bars, cropped to the square they're shown in).
pub fn cover(id: &str, radius: Pixels) -> Img {
    let medium = SharedString::from(format!("https://i.ytimg.com/vi/{id}/mqdefault.jpg"));
    img(SharedString::from(format!("https://i.ytimg.com/vi/{id}/maxresdefault.jpg")))
        .size_full()
        .rounded(radius)
        .object_fit(ObjectFit::Cover)
        .with_fallback(move || img(medium.clone()).size_full().rounded(radius).object_fit(ObjectFit::Cover).into_any_element())
}

/// What the bar shows; it only re-renders when this changes, not on every video frame.
#[derive(Clone, PartialEq)]
struct Shown {
    on: bool,
    video: Option<(String, String, String)>,
    second: u64,
    duration: u64,
    paused: bool,
    looping: bool,
    muted: bool,
    volume: u16,
    can_next: bool,
    chapters: usize,
    segments: usize,
    buffered: Vec<(u64, u64)>,
}

impl Shown {
    fn of(p: &Player, on: bool) -> Self {
        Shown {
            on,
            video: p.video.as_ref().map(|v| (v.id.clone(), v.title.clone(), v.channel_name.clone())),
            second: p.time.max(0.0) as u64,
            duration: p.duration.max(0.0) as u64,
            paused: p.paused,
            looping: p.loop_video,
            muted: p.muted,
            volume: p.volume.round().clamp(0.0, 150.0) as u16,
            can_next: p.queue_pos.is_some_and(|i| i + 1 < p.queue.len()) || p.autoplay_next.is_some(),
            chapters: p.chapters.len(),
            segments: p.segments.len(),
            buffered: p
                .buffered_ranges()
                .into_iter()
                .map(|(a, b)| (a.max(0.0) as u64, b.max(0.0) as u64))
                .collect(),
        }
    }
}

fn frac_in(bounds: Bounds<Pixels>, x: Pixels) -> f32 {
    let w = f32::from(bounds.size.width).max(1.0);
    (f32::from(x - bounds.origin.x) / w).clamp(0.0, 1.0)
}

/// The player bar along the bottom of the window in music mode.
pub struct MusicBar {
    observing: Option<(EntityId, Subscription)>,
    shown: Option<Shown>,
    /// Where the progress strip is, to turn clicks and drags into a position.
    track: Rc<Cell<Option<Bounds<Pixels>>>>,
    /// Where the volume slider is, to turn clicks and drags into a level.
    vol_track: Rc<Cell<Option<Bounds<Pixels>>>>,
    drag_vol: bool,
    hover_frac: Option<f32>,
    drag_seek: Option<(EntityId, String, f32)>,
    hovering: bool,
    track_hovering: bool,
    _subs: Vec<Subscription>,
}

impl MusicBar {
    pub fn new(cx: &mut Context<Self>) -> Self {
        let subs = vec![
            cx.observe_global::<PlayerHandle>(|this, cx| this.follow(cx)),
            cx.observe_global::<MusicMode>(|this, cx| this.changed(cx)),
        ];
        let mut bar = Self {
            observing: None,
            shown: None,
            track: Rc::default(),
            vol_track: Rc::default(),
            drag_vol: false,
            hover_frac: None,
            drag_seek: None,
            hovering: false,
            track_hovering: false,
            _subs: subs,
        };
        bar.follow(cx);
        bar
    }

    fn set_volume_at(&mut self, x: Pixels, cx: &mut Context<Self>) {
        let Some(b) = self.vol_track.get() else { return };
        let f = (f32::from(x - b.origin.x) / f32::from(b.size.width).max(1.0)).clamp(0.0, 1.0);
        player(cx).update(cx, |p, cx| {
            p.set_volume_live(f as f64 * 100.0);
            cx.notify();
        });
    }

    fn finish_vol_drag(&mut self, cx: &mut Context<Self>) {
        if std::mem::take(&mut self.drag_vol) {
            player(cx).read(cx).save_volume();
        }
    }

    fn finish_drag(&mut self, cx: &mut Context<Self>) {
        let mut changed = false;
        if let Some((drag_player, drag_video, f)) = self.drag_seek.take() {
            let active = player(cx);
            if active.entity_id() == drag_player {
                active.update(cx, |p, cx| {
                    if p.video.as_ref().is_some_and(|v| v.id == drag_video) {
                        let to = f as f64 * p.duration;
                        p.seek_interactive(to);
                        cx.notify();
                    }
                });
            }
            changed = true;
        }
        if !self.hovering && !self.track_hovering && self.hover_frac.take().is_some() {
            changed = true;
        }
        if changed {
            cx.notify();
        }
    }

    fn cancel_drag(&mut self) -> bool {
        let mut changed = self.drag_seek.take().is_some();
        if !self.hovering && !self.track_hovering && self.hover_frac.take().is_some() {
            changed = true;
        }
        changed
    }

    fn follow(&mut self, cx: &mut Context<Self>) {
        let active = player(cx);
        if self.observing.as_ref().map(|(id, _)| *id) != Some(active.entity_id()) {
            let sub = cx.observe(&active, |this, _, cx| this.changed(cx));
            self.observing = Some((active.entity_id(), sub));
            let cancelled = self.cancel_drag();
            self.changed(cx);
            if cancelled {
                cx.notify();
            }
        }
    }

    fn changed(&mut self, cx: &mut Context<Self>) {
        let shown = Shown::of(player(cx).read(cx), on(cx));
        let prev_video = self.shown.as_ref().and_then(|s| s.video.as_ref().map(|v| v.0.as_str()));
        let next_video = shown.video.as_ref().map(|v| v.0.as_str());
        let drag_invalid = !shown.on || prev_video != next_video;
        let cancelled = if drag_invalid { self.cancel_drag() } else { false };
        if self.shown.as_ref() != Some(&shown) || cancelled {
            self.shown = Some(shown);
            cx.notify();
        }
    }
}

fn button(id: &'static str, name: &'static str, size: Pixels, color: Hsla, cx: &App) -> Stateful<Div> {
    let p = pal(cx);
    div()
        .id(id)
        .flex()
        .flex_none()
        .items_center()
        .justify_center()
        .size(size + px(16.))
        .rounded_full()
        .cursor_pointer()
        .hover(move |s| s.bg(p.hover))
        .child(icon(name).size(size).text_color(color))
}

impl Render for MusicBar {
    fn render(&mut self, _window: &mut Window, cx: &mut Context<Self>) -> impl IntoElement {
        let p = pal(cx);
        let Some(shown) = self.shown.clone().filter(|s| s.on) else { return div().into_any_element() };
        let Some((id, title, channel)) = shown.video.clone() else { return div().into_any_element() };
        let st = store::settings_snapshot();
        let (duration, time, segments, chapters, cache) = {
            let pl = player(cx).read(cx);
            (pl.duration.max(0.0), pl.time.max(0.0), pl.segments.clone(), pl.chapters.clone(), pl.buffered_ranges())
        };
        let drag_frac = self.drag_seek.as_ref().map(|&(_, _, f)| f);
        let shown_time = drag_frac.map(|f| f as f64 * duration).unwrap_or(time);
        let frac = drag_frac.unwrap_or_else(|| if duration > 0.0 { (time / duration).clamp(0.0, 1.0) as f32 } else { 0.0 });
        let hover = self.hover_frac.filter(|_| duration > 0.0 && (self.hovering || self.track_hovering || self.drag_seek.is_some()));
        let active = hover.is_some() || self.drag_seek.is_some();
        let hover_t = hover.map(|h| h as f64 * duration);

        let spans = chapter_spans(&chapters, duration, st.hide_chapters);
        let multi = spans.len() > 1;
        let base_h = if active { 5. } else { 3. };
        let sb_spans = visible_sb_spans(&segments, duration, st.sponsorblock, &st.sb_actions);
        let (track_bg, buf_bg, hover_bg) = if p.dark {
            (hsla(0., 0., 1., 0.25), hsla(0., 0., 1., 0.4), hsla(0., 0., 1., 0.5))
        } else {
            (hsla(0., 0., 0., 0.14), hsla(0., 0., 0., 0.24), hsla(0., 0., 0., 0.34))
        };
        let mut bar = div().relative().w_full().h(px(base_h));
        for (i, (a, b)) in spans.iter().copied().enumerate() {
            let w = b - a;
            let local = |f: f32| ((f - a) / w).clamp(0.0, 1.0);
            let hovered_here = hover.map(|h| h >= a && h < b).unwrap_or(false);
            let h_px = if hovered_here && multi { 9. } else { base_h };
            let seg = div()
                .relative()
                .size_full()
                .overflow_hidden()
                .bg(track_bg)
                .children(cache.iter().filter_map(|&(start, end)| {
                    if duration <= 0.0 {
                        return None;
                    }
                    let left = local((start / duration) as f32);
                    let right = local((end / duration) as f32);
                    (right > left).then(|| div().absolute().top_0().left(relative(left)).h_full().w(relative(right - left)).bg(buf_bg))
                }))
                .when_some(hover, |d, hv| d.child(div().absolute().top_0().left_0().h_full().w(relative(local(hv))).bg(hover_bg)))
                .child(div().absolute().top_0().left_0().h_full().w(relative(local(frac))).bg(p.accent))
                .children(sb_spans.iter().filter_map(|s| {
                    let left = local(s.start);
                    let right = local(s.end);
                    (right > left).then(|| div().absolute().top_0().left(relative(left)).h_full().w(relative(right - left)).bg(sb_segment_bg(s.color)))
                }));
            bar = bar.child(
                div()
                    .absolute()
                    .left(relative(a))
                    .w(relative(w))
                    .bottom(px(-(h_px - base_h) / 2.))
                    .h(px(h_px))
                    .when(multi && i + 1 < spans.len(), |d| d.pr(px(2.)))
                    .child(seg),
            );
        }
        let dot = if active { 13. } else { 11. };
        bar = bar.child(
            div()
                .absolute()
                .top(px(base_h / 2. - dot / 2.))
                .left(relative(frac))
                .ml(px(-dot / 2.))
                .size(px(dot))
                .rounded_full()
                .bg(p.accent),
        );

        let track = self.track.clone();
        let progress = div()
            .id("music-progress")
            .absolute()
            .top(px(-7.))
            .left_0()
            .right_0()
            .h(px(14.))
            .cursor_pointer()
            .on_hover(cx.listener(|this, h: &bool, _, cx| {
                this.track_hovering = *h;
                if !*h && !this.hovering && this.drag_seek.is_none() && this.hover_frac.take().is_some() {
                    cx.notify();
                }
            }))
            .on_mouse_move(cx.listener(|this, ev: &MouseMoveEvent, _, cx| {
                if this.drag_seek.is_some() {
                    return;
                }
                if let Some(sb) = this.track.get() {
                    let next = Some(frac_in(sb, ev.position.x));
                    if this.hover_frac != next {
                        this.hover_frac = next;
                        cx.notify();
                    }
                }
            }))
            .child(canvas(move |b, _, _| track.set(Some(b)), |_, _, _, _| {}).absolute().size_full())
            .child(div().absolute().left_0().right_0().top(px(7. - base_h / 2.)).child(bar))
            .on_mouse_down(
                MouseButton::Left,
                cx.listener(|this, ev: &MouseDownEvent, _, cx| {
                    cx.stop_propagation();
                    let Some(b) = this.track.get() else { return };
                    let active = player(cx);
                    let Some(video_id) = active.read(cx).video.as_ref().map(|v| v.id.clone()) else { return };
                    let f = frac_in(b, ev.position.x);
                    this.drag_seek = Some((active.entity_id(), video_id, f));
                    this.hover_frac = Some(f);
                    cx.notify();
                }),
            );

        let preview = hover.zip(hover_t).and_then(|(h, t)| {
            let b = self.track.get()?;
            let chap = chapters.iter().rev().find(|c| c.start <= t).map(|c| c.title.clone()).filter(|_| multi);
            let sb_labels = hovered_sb_categories(&sb_spans, h);
            let box_w = if chap.is_some() || !sb_labels.is_empty() { px(240.) } else { px(64.) };
            let half = box_w / 2.;
            let pad = px(8.);
            let x = (b.size.width * (t / duration.max(0.001)) as f32).max(half + pad).min((b.size.width - half - pad).max(half + pad));
            Some(
                div()
                    .absolute()
                    .bottom(px(BAR_HEIGHT + 12.))
                    .left(x - half)
                    .w(box_w)
                    .flex()
                    .justify_center()
                    .child(
                        div()
                            .flex()
                            .flex_col()
                            .items_center()
                            .gap_0p5()
                            .max_w_full()
                            .px_2()
                            .py_1()
                            .rounded_md()
                            .bg(p.surface2)
                            .border_1()
                            .border_color(p.border)
                            .shadow_md()
                            .when_some(chap, |d, c| d.child(div().text_xs().text_color(p.text).font_weight(FontWeight::MEDIUM).truncate().max_w_full().child(c)))
                            .when(!sb_labels.is_empty(), |d| {
                                d.child(
                                    div()
                                        .flex()
                                        .flex_wrap()
                                        .justify_center()
                                        .gap_1()
                                        .max_w_full()
                                        .children(sb_labels.into_iter().map(|(color, name)| {
                                            div()
                                                .flex()
                                                .items_center()
                                                .gap_1()
                                                .max_w_full()
                                                .child(div().flex_none().size_2().rounded_full().bg(rgb(color)))
                                                .child(div().text_xs().text_color(p.text2).font_weight(FontWeight::MEDIUM).truncate().child(translate(name)))
                                        })),
                                )
                            })
                            .child(div().text_xs().text_color(p.text).font_weight(FontWeight::MEDIUM).child(clock(t))),
                    ),
            )
        });

        let transport = div()
            .flex()
            .items_center()
            .gap_1()
            .flex_none()
            .child(button("music-prev", "skip-back", px(20.), p.text, cx).on_click(|_, window, cx| crate::ui::app::play_previous(window, cx)))
            .child(button("music-play", if shown.paused { "play" } else { "pause" }, px(28.), p.text, cx).on_click(|_, _, cx| {
                player(cx).update(cx, |p, cx| p.toggle_pause_with_feedback(cx))
            }))
            .child(
                button("music-next", "skip-forward", px(20.), if shown.can_next { p.text } else { p.text3 }, cx)
                    .on_click(|_, window, cx| crate::ui::app::play_next(window, cx)),
            )
            .child(div().pl_2().text_xs().text_color(p.text2).child(format!("{} / {}", clock(shown_time), clock(duration))));

        let open_id = id.clone();
        let expand_id = id.clone();
        let on_watch = cx
            .try_global::<crate::ui::app::AppHandle>()
            .and_then(|h| h.0.upgrade())
            .is_some_and(|a| matches!(a.read(cx).route, Route::Watch { .. }));
        let info = div()
            .id("music-now")
            .flex()
            .min_w_0()
            .items_center()
            .gap_3()
            .cursor_pointer()
            .on_click(move |_, window, cx| {
                let playlist = state(cx).playlist;
                navigate(Route::Watch { id: open_id.clone(), playlist, start: None }, window, cx);
            })
            .child(div().size(px(48.)).flex_none().rounded_md().overflow_hidden().bg(p.surface2).child(cover(&id, px(6.))))
            .child(
                div()
                    .flex()
                    .flex_col()
                    .min_w_0()
                    .max_w(px(420.))
                    .child(div().text_sm().font_weight(FontWeight::SEMIBOLD).text_color(p.text).truncate().child(title))
                    .child(div().text_xs().text_color(p.text2).truncate().child(channel)),
            );
        // like / dislike, as on the watch page: kept here and sent to the signed-in account
        let rating = crate::store::rating(&id);
        let rate = |button_id: &'static str, name: &'static str, value: i8| {
            let id = id.clone();
            // solid when it's the rating, like the watch page and youtube.com
            let name = match (name, rating == value) {
                ("thumbs-up", true) => "thumbs-up-fill",
                ("thumbs-down", true) => "thumbs-down-fill",
                (name, _) => name,
            };
            button(button_id, name, px(20.), if rating == value { p.text } else { p.text2 }, cx).on_click(cx.listener(move |_, _, _, cx| {
                crate::ui::pages::watch::set_rating(&id, if rating == value { 0 } else { value }, cx);
                cx.notify();
            }))
        };
        let now_playing = div()
            .flex()
            .flex_1()
            .min_w_0()
            .items_center()
            .justify_center()
            .gap_2()
            .child(info)
            .child(div().flex().flex_none().child(rate("music-like", "thumbs-up", 1)).child(rate("music-dislike", "thumbs-down", -1)));

        let vol_icon = if shown.muted || shown.volume == 0 {
            "volume-x"
        } else if shown.volume < 50 {
            "volume-1"
        } else {
            "volume-2"
        };
        let vol_frac = if shown.muted { 0.0 } else { (shown.volume as f32 / 100.0).min(1.0) };
        let vol_track = self.vol_track.clone();
        let vol_track_bg = if p.dark { hsla(0., 0., 1., 0.25) } else { hsla(0., 0., 0., 0.18) };
        let vol_slider = div()
            .id("music-vol")
            .relative()
            .w(px(76.))
            .py_2()
            .mx_1()
            .cursor_pointer()
            .child(canvas(move |b, _, _| vol_track.set(Some(b)), |_, _, _, _| {}).absolute().size_full())
            .child(
                div()
                    .relative()
                    .w_full()
                    .h(px(4.))
                    .rounded_full()
                    .bg(vol_track_bg)
                    .child(div().h_full().rounded_full().w(relative(vol_frac)).bg(p.text))
                    .child(div().absolute().top(px(-4.)).left(relative(vol_frac)).ml(px(-6.)).size(px(12.)).rounded_full().bg(p.text)),
            )
            .on_mouse_down(
                MouseButton::Left,
                cx.listener(|this, ev: &MouseDownEvent, _, cx| {
                    cx.stop_propagation();
                    this.drag_vol = true;
                    this.set_volume_at(ev.position.x, cx);
                }),
            );

        let extras = div()
            .flex()
            .items_center()
            .gap_1()
            .flex_none()
            .child(button("music-loop", if shown.looping { "repeat-1" } else { "repeat" }, px(18.), if shown.looping { p.accent } else { p.text2 }, cx).on_click(|_, _, cx| {
                player(cx).update(cx, |p, cx| {
                    let l = !p.loop_video;
                    p.set_loop(l);
                    cx.notify();
                })
            }))
            .child(button("music-shuffle", "shuffle", px(18.), p.text2, cx).on_click(|_, _, cx| {
                player(cx).update(cx, |p, cx| {
                    if p.queue.len() > 1 {
                        p.shuffle_queue(cx);
                    }
                })
            }))
            .child(button("music-mute", vol_icon, px(18.), p.text2, cx).on_click(|_, _, cx| {
                player(cx).update(cx, |p, cx| {
                    p.toggle_mute();
                    cx.notify();
                })
            }))
            .child(vol_slider)
            // opens "Now playing", or goes back from it
            .child(button("music-expand", if on_watch { "chevron-down" } else { "chevron-up" }, px(20.), p.text, cx).on_click(move |_, window, cx| {
                if on_watch {
                    crate::ui::app::go_back(window, cx);
                } else {
                    let playlist = state(cx).playlist;
                    navigate(Route::Watch { id: expand_id.clone(), playlist, start: None }, window, cx);
                }
            }))
            .child(button("music-exit", "x", px(16.), p.text3, cx).on_click(|_, _, cx| set(false, cx)));

        let drag_capture = self.drag_seek.is_some().then(|| {
            let entity = cx.entity().downgrade();
            let track = self.track.clone();
            canvas(
                |_, _, _| (),
                move |_, _, window, _| {
                    let entity_move = entity.clone();
                    let track_move = track.clone();
                    window.on_mouse_event(move |ev: &MouseMoveEvent, phase, _, cx| {
                        if !phase.capture() {
                            return;
                        }
                        let _ = entity_move.update(cx, |this, cx| {
                            if this.drag_seek.is_none() {
                                return;
                            }
                            if ev.pressed_button != Some(MouseButton::Left) {
                                this.finish_drag(cx);
                            } else if let Some(sb) = track_move.get() {
                                let f = frac_in(sb, ev.position.x);
                                if let Some((_, _, ref mut frac)) = this.drag_seek {
                                    *frac = f;
                                }
                                this.hover_frac = Some(f);
                                cx.notify();
                            }
                        });
                    });
                    let entity_up = entity.clone();
                    window.on_mouse_event(move |ev: &MouseUpEvent, phase, _, cx| {
                        if !phase.capture() || ev.button != MouseButton::Left {
                            return;
                        }
                        let _ = entity_up.update(cx, |this, cx| this.finish_drag(cx));
                    });
                },
            )
            .absolute()
            .size_0()
        });

        div()
            .id("music-bar")
            .relative()
            .flex_none()
            .w_full()
            .h(px(BAR_HEIGHT))
            .px_4()
            .flex()
            .items_center()
            .gap_4()
            .bg(p.surface)
            .on_scroll(|ev, _, cx| scroll_volume(ev, cx))
            .on_hover(cx.listener(|this, h: &bool, _, cx| {
                this.hovering = *h;
                if !*h && !this.track_hovering && this.drag_seek.is_none() && this.hover_frac.take().is_some() {
                    cx.notify();
                }
            }))
            .on_mouse_move(cx.listener(|this, ev: &MouseMoveEvent, _, cx| {
                // dragging the volume slider
                if this.drag_vol {
                    if ev.pressed_button != Some(MouseButton::Left) {
                        this.finish_vol_drag(cx);
                    } else {
                        this.set_volume_at(ev.position.x, cx);
                    }
                    return;
                }
                if this.drag_seek.is_some() {
                    return;
                }
                let next_hover = this.track.get().and_then(|sb| {
                    let near = ev.position.y >= sb.origin.y - px(6.) && ev.position.y <= sb.origin.y + sb.size.height + px(6.);
                    (near && ev.position.x >= sb.origin.x && ev.position.x <= sb.origin.x + sb.size.width).then(|| frac_in(sb, ev.position.x))
                });
                if this.hover_frac != next_hover {
                    this.hover_frac = next_hover;
                    cx.notify();
                }
            }))
            .on_mouse_up(MouseButton::Left, cx.listener(|this, _, _, cx| {
                this.finish_vol_drag(cx);
                this.finish_drag(cx);
            }))
            .on_mouse_up_out(MouseButton::Left, cx.listener(|this, _, _, cx| {
                this.finish_vol_drag(cx);
                this.finish_drag(cx);
            }))
            .children(drag_capture)
            .children(preview)
            .child(progress)
            .child(transport)
            .child(now_playing)
            .child(extras)
            .into_any_element()
    }
}

#[cfg(test)]
mod wheel_tests {
    use super::wheel_step;
    use gpui_kit::{ScrollDelta, point, px};

    #[test]
    fn line_scroll_steps_once_per_notch() {
        let mut acc = 5.0;
        assert_eq!(wheel_step(ScrollDelta::Lines(point(0.0, 3.0)), &mut acc), Some(5.0));
        assert_eq!(acc, 0.0);
        assert_eq!(wheel_step(ScrollDelta::Lines(point(0.0, -1.0)), &mut acc), Some(-5.0));
        assert_eq!(wheel_step(ScrollDelta::Lines(point(2.0, 0.0)), &mut acc), None);
    }

    #[test]
    fn pixel_scroll_accumulates_and_resets_on_direction_flip() {
        let mut acc = 0.0;
        assert_eq!(wheel_step(ScrollDelta::Pixels(point(px(0.), px(5.))), &mut acc), None);
        assert_eq!(wheel_step(ScrollDelta::Pixels(point(px(0.), px(5.))), &mut acc), None);
        assert_eq!(wheel_step(ScrollDelta::Pixels(point(px(0.), px(5.))), &mut acc), Some(5.0));
        assert_eq!(acc, 0.0);
        assert_eq!(wheel_step(ScrollDelta::Pixels(point(px(0.), px(8.))), &mut acc), None);
        assert_eq!(wheel_step(ScrollDelta::Pixels(point(px(0.), px(-6.))), &mut acc), None);
        assert_eq!(wheel_step(ScrollDelta::Pixels(point(px(0.), px(-6.))), &mut acc), Some(-5.0));
    }
}

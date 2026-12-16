//! Video / channel / playlist cards in YouTube desktop style.
use super::*;
use crate::i18n::{t, tf};
use crate::api::types::*;
use crate::store;
use crate::ui::app::{MenuItem, Route, navigate, open_in_new_tab, open_menu};
use crate::ui::widgets::has_text_selection;
use gpui_kit::component::tooltip::Tooltip;
use parking_lot::Mutex;
use std::collections::{HashMap, HashSet};
use std::sync::OnceLock;
use std::time::Duration;

// ───────────────────────── watched progress cache ─────────────────────────

#[derive(Default)]
pub struct Watched(pub HashMap<String, (f64, f64)>);
impl Global for Watched {}

pub fn watched_progress(id: &str, cx: &App) -> Option<f32> {
    if crate::incognito::active() {
        return None;
    }
    let (p, d) = *cx.try_global::<Watched>()?.0.get(id)?;
    if d > 0.0 {
        Some((p / d).clamp(0.0, 1.0) as f32)
    } else {
        Some(0.0)
    }
}

pub fn is_watched(id: &str, cx: &App) -> bool {
    if crate::incognito::active() {
        return false;
    }
    cx.try_global::<Watched>().map(|w| w.0.contains_key(id)).unwrap_or(false)
}

// ───────────────────────── DeArrow lazy lookups ─────────────────────────

fn pending() -> &'static Mutex<HashSet<String>> {
    static P: OnceLock<Mutex<HashSet<String>>> = OnceLock::new();
    P.get_or_init(Default::default)
}

/// Returns (title, thumbnail) possibly replaced by DeArrow.
pub fn branded(v: &VideoItem, cx: &mut App) -> (String, String) {
    let s = store::settings_snapshot();
    if !s.dearrow_titles && !s.dearrow_thumbnails {
        return (v.title.clone(), v.thumbnail.clone());
    }
    match crate::api::services::branding_cached(&v.id) {
        Some(Some(b)) => {
            let title = if s.dearrow_titles { b.title.clone().unwrap_or(v.title.clone()) } else { v.title.clone() };
            let thumb = match (s.dearrow_thumbnails, b.thumbnail_time) {
                (true, Some(t)) => crate::api::services::dearrow_thumbnail_url(&v.id, t),
                _ => v.thumbnail.clone(),
            };
            (title, thumb)
        }
        Some(None) => (v.title.clone(), v.thumbnail.clone()),
        None => {
            let id = v.id.clone();
            if pending().lock().insert(id.clone()) {
                cx.spawn(async move |cx| {
                    let id2 = id.clone();
                    blocking(move || crate::api::services::dearrow_branding(&id2)).await;
                    // cached now; dropping the mark lets it be looked up again if the cache is trimmed
                    pending().lock().remove(&id);
                    // A page of cards asks for dozens of these at once: redraw once for
                    // the answers that arrive together, not once per card (each redraw
                    // lays out every view in the window).
                    static REDRAW_PENDING: std::sync::atomic::AtomicBool = std::sync::atomic::AtomicBool::new(false);
                    if !REDRAW_PENDING.swap(true, std::sync::atomic::Ordering::SeqCst) {
                        cx.background_executor().timer(std::time::Duration::from_millis(120)).await;
                        REDRAW_PENDING.store(false, std::sync::atomic::Ordering::SeqCst);
                        let _ = cx.update(|cx| cx.refresh_windows());
                    }
                })
                .detach();
            }
            (v.title.clone(), v.thumbnail.clone())
        }
    }
}

// ───────────────────────── shared pieces ─────────────────────────

pub fn meta_line(v: &VideoItem) -> String {
    let s = store::settings_snapshot();
    let mut parts = Vec::new();
    if !s.hide_view_counts {
        if let Some(vw) = &v.views_text {
            parts.push(vw.clone());
        }
    }
    if v.is_live {
        if parts.is_empty() {
            parts.push(t("LIVE").into());
        }
    } else if let Some(p) = &v.published_text {
        parts.push(p.clone());
    } else if let Some(ts) = v.published_ts {
        parts.push(crate::api::json::relative_from_ts(ts));
    }
    parts.join(", ")
}

/// youtube.com's green "Members only" line under a video's details.
fn members_only_label(v: &VideoItem, p: Pal) -> Option<Div> {
    v.is_members_only.then(|| {
        div()
            .flex()
            .items_center()
            .gap_1()
            .text_xs()
            .font_weight(FontWeight::SEMIBOLD)
            .text_color(p.members)
            .child(icon("circle-star").size_3p5().text_color(p.members))
            .child(t("Members only"))
    })
}

fn badge(v: &VideoItem, cx: &App) -> Option<AnyElement> {
    let _ = cx;
    let (text, bg): (String, Hsla) = if v.is_live {
        (t("LIVE").into(), rgb(0xcc0000).into())
    } else if v.is_upcoming {
        (t("UPCOMING").into(), hsla(0., 0., 0., 0.8))
    } else if v.is_short && v.duration_text.is_none() {
        ("SHORTS".into(), hsla(0., 0., 0., 0.8))
    } else {
        (v.duration_text.clone()?, hsla(0., 0., 0., 0.8))
    };
    Some(
        div()
            .absolute()
            .bottom_1()
            .right_1()
            .px_1()
            .rounded_sm()
            .bg(bg)
            .text_xs()
            .font_weight(FontWeight::SEMIBOLD)
            .text_color(white())
            .child(text)
            .into_any_element(),
    )
}

pub fn thumbnail(v: &VideoItem, url: String, w: Pixels, h: Pixels, radius: Pixels, cx: &App) -> Div {
    let p = pal(cx);
    let progress = watched_progress(&v.id, cx);
    let radius = radius * thumbnail_corner_scale();
    div()
        .relative()
        .w(w)
        .h(h)
        .flex_none()
        .rounded(radius)
        .overflow_hidden()
        .bg(p.surface)
        // the card's ratio: otherwise the image's own (4:3 for letterboxed
        // sddefault/hqdefault) wins over the size, the image ends up taller than
        // the card and shows top-aligned with the bottom cut off
        // overflow_hidden clips to a rectangle, so the image rounds its own corners
        .child({
            let image = img(SharedString::from(url.clone())).size_full().rounded(radius).aspect_ratio(w / h).object_fit(ObjectFit::Cover);
            // a DeArrow frame the thumbnail service can't give falls back to YouTube's (#585)
            if url != v.thumbnail && !v.thumbnail.is_empty() {
                let original = SharedString::from(v.thumbnail.clone());
                image.with_fallback(move || img(original.clone()).size_full().rounded(radius).aspect_ratio(w / h).object_fit(ObjectFit::Cover).into_any_element())
            } else {
                image
            }
        })
        .child(crate::player::preview::slot_marker(&v.id, cx))
        .children(badge(v, cx))
        .when_some(progress.filter(|p| *p > 0.01), |d, pr| {
            d.child(
                // a rectangle would stick out past the rounded bottom corners, so the bar
                // stops short of them
                div()
                    .absolute()
                    .bottom_0()
                    .left(radius * 0.5)
                    .right(radius * 0.5)
                    .h(px(4.))
                    .rounded_full()
                    .overflow_hidden()
                    .bg(hsla(0., 0., 0.6, 0.6))
                    .child(div().h_full().w(relative(pr)).rounded_full().bg(p.accent)),
            )
        })
}

pub fn download_menu_items(video: &VideoItem, anchor: Point<Pixels>) -> Vec<MenuItem> {
    let mut items: Vec<_> = crate::downloads::FORMATS
        .iter()
        .map(|&(format, label, group)| {
            let video = video.clone();
            let icon = if format == "audio" { "music" } else { "film" };
            MenuItem::new(icon, t(label), move |_, cx| {
                crate::downloads::start(video.clone(), Some(format.into()), cx);
            })
            // lines between the recommended, MP4, any-codec and audio-only groups
            .divider(group)
        })
        .collect();
    for (i, &(format, label)) in crate::downloads::TRANSCRIPTS.iter().enumerate() {
        let video = video.clone();
        items.push(
            MenuItem::new("captions", t(label), move |window, cx| {
                super::transcript_menu::open_picker(anchor, &video, format, window, cx);
            })
            // the transcripts are a group of their own
            .divider(i == 0),
        );
    }
    items
}

pub fn video_menu_items(v: &VideoItem) -> Vec<MenuItem> {
    video_menu_items_with(v, true)
}

fn video_menu_items_with(v: &VideoItem, save_to_watch_later: bool) -> Vec<MenuItem> {
    // youtube.com's items in its order, then the app's own
    let mut items = Vec::new();
    let mut extras = Vec::new();
    {
        let route = if v.is_short { Route::Shorts(Some(v.id.clone())) } else { watch_route(v) };
        extras.push(MenuItem::new("app-window", t("Open in new tab"), move |window, cx| {
            crate::ui::app::open_in_new_tab(route.clone(), false, window, cx)
        }));
    }
    let v1 = v.clone();
    items.push(MenuItem::new("list-plus", t("Add to queue"), move |_, cx| {
        crate::player::controller::enqueue(v1.clone(), cx);
        toast(cx, t("Added to queue"));
    }));
    let v2 = v.clone();
    if save_to_watch_later {
        items.push(MenuItem::new("clock", t("Save to Watch later"), move |_, cx| {
            if crate::incognito::active() {
                toast(cx, t("Turn off Incognito to save videos to playlists"));
                return;
            }
            let local = store::playlists().into_iter().find(|p| p.protected && p.name == "Watch later");
            if let Some(wl) = &local {
                store::playlist_add(wl.id, &v2);
            }
            if let Some(session) = crate::api::auth::session_identity() {
                let id = v2.id.clone();
                let saved_locally = local.is_some();
                cx.spawn(async move |cx| {
                    let result = blocking(move || crate::api::auth::set_account_playlist_saved(&session, "WL", &id, true)).await;
                    let _ = cx.update(|cx| match result {
                        Ok(()) => toast(cx, t("Saved to Watch later")),
                        Err(_) if saved_locally => toast(cx, t("Saved locally. Couldn't save to YouTube Watch later")),
                        Err(_) => toast(cx, t("Couldn't save to that YouTube playlist")),
                    });
                }).detach();
            } else if local.is_some() {
                toast(cx, t("Saved to Watch later"));
            }
        }));
    }
    let v3 = v.clone();
    items.push(MenuItem::new("bookmark", t("Save to playlist…"), move |window, cx| {
        crate::ui::app::open_save_dialog(v3.clone(), window, cx);
    }));
    let v4 = v.clone();
    items.push(MenuItem::new("download", t("Download"), move |_, cx| {
        crate::downloads::start(v4.clone(), None, cx);
    }));
    let v5 = v.clone();
    extras.push(MenuItem::new("external-link", t("Open in external player"), move |_, cx| {
        crate::downloads::open_external(&v5.id, cx);
    }));
    let title_copy = if store::settings_snapshot().dearrow_titles {
        crate::api::services::branding_cached(&v.id).flatten().and_then(|b| b.title).unwrap_or_else(|| v.title.clone())
    } else {
        v.title.clone()
    };
    if !title_copy.is_empty() {
        extras.push(MenuItem::new("copy", t("Copy title"), move |_, cx| {
            copy_text_to_clipboard(title_copy.clone(), cx);
        }));
    }
    let id = v.id.clone();
    items.push(MenuItem::new("link", t("Copy link"), move |_, cx| {
        copy_to_clipboard(format!("https://www.youtube.com/watch?v={id}"), cx);
    }));
    let id2 = v.id.clone();
    extras.push(MenuItem::new("globe", t("Open on YouTube"), move |_, _| {
        let _ = open::that(format!("https://www.youtube.com/watch?v={id2}"));
    }));
    let hid = v.clone();
    items.push(MenuItem::new("eye-off", t("Hide video"), move |_, cx| hide_video(&hid, cx)));
    // only when the account can actually carry the signal, so the item never
    // pretends to do what a local hide already does
    if let Some(token) = v.feedback_token.clone().filter(|_| crate::api::history::Account::current().is_some()) {
        let v = v.clone();
        items.push(MenuItem::new("thumbs-down", t("Not interested"), move |_, cx| not_interested(&v, &token, cx)));
    }
    if let Some(cid) = v.channel_id.clone() {
        let name = v.channel_name.clone();
        items.push(MenuItem::new("ban", t("Don't recommend channel"), move |_, cx| {
            let (cid, name) = (cid.clone(), name.clone());
            store::update_settings(|s| {
                if !s.blocked_channels.iter().any(|(i, _)| *i == cid) {
                    s.blocked_channels.push((cid, name));
                }
            });
            toast(cx, t("Channel blocked. Manage in Settings → Content filters"));
            cx.refresh_windows();
        }));
    }
    if is_watched_in_history(&v.id) {
        let id3 = v.id.clone();
        items.push(MenuItem::new("eye-off", t("Remove from history"), move |_, cx| {
            store::history_remove(&id3);
            cx.default_global::<Watched>().0.remove(&id3);
            cx.refresh_windows();
        }));
    }
    items.extend(extras);
    items
}

/// How long a hide's Undo stays in the toast: youtube.com keeps it about five seconds.
const UNDO_TOAST: Duration = Duration::from_secs(5);

/// Hides a video from feeds; the toast's Undo brings it back.
fn hide_video(v: &VideoItem, cx: &mut App) {
    let (id, title) = (v.id.clone(), v.title.clone());
    if store::settings_snapshot().hidden_videos.iter().any(|(i, _)| *i == id) {
        return;
    }
    crate::player::preview::stop(cx);
    store::update_settings(|s| {
        if !s.hidden_videos.iter().any(|(i, _)| *i == id) {
            s.hidden_videos.push((id.clone(), title));
        }
    });
    let undo_id = id.clone();
    let undo: Arc<dyn Fn(&mut Window, &mut App)> = Arc::new(move |_window, cx| unhide_video(&undo_id, cx));
    toast_with_actions_for(cx, t("Video hidden"), vec![(t("Undo").into(), undo)], UNDO_TOAST);
    cx.refresh_windows();
}

/// Takes a video back out of `hidden_videos` (the toast's Undo).
fn unhide_video(id: &str, cx: &mut App) {
    store::update_settings(|s| s.hidden_videos.retain(|(v, _)| v != id));
    cx.refresh_windows();
}

/// youtube.com's "Not interested": sends the item's feedback token to the
/// account, then hides the video. No Undo: the local card can come back, but
/// the recommendation signal itself cannot be taken back.
fn not_interested(v: &VideoItem, token: &str, cx: &mut App) {
    let Some(account) = crate::api::history::Account::current() else { return };
    let (token, id, title) = (token.to_string(), v.id.clone(), v.title.clone());
    cx.spawn(async move |cx| {
        let result = blocking(move || account.feedback(&token)).await;
        let _ = cx.update(|cx| match result {
            Ok(()) => {
                store::update_settings(|s| {
                    if !s.hidden_videos.iter().any(|(i, _)| *i == id) {
                        s.hidden_videos.push((id.clone(), title));
                    }
                });
                cx.refresh_windows();
            }
            Err(_) => toast(cx, t("Something went wrong")),
        });
    })
    .detach();
}

/// Top-right × on a video card; same as the menu's Hide video. Shown while the
/// pointer is over the card, like its hover backdrop.
fn hide_button(id: SharedString, v: &VideoItem, cx: &App) -> Stateful<Div> {
    let p = pal(cx);
    let v = v.clone();
    div()
        .id(id)
        .absolute()
        .top(px(8.))
        .right(px(8.))
        .flex()
        .items_center()
        .justify_center()
        .size(px(24.))
        .rounded_full()
        .cursor_pointer()
        .bg(hsla(0., 0., 0., 0.55))
        .hover(move |s| s.bg(p.hover))
        .invisible()
        .group_hover("card", |s| s.visible())
        .child(icon("x").size_3p5().text_color(white()))
        .on_mouse_down(MouseButton::Left, |_, _, cx| cx.stop_propagation())
        .on_click(move |_, _, cx| {
            cx.stop_propagation();
            hide_video(&v, cx);
        })
}

fn is_watched_in_history(id: &str) -> bool {
    store::progress_map().contains_key(id)
}

fn more_button(id: SharedString, v: &VideoItem, cx: &App) -> Stateful<Div> {
    more_button_with(id, v, MenuExtra::default(), cx)
}

/// Extra items for a card's menu.
#[derive(Clone, Default)]
pub struct MenuExtra {
    pub items: Vec<MenuItem>,
    /// the card is in Watch later: the items take the place of "Save to Watch later"
    pub replaces_watch_later: bool,
}

impl From<Vec<MenuItem>> for MenuExtra {
    fn from(items: Vec<MenuItem>) -> Self {
        Self { items, replaces_watch_later: false }
    }
}

/// The video's menu; `extra` items go in after "Save to playlist…", or where
/// "Save to Watch later" would be.
fn menu_with(v: &VideoItem, extra: &MenuExtra) -> Vec<MenuItem> {
    let mut items = video_menu_items_with(v, !extra.replaces_watch_later);
    let at = items.len().min(if extra.replaces_watch_later { 2 } else { 4 });
    items.splice(at..at, extra.items.iter().cloned());
    items
}

/// A right click on a card opens the same menu as its three-dots button.
fn right_click_menu(v: &VideoItem, extra: MenuExtra) -> impl Fn(&MouseDownEvent, &mut Window, &mut App) + 'static {
    let v = v.clone();
    move |ev, window, cx| {
        cx.stop_propagation();
        let mut items = selected_text_item(window, cx);
        items.extend(menu_with(&v, &extra));
        open_menu(ev.position, items, window, cx);
    }
}

/// "Copy" for text selected in the window: it leads a card's right-click menu.
fn selected_text_item(window: &mut Window, cx: &mut App) -> Vec<MenuItem> {
    let selected = gpui_kit::base::TextSelection::selected_text(window, cx).trim().to_string();
    if selected.is_empty() {
        return Vec::new();
    }
    vec![MenuItem::new("copy", t("Copy"), move |_, cx| {
        copy_text_to_clipboard(selected.clone(), cx);
    })]
}

/// The lighter rounded background that appears behind a card under the pointer. It
/// reaches past the card's edges so the thumbnail isn't flush with it, as on YouTube.
fn hover_backdrop(cx: &App) -> impl IntoElement {
    let p = pal(cx);
    div()
        .id("card-hover")
        .absolute()
        .top(px(-8.))
        .bottom(px(-8.))
        .left(px(-8.))
        .right(px(-8.))
        .rounded_xl()
        .bg(p.surface)
        .invisible()
        .group_hover("card", |s| s.visible())
}

/// A card's three-dots button, shown while the pointer is over the card. `menu`
/// is built when the button opens it.
fn menu_button(id: SharedString, menu: impl Fn() -> Vec<MenuItem> + 'static, cx: &App) -> Stateful<Div> {
    let p = pal(cx);
    div()
        .id(id)
        .flex()
        .flex_none()
        .items_center()
        .justify_center()
        .size_8()
        .rounded_full()
        .cursor_pointer()
        .invisible()
        .group_hover("card", |s| s.visible())
        .hover(move |s| s.bg(p.hover))
        .child(icon("ellipsis-vertical").size_4().text_color(p.text))
        .on_mouse_down(MouseButton::Left, |_, _, cx| cx.stop_propagation())
        .on_click(move |ev, window, cx| {
            cx.stop_propagation();
            open_menu(ev.position(), menu(), window, cx);
        })
}

/// A video card's three-dots button; `extra` items go into the menu after
/// "Save to playlist…".
fn more_button_with(id: SharedString, v: &VideoItem, extra: MenuExtra, cx: &App) -> Stateful<Div> {
    let v = v.clone();
    menu_button(id, move || menu_with(&v, &extra), cx)
}

fn watch_route(v: &VideoItem) -> Route {
    // the title a background tab opened from this card shows (#386)
    crate::ui::app::remember_title(&v.id, &v.title);
    match &v.playlist_id {
        // a show's own list ("OL…") plays the latest episode with the episodes queued,
        // a YouTube Mix ("RD…") the song with the radio queued after it
        Some(list) if list.starts_with("OL") || list.starts_with("RD") => {
            Route::Watch { id: v.id.clone(), playlist: Some(list.clone()), start: None }
        }
        // any other show opens its page, a list of episodes, like on YouTube
        Some(list) => Route::Playlist(list.clone()),
        None => Route::Watch { id: v.id.clone(), playlist: None, start: None },
    }
}

fn video_title(id: impl Into<ElementId>, title: String) -> Stateful<Div> {
    let title = SharedString::from(title);
    let full_title = title.clone();
    div()
        .id("video-title")
        .text_ellipsis().line_clamp(2)
        .tooltip(move |window, cx| Tooltip::new(full_title.clone()).max_w(px(420.)).build(window, cx))
        .child(gpui_kit::base::SelectableText::new(id, title))
}

pub(crate) fn middle_click_tab(route: Route) -> impl Fn(&ClickEvent, &mut Window, &mut App) + 'static {
    move |event, window, cx| {
        if let ClickEvent::Mouse(click) = event {
            if click.down.button == MouseButton::Middle && click.up.button == MouseButton::Middle {
                cx.stop_propagation();
                open_in_new_tab(route.clone(), false, window, cx);
            }
        }
    }
}

// ───────────────────────── grid card (home / subscriptions / channel) ─────────────────────────

/// Starts resolving a video's streams when the pointer rests on its thumbnail,
/// so playback begins almost immediately on click.
fn prefetch_hover(id: &str) -> impl Fn(&bool, &mut Window, &mut App) + 'static {
    let id = id.to_string();
    move |hovered, _, cx| {
        if *hovered {
            crate::api::streams::prefetch_on_hover(&id);
        }
        crate::player::preview::hover(&id, *hovered, cx);
    }
}

pub fn video_card(v: &VideoItem, width: Pixels, show_channel: bool, cx: &mut App) -> AnyElement {
    if v.is_short {
        return shorts_card(v, width.min(px(240.)), cx);
    }
    let p = pal(cx);
    let (title, thumb) = branded(v, cx);
    let h = width * (9. / 16.);
    let route = watch_route(v);
    let channel_route = v.channel_id.clone().map(Route::Channel);
    let meta = meta_line(v);
    let show_avatar = show_channel && !store::settings_snapshot().hide_channel_avatars;
    div()
        .id(SharedString::from(format!("vc-{}", v.id)))
        .on_hover(prefetch_hover(&v.id))
        .relative()
        .flex()
        .flex_col()
        .w(width)
        .gap_3()
        .cursor_pointer()
        .group("card")
        .on_aux_click(middle_click_tab(route.clone()))
        .on_mouse_down(MouseButton::Right, right_click_menu(v, MenuExtra::default()))
        .on_click(move |_, window, cx| {
            if has_text_selection(window, cx) {
                return;
            }
            navigate(route.clone(), window, cx)
        })
        .child(hover_backdrop(cx))
        .child(thumbnail(v, thumb, width, h, px(12.), cx))
        .when(store::settings_snapshot().hide_button_on_cards, |d| d.child(hide_button(SharedString::from(format!("vh-{}", v.id)), v, cx)))
        .child(
            div()
                .flex()
                .gap_3()
                .w_full()
                .when(show_avatar, |d| {
                    let cr = channel_route.clone();
                    d.child(
                        div()
                            .id(SharedString::from(format!("va-{}", v.id)))
                            .on_click(move |_, window, cx| {
                                cx.stop_propagation();
                                if let Some(r) = cr.clone() {
                                    navigate(r, window, cx);
                                }
                            })
                            .child(avatar(v.channel_avatar.as_deref(), px(36.), &v.channel_name, cx)),
                    )
                })
                .child(
                    div()
                        .flex()
                        .flex_col()
                        .flex_1()
                        .min_w_0()
                        .gap_1()
                        .child(
                            video_title(SharedString::from(format!("vct-{}", v.id)), title)
                                .text_base()
                                .font_weight(FontWeight::SEMIBOLD)
                                .text_color(p.text),
                        )
                        .when(show_channel && !v.channel_name.is_empty(), |d| {
                            let cr = channel_route.clone();
                            d.child(
                                div()
                                    .id(SharedString::from(format!("vn-{}", v.id)))
                                    .text_sm()
                                    .text_color(p.text2)
                                    .hover(move |s| s.text_color(p.text))
                                    .truncate()
                                    .on_click(move |_, window, cx| {
                                        cx.stop_propagation();
                                        if has_text_selection(window, cx) {
                                            return;
                                        }
                                        if let Some(r) = cr.clone() {
                                            navigate(r, window, cx);
                                        }
                                    })
                                    .child(gpui_kit::base::SelectableText::new(SharedString::from(format!("vcn-{}", v.id)), v.channel_name.clone())),
                            )
                        })
                        .child(div().text_sm().text_color(p.text2).truncate().child(meta))
                        .children(members_only_label(v, p)),
                )
                .child(more_button(SharedString::from(format!("vm-{}", v.id)), v, cx)),
        )
        .into_any_element()
}

pub fn shorts_card(v: &VideoItem, width: Pixels, cx: &mut App) -> AnyElement {
    let p = pal(cx);
    let (title, thumb) = branded(v, cx);
    let route = if store::settings_snapshot().shorts_in_player {
        watch_route(v)
    } else {
        Route::Shorts(Some(v.id.clone()))
    };
    let h = width * (16. / 9.);
    div()
        .id(SharedString::from(format!("sc-{}", v.id)))
        .relative()
        .flex()
        .flex_col()
        .w(width)
        .gap_2()
        .cursor_pointer()
        .group("card")
        .on_aux_click(middle_click_tab(route.clone()))
        .on_mouse_down(MouseButton::Right, right_click_menu(v, MenuExtra::default()))
        .on_click(move |_, window, cx| {
            if has_text_selection(window, cx) {
                return;
            }
            navigate(route.clone(), window, cx)
        })
        .child(hover_backdrop(cx))
        .child(thumbnail(v, thumb, width, h, px(12.), cx))
        .when(store::settings_snapshot().hide_button_on_cards, |d| d.child(hide_button(SharedString::from(format!("sh-{}", v.id)), v, cx)))
        .child(
            div()
                .flex()
                .gap_1()
                .child(
                    div()
                        .flex()
                        .flex_col()
                        .flex_1()
                        .min_w_0()
                        .child(video_title(SharedString::from(format!("sct-{}", v.id)), title).text_sm().font_weight(FontWeight::SEMIBOLD).text_color(p.text))
                        .when_some(v.views_text.clone(), |d, vt| d.child(div().text_xs().text_color(p.text2).child(vt))),
                )
                .child(more_button(SharedString::from(format!("sm-{}", v.id)), v, cx)),
        )
        .into_any_element()
}

// ───────────────────────── list row (search results) ─────────────────────────

pub fn video_row(v: &VideoItem, thumb_w: Pixels, cx: &mut App) -> AnyElement {
    let p = pal(cx);
    let (title, thumb) = branded(v, cx);
    let route = watch_route(v);
    let channel_route = v.channel_id.clone().map(Route::Channel);
    let meta = meta_line(v);
    div()
        .id(SharedString::from(format!("vr-{}", v.id)))
        .on_hover(prefetch_hover(&v.id))
        .relative()
        .flex()
        .gap_4()
        .w_full()
        .cursor_pointer()
        .group("card")
        .on_aux_click(middle_click_tab(route.clone()))
        .on_mouse_down(MouseButton::Right, right_click_menu(v, MenuExtra::default()))
        .on_click(move |_, window, cx| {
            if has_text_selection(window, cx) {
                return;
            }
            navigate(route.clone(), window, cx)
        })
        .child(hover_backdrop(cx))
        .child(thumbnail(v, thumb, thumb_w, thumb_w * (9. / 16.), px(12.), cx))
        .child(
            div()
                .flex()
                .flex_col()
                .flex_1()
                .min_w_0()
                .gap_1()
                .child(
                    div()
                        .flex()
                        .gap_2()
                        .child(video_title(SharedString::from(format!("vrt-{}", v.id)), title).flex_1().text_lg().text_color(p.text))
                        .child(more_button(SharedString::from(format!("vrm-{}", v.id)), v, cx)),
                )
                .child(div().text_xs().text_color(p.text2).child(meta))
                .children(members_only_label(v, p))
                .when(!v.channel_name.is_empty(), |d| {
                    let cr = channel_route.clone();
                    d.child(
                        div()
                            .id(SharedString::from(format!("vrc-{}", v.id)))
                            .flex()
                            .items_center()
                            .gap_2()
                            .py_2()
                            .text_xs()
                            .text_color(p.text2)
                            .hover(move |s| s.text_color(p.text))
                            .on_click(move |_, window, cx| {
                                cx.stop_propagation();
                                if has_text_selection(window, cx) {
                                    return;
                                }
                                if let Some(r) = cr.clone() {
                                    navigate(r, window, cx);
                                }
                            })
                            .child(avatar(v.channel_avatar.as_deref(), px(24.), &v.channel_name, cx))
                            .child(gpui_kit::base::SelectableText::new(SharedString::from(format!("vrcn-{}", v.id)), v.channel_name.clone())),
                    )
                })
                .when_some(v.description_snippet.clone(), |d, s| {
                    d.child(
                        div()
                            .text_xs()
                            .text_color(p.text2)
                            .text_ellipsis().line_clamp(2)
                            .child(gpui_kit::base::SelectableText::new(SharedString::from(format!("vrd-{}", v.id)), s)),
                    )
                }),
        )
        .into_any_element()
}

/// Compact playlist or queue row with its own menu actions.
pub fn compact_row_with(v: &VideoItem, active: bool, on_click: Option<Arc<dyn Fn(&mut Window, &mut App)>>, extra: impl Into<MenuExtra>, cx: &mut App) -> AnyElement {
    compact_row(v, size(px(168.), px(94.)), active, on_click, extra, cx)
}

/// A compact row with its thumbnail at `thumb_size`; `extra` items go into the video's menu.
pub fn compact_row(v: &VideoItem, thumb_size: Size<Pixels>, active: bool, on_click: Option<Arc<dyn Fn(&mut Window, &mut App)>>, extra: impl Into<MenuExtra>, cx: &mut App) -> AnyElement {
    let extra = extra.into();
    let p = pal(cx);
    let (title, thumb) = branded(v, cx);
    let thumb = if thumb == v.thumbnail {
        v.compact_thumbnail.clone().unwrap_or(thumb)
    } else {
        thumb
    };
    let route = watch_route(v);
    div()
        .id(SharedString::from(format!("cr-{}", v.id)))
        .on_hover(prefetch_hover(&v.id))
        .flex()
        .gap_2()
        .w_full()
        .p_1()
        .rounded_lg()
        .cursor_pointer()
        .group("card")
        .when(active, |d| d.bg(p.hover))
        .hover(move |s| s.bg(p.surface))
        .on_aux_click(middle_click_tab(route.clone()))
        .on_mouse_down(MouseButton::Right, right_click_menu(v, extra.clone()))
        .on_click(move |_, window, cx| {
            if has_text_selection(window, cx) {
                return;
            }
            match &on_click {
                Some(f) => f(window, cx),
                None => navigate(route.clone(), window, cx),
            }
        })
        .child(thumbnail(v, thumb, thumb_size.width, thumb_size.height, px(8.), cx))
        .child(
            div()
                .flex()
                .flex_col()
                .flex_1()
                .min_w_0()
                .gap_1()
                .child(video_title(SharedString::from(format!("crt-{}", v.id)), title).text_sm().font_weight(FontWeight::SEMIBOLD).text_color(p.text))
                .child({
                    // the channel name opens the channel, like on youtube.com; the rest of the row opens the video
                    let cid = v.channel_id.clone();
                    div()
                        .id(SharedString::from(format!("crc-{}", v.id)))
                        .text_xs()
                        .text_color(p.text2)
                        .truncate()
                        .when(cid.is_some(), |d| d.cursor_pointer().hover(move |s| s.text_color(p.text)))
                        .on_click(move |_, window, cx| {
                            let Some(id) = cid.clone() else { return };
                            cx.stop_propagation();
                            if has_text_selection(window, cx) {
                                return;
                            }
                            navigate(Route::Channel(id), window, cx);
                        })
                        .child(gpui_kit::base::SelectableText::new(SharedString::from(format!("crn-{}", v.id)), v.channel_name.clone()))
                })
                .child(div().text_xs().text_color(p.text2).truncate().child(meta_line(v)))
                .children(members_only_label(v, p)),
        )
        .child(more_button_with(SharedString::from(format!("crm-{}", v.id)), v, extra, cx))
        .into_any_element()
}

// ───────────────────────── channel & playlist ─────────────────────────

/// A channel's menu, the same on its cards as on its page: its link, YouTube,
/// and blocking it everywhere, or taking that back.
pub fn channel_menu_items(c: &ChannelItem) -> Vec<MenuItem> {
    let (id, id2) = (c.id.clone(), c.id.clone());
    let mut items = vec![
        MenuItem::new("link", t("Copy channel link"), move |_, cx| {
            copy_to_clipboard(format!("https://www.youtube.com/channel/{id}"), cx)
        }),
        MenuItem::new("globe", t("Open on YouTube"), move |_, _| {
            let _ = open::that(format!("https://www.youtube.com/channel/{id2}"));
        }),
    ];
    let (id, name) = (c.id.clone(), c.name.clone());
    if store::is_blocked_channel(&c.id, &store::settings_snapshot()) {
        items.push(MenuItem::new("circle-check", t("Unblock channel"), move |_, cx| {
            store::update_settings(|s| s.blocked_channels.retain(|(i, _)| *i != id));
            cx.refresh_windows();
        }));
    } else {
        items.push(MenuItem::new("ban", t("Block channel (hide everywhere)"), move |_, cx| {
            store::update_settings(|s| {
                if !s.blocked_channels.iter().any(|(i, _)| *i == id) {
                    s.blocked_channels.push((id.clone(), name.clone()));
                }
            });
            toast(cx, t("Channel blocked. Manage in Settings → Content filters"));
            cx.refresh_windows();
        }));
    }
    items
}

/// A right click on a channel card opens the same menu as its three-dots button.
fn channel_right_click(c: &ChannelItem) -> impl Fn(&MouseDownEvent, &mut Window, &mut App) + 'static {
    let c = c.clone();
    move |ev, window, cx| {
        cx.stop_propagation();
        let mut items = selected_text_item(window, cx);
        items.extend(channel_menu_items(&c));
        open_menu(ev.position, items, window, cx);
    }
}

pub fn channel_row(c: &ChannelItem, thumb_w: Pixels, cx: &mut App) -> AnyElement {
    let p = pal(cx);
    let id = c.id.clone();
    let subscribed = store::is_subscribed(&c.id);
    let c2 = c.clone();
    let c3 = c.clone();
    div()
        .id(SharedString::from(format!("ch-{}", c.id)))
        .flex()
        .items_center()
        .gap_4()
        .w_full()
        .py_2()
        .cursor_pointer()
        .group("card")
        .on_mouse_down(MouseButton::Right, channel_right_click(c))
        .on_click(move |_, window, cx| {
            if has_text_selection(window, cx) {
                return;
            }
            navigate(Route::Channel(id.clone()), window, cx)
        })
        .child(div().w(thumb_w).flex_none().flex().justify_center().child(avatar(c.avatar.as_deref(), px(136.).min(thumb_w), &c.name, cx)))
        .child(
            div()
                .flex()
                .flex_col()
                .flex_1()
                .min_w_0()
                .gap_1()
                .child(div().text_lg().text_color(p.text).child(gpui_kit::base::SelectableText::new(SharedString::from(format!("chr-n-{}", c.id)), c.name.clone())))
                .child(
                    div().text_xs().text_color(p.text2).child(gpui_kit::base::SelectableText::new(
                        SharedString::from(format!("chr-m-{}", c.id)),
                        [c.handle.clone(), c.subscribers_text.clone().filter(|_| !store::settings_snapshot().hide_subscriber_counts), c.video_count_text.clone()]
                            .into_iter()
                            .flatten()
                            .collect::<Vec<_>>()
                            .join(" • "),
                    )),
                )
                .when_some(c.description.clone(), |d, s| {
                    d.child(div().text_xs().text_color(p.text2).text_ellipsis().line_clamp(2).child(gpui_kit::base::SelectableText::new(SharedString::from(format!("chr-d-{}", c.id)), s)))
                }),
        )
        .child(subscribe_button(SharedString::from(format!("chs-{}", c.id)), &c2, subscribed, cx))
        .child(menu_button(SharedString::from(format!("chm-{}", c.id)), move || channel_menu_items(&c3), cx))
        .into_any_element()
}

/// Mirrors a subscribe/unsubscribe to the signed-in YouTube account.
pub fn sync_subscription(channel_id: String, on: bool, cx: &mut App) {
    if !crate::api::auth::signed_in() || channel_id.is_empty() {
        return;
    }
    cx.spawn(async move |cx| {
        let res = blocking(move || crate::api::auth::subscribe(&channel_id, on)).await;
        if res.is_err() {
            let _ = cx.update(|cx| toast(cx, t("Couldn't update the subscription on your YouTube account")));
        }
    })
    .detach();
}

/// The channel subscribed to last and when, so its bell rings once (youtube.com).
static JUST_SUBSCRIBED: Mutex<Option<(String, u64, std::time::Instant)>> = Mutex::new(None);

/// The bell animation's serial while the channel was subscribed to a moment ago.
fn bell_ring(channel_id: &str) -> Option<u64> {
    JUST_SUBSCRIBED
        .lock()
        .as_ref()
        .filter(|(id, _, at)| id == channel_id && at.elapsed() < std::time::Duration::from_millis(1500))
        .map(|(_, serial, _)| *serial)
}

pub(crate) fn set_subscribed(c: &ChannelItem, on: bool, cx: &mut App) {
    if on {
        store::subscribe(&c.id, &c.name, c.avatar.as_deref());
        let mut last = JUST_SUBSCRIBED.lock();
        let serial = last.as_ref().map_or(0, |(_, serial, _)| serial + 1);
        *last = Some((c.id.clone(), serial, std::time::Instant::now()));
        drop(last);
        toast(cx, tf!("Subscribed to {0}", c.name));
    } else {
        store::unsubscribe(&c.id);
        toast(cx, tf!("Unsubscribed from {0}", c.name));
    }
    sync_subscription(c.id.clone(), on, cx);
    cx.refresh_windows();
}

/// youtube.com's Subscribe button: black "Subscribe", grey "Subscribed" with a
/// bell (it rings once on subscribing) and a menu to unsubscribe from, so one
/// stray click doesn't drop the channel.
pub fn subscribe_button(id: SharedString, c: &ChannelItem, subscribed: bool, cx: &App) -> AnyElement {
    let p = pal(cx);
    let c = c.clone();
    let subscribed = !crate::incognito::active() && subscribed;
    let bell = icon("bell").size_4().text_color(p.text);
    let bell = match bell_ring(&c.id).filter(|_| subscribed) {
        Some(serial) => bell
            .with_animation(("bell-ring", serial), Animation::new(std::time::Duration::from_millis(900)), |bell, t| {
                // a swing that dies down
                let swing = (t * std::f32::consts::TAU * 3.0).sin() * (1.0 - t) * 0.45;
                bell.with_transformation(Transformation::rotate(radians(swing)))
            })
            .into_any_element(),
        None => bell.into_any_element(),
    };
    div()
        .id(id)
        .flex()
        .flex_none()
        .items_center()
        .gap_2()
        .h_9()
        .px_4()
        .rounded_full()
        .cursor_pointer()
        .text_sm()
        .font_weight(FontWeight::MEDIUM)
        .when(subscribed, move |d| {
            d.bg(p.chip)
                .text_color(p.text)
                .pr_3()
                .hover(move |s| s.bg(p.hover))
                .active(move |s| s.bg(p.pressed()))
                .child(bell)
                .child(t("Subscribed"))
                .child(icon("chevron-down").size_4().text_color(p.text))
        })
        .when(!subscribed, |d| {
            d.bg(p.chip_active_bg)
                .text_color(p.chip_active_fg)
                .hover(|s| s.opacity(0.85))
                .active(|s| s.opacity(0.7))
                .child(t("Subscribe"))
        })
        .on_mouse_down(MouseButton::Left, |_, _, cx| cx.stop_propagation())
        .on_click(move |ev, window, cx| {
            cx.stop_propagation();
            if crate::incognito::active() {
                toast(cx, t("Turn off Incognito to subscribe to channels"));
                return;
            }
            if store::is_subscribed(&c.id) {
                let c = c.clone();
                open_menu(
                    ev.position(),
                    vec![MenuItem::new("user-minus", t("Unsubscribe"), move |_, cx| set_subscribed(&c, false, cx))],
                    window,
                    cx,
                );
            } else {
                set_subscribed(&c, true, cx);
            }
        })
        .into_any_element()
}

pub fn channel_card(c: &ChannelItem, width: Pixels, cx: &mut App) -> AnyElement {
    let p = pal(cx);
    let id = c.id.clone();
    let subscribed = store::is_subscribed(&c.id);
    let c2 = c.clone();
    div()
        .id(SharedString::from(format!("cc-{}", c.id)))
        .relative()
        .group("card")
        .flex()
        .flex_col()
        .items_center()
        .gap_2()
        .w(width)
        .py_4()
        .cursor_pointer()
        .on_mouse_down(MouseButton::Right, channel_right_click(c))
        .on_click(move |_, window, cx| {
            if has_text_selection(window, cx) {
                return;
            }
            navigate(Route::Channel(id.clone()), window, cx)
        })
        .child(avatar(c.avatar.as_deref(), px(104.), &c.name, cx))
        .child(div().text_base().text_color(p.text).text_center().text_ellipsis().line_clamp(1).child(gpui_kit::base::SelectableText::new(SharedString::from(format!("ccn-{}", c.id)), c.name.clone())))
        .when_some(c.subscribers_text.clone().filter(|_| !store::settings_snapshot().hide_subscriber_counts), |d, s| d.child(div().text_xs().text_color(p.text2).child(s)))
        .child(subscribe_button(SharedString::from(format!("ccs-{}", c.id)), c, subscribed, cx))
        // the menu button sits in the corner while the pointer is over the card
        .child(
            div()
                .absolute()
                .top_1()
                .right_1()
                .child(menu_button(SharedString::from(format!("ccm-{}", c.id)), move || channel_menu_items(&c2), cx)),
        )
        .into_any_element()
}

pub fn playlist_card(pl: &PlaylistItem, width: Pixels, cx: &mut App) -> AnyElement {
    let p = pal(cx);
    let id = pl.id.clone();
    let h = width * (9. / 16.);
    div()
        .id(SharedString::from(format!("pc-{}", pl.id)))
        .flex()
        .flex_col()
        .w(width)
        .gap_3()
        .cursor_pointer()
        .on_click(move |_, window, cx| {
            if has_text_selection(window, cx) {
                return;
            }
            navigate(Route::Playlist(id.clone()), window, cx)
        })
        .child(playlist_thumb(pl.thumbnail.clone(), pl.video_count_text.clone(), width, h, cx))
        .child(
            div()
                .flex()
                .flex_col()
                .gap_1()
                .child(
                    div()
                        .text_base()
                        .font_weight(FontWeight::SEMIBOLD)
                        .text_color(p.text)
                        .text_ellipsis().line_clamp(2)
                        .child(gpui_kit::base::SelectableText::new(SharedString::from(format!("pct-{}", pl.id)), pl.title.clone())),
                )
                .when_some(pl.channel_name.clone(), |d, c| d.child(div().text_sm().text_color(p.text2).truncate().child(c)))
                .child(div().text_sm().text_color(p.text2).child(t("View full playlist"))),
        )
        .into_any_element()
}

pub fn playlist_thumb(thumb: Option<String>, count: Option<String>, w: Pixels, h: Pixels, cx: &App) -> Div {
    let p = pal(cx);
    let scale = thumbnail_corner_scale();
    let radius = rems(0.75 * scale);
    div()
        .relative()
        .w(w)
        .h(h)
        .pt_2()
        .child(
            div()
                .absolute()
                .top_0()
                .left(px(12.))
                .right(px(12.))
                .h_4()
                .rounded_t(rems(0.5 * scale))
                .bg(p.hover),
        )
        .child(
            div()
                .relative()
                .size_full()
                .rounded(radius)
                .overflow_hidden()
                .bg(p.surface)
                .when_some(thumb, |d, t| d.child(img(SharedString::from(t)).size_full().rounded(radius).object_fit(ObjectFit::Cover)))
                .child(
                    div()
                        .absolute()
                        .bottom_1()
                        .right_1()
                        .flex()
                        .items_center()
                        .gap_1()
                        .px_1()
                        .rounded_sm()
                        .bg(hsla(0., 0., 0., 0.8))
                        .text_xs()
                        .text_color(white())
                        .child(icon("list-video").size_3().text_color(white()))
                        .child(count.unwrap_or_default()),
                ),
        )
}

pub fn playlist_row(pl: &PlaylistItem, thumb_w: Pixels, cx: &mut App) -> AnyElement {
    let p = pal(cx);
    let id = pl.id.clone();
    div()
        .id(SharedString::from(format!("pr-{}", pl.id)))
        .flex()
        .gap_4()
        .w_full()
        .cursor_pointer()
        .on_click(move |_, window, cx| {
            if has_text_selection(window, cx) {
                return;
            }
            navigate(Route::Playlist(id.clone()), window, cx)
        })
        .child(playlist_thumb(pl.thumbnail.clone(), pl.video_count_text.clone(), thumb_w, thumb_w * (9. / 16.), cx))
        .child(
            div()
                .flex()
                .flex_col()
                .gap_1()
                .flex_1()
                .min_w_0()
                .child(div().text_lg().text_color(p.text).text_ellipsis().line_clamp(2).child(gpui_kit::base::SelectableText::new(SharedString::from(format!("prt-{}", pl.id)), pl.title.clone())))
                .when_some(pl.channel_name.clone(), |d, c| d.child(div().text_xs().text_color(p.text2).child(c)))
                .child(div().text_xs().text_color(p.text2).font_weight(FontWeight::MEDIUM).child(t("View full playlist"))),
        )
        .into_any_element()
}

/// Renders any item in a grid.
pub fn grid_item(item: &Item, width: Pixels, show_channel: bool, cx: &mut App) -> AnyElement {
    match item {
        Item::Video(v) => video_card(v, width, show_channel, cx),
        Item::Channel(c) => channel_card(c, width, cx),
        Item::Playlist(p) => playlist_card(p, width, cx),
    }
}

/// Grid layout: computes columns from available width.
pub fn grid(items: Vec<AnyElement>, _avail: Pixels) -> Div {
    div().flex().flex_wrap().gap_x_4().gap_y(grid_row_gap()).w_full().children(items)
}

pub fn grid_row_gap() -> Pixels {
    px(match store::settings_snapshot().density.as_str() {
        "compact" => 20.,
        "comfortable" => 48.,
        _ => 36.,
    })
}

pub fn grid_columns(avail: Pixels, min_card: f32, gap: Pixels) -> (usize, Pixels) {
    let cfg = store::settings_snapshot().grid_columns as usize;
    let gap: f32 = gap.into();
    let w: f32 = avail.into();
    let cols = if cfg > 0 { cfg } else { (((w + gap) / (min_card + gap)).floor() as usize).clamp(1, 6) };
    let card = (w - gap * (cols as f32 - 1.0)) / cols as f32;
    (cols, px(card.floor() - 1.0))
}

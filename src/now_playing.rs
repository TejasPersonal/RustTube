//! macOS Now Playing: the keyboard's media keys, headphone buttons, the
//! Control Center widget and apps that show what plays (in the notch, the menu
//! bar), with the title, thumbnail, position and play / pause / next /
//! previous / seek. macOS sends those only to an app that publishes what it
//! plays. The Linux counterpart is `mpris`, the Windows one `media_controls`.
use crate::media_session::{self, Clock, Command, Snapshot, State};
use block2::RcBlock;
use futures::{StreamExt, channel::mpsc};
use gpui_kit::App;
use objc2::encode::{Encode, Encoding};
use objc2::rc::{Allocated, Retained};
use objc2::runtime::{AnyObject, NSObject};
use objc2::{ClassType, class, define_class, msg_send, sel};
use std::cell::RefCell;
use std::ffi::c_void;
use std::rc::Rc;
use std::sync::OnceLock;

#[link(name = "MediaPlayer", kind = "framework")]
unsafe extern "C" {
    // NSString keys of the now playing dictionary
    static MPMediaItemPropertyTitle: &'static AnyObject;
    static MPMediaItemPropertyArtist: &'static AnyObject;
    static MPMediaItemPropertyArtwork: &'static AnyObject;
    static MPMediaItemPropertyPlaybackDuration: &'static AnyObject;
    static MPNowPlayingInfoPropertyElapsedPlaybackTime: &'static AnyObject;
    static MPNowPlayingInfoPropertyPlaybackRate: &'static AnyObject;
    static MPNowPlayingInfoPropertyDefaultPlaybackRate: &'static AnyObject;
}

/// MPNowPlayingPlaybackState
const PLAYING: usize = 1;
const PAUSED: usize = 2;
const STOPPED: usize = 3;
/// MPRemoteCommandHandlerStatusSuccess
const SUCCESS: isize = 0;

/// What reaches the app's thread from outside it.
enum Event {
    Command(Command),
    /// A video id and the bytes of its thumbnail.
    Thumbnail(String, Vec<u8>),
}

/// Where the system's commands go; the handlers have no other way to the app.
static EVENTS: OnceLock<mpsc::UnboundedSender<Event>> = OnceLock::new();

fn send(command: Command) -> isize {
    if let Some(events) = EVENTS.get() {
        let _ = events.unbounded_send(Event::Command(command));
    }
    SUCCESS
}

/// CGSize
#[repr(C)]
#[derive(Clone, Copy)]
struct Size {
    width: f64,
    height: f64,
}

// SAFETY: the name and layout of CGSize on 64-bit macOS.
unsafe impl Encode for Size {
    const ENCODING: Encoding = Encoding::Struct("CGSize", &[f64::ENCODING, f64::ENCODING]);
}

define_class!(
    // SAFETY: NSObject has no subclassing requirements, and `Target` has no
    // instance variables and no `Drop`.
    #[unsafe(super(NSObject))]
    #[name = "RustTubeRemoteCommandTarget"]
    struct Target;

    /// The actions of MPRemoteCommandCenter's commands.
    impl Target {
        #[unsafe(method(toggle:))]
        fn toggle(&self, _event: &AnyObject) -> isize {
            send(Command::Toggle)
        }

        #[unsafe(method(play:))]
        fn play(&self, _event: &AnyObject) -> isize {
            send(Command::Play)
        }

        #[unsafe(method(pause:))]
        fn pause(&self, _event: &AnyObject) -> isize {
            send(Command::Pause)
        }

        #[unsafe(method(stop:))]
        fn stop(&self, _event: &AnyObject) -> isize {
            send(Command::Stop)
        }

        #[unsafe(method(next:))]
        fn next(&self, _event: &AnyObject) -> isize {
            send(Command::Next)
        }

        #[unsafe(method(previous:))]
        fn previous(&self, _event: &AnyObject) -> isize {
            send(Command::Previous)
        }

        #[unsafe(method(seek:))]
        fn seek(&self, event: &AnyObject) -> isize {
            // SAFETY: only the position command has this action, and its event is
            // an MPChangePlaybackPositionCommandEvent.
            let position: f64 = unsafe { msg_send![event, positionTime] };
            send(Command::Seek(position))
        }
    }
);

fn string(text: &str) -> Retained<AnyObject> {
    const UTF8: usize = 4;
    // SAFETY: the bytes are valid UTF-8 of that length, and NSString copies them.
    unsafe {
        let alloc: Allocated<AnyObject> = msg_send![class!(NSString), alloc];
        msg_send![alloc, initWithBytes: text.as_ptr().cast::<c_void>(), length: text.len(), encoding: UTF8]
    }
}

fn number(value: f64) -> Retained<AnyObject> {
    // SAFETY: a class method that takes a double and returns an NSNumber.
    unsafe { msg_send![class!(NSNumber), numberWithDouble: value] }
}

/// An MPMediaItemArtwork of an encoded picture, if AppKit can read it.
fn artwork(picture: &[u8]) -> Option<Retained<AnyObject>> {
    // SAFETY: NSData copies the bytes; every selector takes the types passed here,
    // and the block returns the NSImage it keeps alive.
    unsafe {
        let data: Retained<AnyObject> = msg_send![class!(NSData), dataWithBytes: picture.as_ptr().cast::<c_void>(), length: picture.len()];
        let alloc: Allocated<AnyObject> = msg_send![class!(NSImage), alloc];
        let image: Option<Retained<AnyObject>> = msg_send![alloc, initWithData: &*data];
        let image = image?;
        let size: Size = msg_send![&*image, size];
        let handler =
            RcBlock::new(move |_: Size| -> *mut AnyObject { Retained::as_ptr(&image).cast_mut() });
        let alloc: Allocated<AnyObject> = msg_send![class!(MPMediaItemArtwork), alloc];
        Some(msg_send![alloc, initWithBoundsSize: size, requestHandler: &*handler])
    }
}

fn info_center() -> Retained<AnyObject> {
    // SAFETY: a class method that returns the shared MPNowPlayingInfoCenter.
    unsafe { msg_send![class!(MPNowPlayingInfoCenter), defaultCenter] }
}

fn command_center() -> Retained<AnyObject> {
    // SAFETY: a class method that returns the shared MPRemoteCommandCenter.
    unsafe { msg_send![class!(MPRemoteCommandCenter), sharedCommandCenter] }
}

/// What the system shows, and whether the media keys come to this app.
fn publish(snapshot: Option<&Snapshot>, time: f64, artwork: Option<&AnyObject>) {
    let center = info_center();
    let Some(s) = snapshot else {
        // SAFETY: both setters exist with these types; a nil dictionary clears it.
        unsafe {
            let _: () = msg_send![&*center, setNowPlayingInfo: None::<&AnyObject>];
            let _: () = msg_send![&*center, setPlaybackState: STOPPED];
        }
        return;
    };
    // SAFETY: the keys are NSString constants, the values NSString and NSNumber
    // objects, and every selector takes the types passed here.
    unsafe {
        let info: Retained<AnyObject> = msg_send![class!(NSMutableDictionary), new];
        let set = |key: &AnyObject, value: &AnyObject| {
            let _: () = msg_send![&*info, setObject: value, forKey: key];
        };
        set(MPMediaItemPropertyTitle, &string(&s.title));
        set(MPMediaItemPropertyArtist, &string(&s.channel));
        set(MPNowPlayingInfoPropertyPlaybackRate, &number(s.rate));
        set(
            MPNowPlayingInfoPropertyDefaultPlaybackRate,
            &number(s.speed),
        );
        if s.can_seek() {
            set(MPMediaItemPropertyPlaybackDuration, &number(s.duration));
            set(MPNowPlayingInfoPropertyElapsedPlaybackTime, &number(time));
        }
        if let Some(artwork) = artwork {
            set(MPMediaItemPropertyArtwork, artwork);
        }
        let _: () = msg_send![&*center, setNowPlayingInfo: &*info];
        // an ended video stays "paused": macOS gives the play key of a stopped app
        // to another one, and here it replays the video
        let state = if s.state == State::Playing {
            PLAYING
        } else {
            PAUSED
        };
        let _: () = msg_send![&*center, setPlaybackState: state];

        let commands = command_center();
        let next: Retained<AnyObject> = msg_send![&*commands, nextTrackCommand];
        let _: () = msg_send![&*next, setEnabled: s.can_next];
        let previous: Retained<AnyObject> = msg_send![&*commands, previousTrackCommand];
        let _: () = msg_send![&*previous, setEnabled: s.can_previous];
        let position: Retained<AnyObject> = msg_send![&*commands, changePlaybackPositionCommand];
        let _: () = msg_send![&*position, setEnabled: s.can_seek()];
    }
}

/// Makes `target` handle the system's commands.
fn listen(target: &Target) {
    let commands = command_center();
    macro_rules! on {
        ($command:ident, $action:ident) => {
            // SAFETY: `$command` is an MPRemoteCommand property, and `$action` is a
            // method of `Target` with the signature MPRemoteCommand calls.
            unsafe {
                let command: Retained<AnyObject> = msg_send![&*commands, $command];
                let _: () = msg_send![&*command, addTarget: target, action: sel!($action:)];
            }
        };
    }
    on!(togglePlayPauseCommand, toggle);
    on!(playCommand, play);
    on!(pauseCommand, pause);
    on!(stopCommand, stop);
    on!(nextTrackCommand, next);
    on!(previousTrackCommand, previous);
    on!(changePlaybackPositionCommand, seek);
}

fn new_target() -> Retained<Target> {
    // SAFETY: `Target` is a plain NSObject subclass.
    unsafe { msg_send![Target::class(), new] }
}

/// What the system was last told.
#[derive(Default)]
struct Published {
    snapshot: Option<Snapshot>,
    clock: Clock,
    /// The video id and its thumbnail.
    artwork: Option<(String, Retained<AnyObject>)>,
}

impl Published {
    fn publish(&self, time: f64) {
        let id = self.snapshot.as_ref().map(|s| &s.id);
        let artwork = self
            .artwork
            .as_ref()
            .filter(|(of, _)| Some(of) == id)
            .map(|(_, artwork)| &**artwork);
        publish(self.snapshot.as_ref(), time, artwork);
    }
}

pub(crate) fn init(cx: &mut App) {
    let (events, mut received) = mpsc::unbounded();
    if EVENTS.set(events.clone()).is_err() {
        return;
    }
    let target = new_target();
    listen(&target);
    // the commands keep no strong reference to their target; it lives as long as the app
    std::mem::forget(target);

    let state = Rc::new(RefCell::new(Published::default()));
    let followed = state.clone();
    media_session::follow(cx, move |snapshot, time, _| {
        let mut state = followed.borrow_mut();
        let rate = snapshot.as_ref().map_or(0.0, |s| s.rate);
        // the system moves the position itself; only a seek or a stall needs a new one
        if snapshot == state.snapshot && !state.clock.drifted(rate, time) {
            return;
        }
        let id = snapshot.as_ref().map(|s| s.id.clone());
        let new_video = id.filter(|id| state.snapshot.as_ref().map(|s| &s.id) != Some(id));
        state.clock.set(time);
        state.snapshot = snapshot;
        state.publish(time);
        if let Some(id) = new_video {
            let events = events.clone();
            std::thread::spawn(move || {
                if let Ok(bytes) =
                    crate::api::http::get_bytes(&media_session::thumbnail_url(&id), &[])
                {
                    let _ = events.unbounded_send(Event::Thumbnail(id, bytes));
                }
            });
        }
    });

    cx.spawn(async move |cx| {
        while let Some(event) = received.next().await {
            match event {
                Event::Command(command) => {
                    let _ = cx.update(|cx| media_session::apply(command, cx));
                }
                Event::Thumbnail(id, bytes) => {
                    let mut state = state.borrow_mut();
                    let rate = state
                        .snapshot
                        .as_ref()
                        .filter(|s| s.id == id)
                        .map(|s| s.rate);
                    if let (Some(rate), Some(artwork)) = (rate, artwork(&bytes)) {
                        state.artwork = Some((id, artwork));
                        state.publish(state.clock.position(rate));
                    }
                }
            }
        }
    })
    .detach();
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn publishes_the_video_and_receives_commands() {
        let snapshot = Snapshot {
            id: "dQw4w9WgXcQ".into(),
            title: "Never Gonna Give You Up".into(),
            channel: "Rick Astley".into(),
            duration: 213.0,
            rate: 1.0,
            speed: 1.0,
            state: State::Playing,
            live: false,
            can_next: false,
            can_previous: true,
        };
        assert!(artwork(b"not a picture").is_none());
        let thumbnail = artwork(include_bytes!("../assets/logo.png")).unwrap();
        publish(Some(&snapshot), 42.0, Some(&thumbnail));
        let center = info_center();
        // SAFETY: getters of MPNowPlayingInfoCenter, NSDictionary, NSString and NSNumber.
        unsafe {
            let state: usize = msg_send![&*center, playbackState];
            assert_eq!(state, PLAYING);
            let info: Retained<AnyObject> = msg_send![&*center, nowPlayingInfo];
            let title: Retained<AnyObject> =
                msg_send![&*info, objectForKey: MPMediaItemPropertyTitle];
            let same: bool =
                msg_send![&*title, isEqualToString: &*string("Never Gonna Give You Up")];
            assert!(same);
            let elapsed: Retained<AnyObject> =
                msg_send![&*info, objectForKey: MPNowPlayingInfoPropertyElapsedPlaybackTime];
            let elapsed: f64 = msg_send![&*elapsed, doubleValue];
            assert_eq!(elapsed, 42.0);
            let shown: Retained<AnyObject> =
                msg_send![&*info, objectForKey: MPMediaItemPropertyArtwork];
            assert!(std::ptr::eq(&*shown, &*thumbnail));
        }

        let (events, mut received) = mpsc::unbounded();
        assert!(EVENTS.set(events).is_ok());
        let target = new_target();
        listen(&target);
        // SAFETY: `toggle:` takes one object and returns an NSInteger.
        let status: isize = unsafe { msg_send![&*target, toggle: &*center] };
        assert_eq!(status, SUCCESS);
        assert!(matches!(
            received.try_recv(),
            Ok(Event::Command(Command::Toggle))
        ));

        publish(None, 0.0, None);
        // SAFETY: as above.
        let state: usize = unsafe { msg_send![&*center, playbackState] };
        assert_eq!(state, STOPPED);
    }
}

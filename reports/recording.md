# Recording Studio (stream-recording)

A phone app that records the game, the phone, or a video call to a local video file with an installed FFmpeg.
Nothing is uploaded. Recording is always visible, and a call can only be recorded after everyone in it agrees.

## What a user gets
- **App**: Home > *Recording Studio* (Minecraft category). Tabs:
  - **Record**: status card (state, timer, live file size, the honest output line such as "Native 1920x1080" or
    "Source 1920x1080 scaled to 3840x2160 (upscaled, not native)"), Start / Pause-Resume / Stop and save, mode, the
    quality presets with a plain explanation, each disabled with the reason when it can't run. While recording:
    a performance monitor (capture fps vs target, encoder, real bitrate, frames written / repeated / dropped, game
    and FFmpeg CPU %, GPU and encoder load from `nvidia-smi` when installed, size per minute, free space, warnings).
  - **Library**: recordings with FFmpeg thumbnails, size, date and a "recovered" tag; Play (system player), Rename,
    Delete (second click "Really?" with "can't be undone"), Open folder, Refresh.
  - **Settings**: FFmpeg path (validated) and install help when missing, **Test encoders**, "Allow scaling up",
    advanced (encoder, codec H.264/HEVC/AV1, video bitrate, frame rate 24/30/48/60, audio codec AAC/Opus, audio
    bitrate, file MP4/MKV), sound sources (game-audio capture device, microphone, call audio, separate tracks),
    privacy (black out notifications, hide message text, black out my camera preview, phone: only one app),
    storage (folder, stop below N GB free, optional auto-delete after N days, off by default).
- **Modes**: *Minecraft screen* (the phone closes when recording starts, so the game is recorded),
  *Minecraft screen with phone* (same view, the phone stays open), *Phone window only*, *Video call only*.
- **Presets**: 4K Ultra Quality (3840x2160@30 HEVC), 4K Smooth (3840x2160@60 HEVC), 1440p High Quality,
  1080p High Quality, 1080p Smooth, 720p Performance, Native size.
- **Always visible**: a red "REC mm:ss" pill at the top of the game window (blinking "REC paused", "Saving
  recording..."), a red dot in the phone's status bar. There is no hidden mode. F9 (rebindable) starts/stops.
  Limit: F1 hides the whole HUD, this pill included (the phone's dot remains when the phone is open).
- **Saved notification** with the file name, or the problem and which file was kept.

## How it works
```
render thread (MinecraftClient.render, just before blitToScreen: world + HUD + screens + live phone screen are done)
  FrameGrabber: pacer says a frame is due? -> copyTextureToBuffer(frame or crop) into 1 of 4 readback buffers
                (+ fence) and return immediately. A later frame's executePendingTasks runs the callback once the
                fence passed -> mapBuffer (no stall) -> hand the mapped memory to the writer. All 4 busy -> drop + count.
writer thread   RGBA (bottom-up) -> I420 BT.709 on worker threads (masks applied) -> buffer released ->
                constant frame rate: repeat the previous picture for missed slots, drop stale ones -> FFmpeg stdin
audio thread    every 10 ms: samples due by the recording clock -> per track, mix its sources (silence when late)
                -> s16le 48 kHz stereo over a loopback TCP socket per track (FFmpeg input tcp://127.0.0.1:port)
FFmpeg          rawvideo + audio inputs -> encoder -> Matroska with 0.5 s clusters, flushed (crash-safe)
on stop         MKV -> MP4 with -c copy, +faststart (MKV kept if that fails); the ".recording" marker is removed
```
- **Never blocks the render thread**: the render thread only issues the copy, maps buffers whose fence already
  passed, and unmaps buffers the writer released. Conversion, pipe writes and encoding are on other threads.
- **Why I420 in Java**: measured on this PC, a 3840x2160@60 RGBA pipe into FFmpeg tops out near 43 fps whatever
  the transport (pipe or TCP) or encoder; the same at I420 (1.5 bytes/pixel) runs at 100 fps.
- **One clock** (`RecordingClock`): video slot = floor(t × fps), audio samples = t × 48000; pause freezes it, so
  pause/resume yields one continuous file with no gap, and sources are flushed on resume.
- **Honest sizes** (`RecordingPlan.output`): output larger than the capture area only with "Allow scaling up"; then
  the label and the file's `comment` say "Source WxH scaled to WxH (upscaled, not native)". "Native 4K" appears
  only when the captured area really is 3840x2160. Downscaling keeps the shape (16:10 stays 16:10).
- **Encoders**: `ffmpeg -encoders`, then a 1-second test encode per candidate at 1080p and at 4K. Auto order:
  NVENC, AMF, QSV, then x264/x265/SVT-AV1. 4K presets need a hardware encoder that passed the 4K test.
- **Phone window only**: when the 3D phone is in use, the recorder reads the live screen's own off-screen texture
  (`LiveScreen.target()`, 540x1140 at High): the exact phone UI pixels, no world behind it, no perspective or hand
  bob, nothing outside the game. With the flat 2D phone it crops the phone's screen rectangle from the frame.
  Phone closed (or another app with "only one app") -> black frames, never other content.
- **Video call only**: crops `VideoCallView.lastVideoRect()` from the surface it was drawn on (the window, or the
  live screen texture), or a rectangle given through `RecordingRegions.setCallRect(rect, surface)`.
- **Privacy masks**: toasts and the camera self view report their rectangles (`RecordingRegions.mark`) while drawn;
  the writer blacks them out in the file (the player still sees them). "Hide message text" replaces chat bubbles
  and notification bodies on screen while recording.
- **Window resized mid-recording**: the file keeps its size; the new picture is resampled into it.
- **AFK limit**: Minecraft drops to 30 FPS after a minute without input; while recording that limit is reset each tick.
- **Crash recovery**: a `<name>.mkv.recording` marker exists while FFmpeg writes. On the next start, leftovers are
  rewritten with a stream copy and listed as "... (recovered).mkv".

### Audio
- Sources: **game/system audio** = a user-chosen DirectShow capture device (read by a second FFmpeg process,
  `-f dshow -i audio=<device>`, argument list, device name validated); **microphone** = a DirectShow device;
  **CraftPhone call audio** = the decoded call mix, tapped in `voice/AudioEngine` (one additive hook). One mixed
  track or separate tracks (track titles in the MKV).
- **What this PC can really capture** (tested with Minecraft playing note blocks through the speakers):
  - Microphone "Microphone (fifine Microphone)": **works**, the track has sound (see results).
  - "Chat Mix (Elgato Virtual Audio)": capture opens but is **silent** (-91 dB) while the game plays: with the
    current Windows/Wave Link routing it doesn't carry system audio. No other loopback device ("Stereo Mix",
    NVIDIA/Sonar virtual outputs) is offered as a capture device; FFmpeg's `openal` input lists the same two.
    So **game audio capture is not available on this PC without changing routing or installing a loopback
    device** (e.g. enable Stereo Mix, route the game to the Elgato Chat Mix in Wave Link, or a virtual cable).
  - Call audio: implemented as a tap on the decoded mix; **not exercised in a live call test** in this stream.
    When a call is routed through Simple Voice Chat (main's new SVC routing) the tap has no audio.

### Call recording consent
- WebSocket events `call.recording.request | consent | decline | started | stopped | withdrawn` handled by the new
  backend `calls/RecordingConsentService` (RealtimeHandler forwards `call.recording.*`; CallService got
  `joinedUsers()` and a change listener). Only users **joined** to the call can send them and only joined users
  receive them. The server refuses `started` until every other participant consented; a decline removes the request;
  a withdraw, or someone new joining, sends `stopped` to everyone; the requester leaving ends it.
- Client (`record/CallConsent`, `ConsentState`): starting a recording that shows or plays a live call asks first;
  everyone sees "X wants to record this call [Allow recording] [Decline]" in the call screen, a red
  "Recording by X" banner (with "Withdraw consent") while it runs, and a HUD line "This call is being recorded by
  X" with the phone closed. Withdraw / decline / call end stop the recording. Call audio is only added after consent.
- The consent state is kept in main's shared store (compare-and-set), so it holds across backend replicas; the
  tests ran with the in-memory store (Redis mode not tested for this feature).
- Limit: enforcement of the *local* recording is in the client; a modified client could record anyway. The server
  guarantees the signalling and that every participant is told.

## Files
New: `record/` (`Ffmpeg`, `RecordingPlan`, `RecordingClock`, `YuvConverter`, `AudioSources`, `Recorder`,
`FrameGrabber`, `RecordingRegions`, `RecordingSettings`, `RecordingStudio`, `RecordingLibrary`, `RecordingIndicator`,
`CallConsent`, `ConsentState`, `MediaProbe`), `apps/RecordingStudioApp`, `mixin/RecordingFrameMixin`, backend
`calls/RecordingConsentService`, tests `record/RecordingLogicTest`, `record/RecorderPipelineTest`,
`gametest/RecordingCheck`, backend `RecordingConsentFlowTest`.
Small additive edits: `CraftPhoneClient` (init line), `AppRegistry` (one line), `AudioEngine` (tap), `PhoneScreen`
(2D phone rect), `PhoneDisplay` (consent banner, status-bar dot), `NotificationToast`, `MessagesApp`,
`VideoCallView`, `FullScreenVideo` (one line each), `craftphone.mixins.json`, `en_us.json`, backend
`CallService`, `RealtimeHandler`.

## Tests and results (real runs on this PC)
Final runs after merging main (2add62f: shared state / Redis), 2026-12-23:
- Client unit tests: **115 tests, 0 failures, 1 skipped** (the opt-in real-camera test). Recording: `RecordingLogicTest`
  (9: honest sizes and labels, preset reasons, encoder choice, argument lists, encoder/device parsing, pacer, clock,
  RGBA->I420 incl. masks and resampling, consent states) and `RecorderPipelineTest` (3, real FFmpeg, synthetic frames).
- Backend tests: **33 tests, 0 failures**, incl. `RecordingConsentFlowTest` (non-members refused and told nothing,
  a not-yet-joined callee refused, "started" refused without consent, decline blocks, consent -> started seen by
  both, withdraw tells the requester and blocks restarting, events after the call ended refused).
- Client game test (`runClientGameTest`, real Minecraft 1.21.11): **276 PASS, 0 FAIL** (final run and the run before), 1 SKIP (live backend
  checks, needs `-PtestBackend`). `RecordingCheck` results, verbatim from `craftphone-gametest.txt`:

Encoders (1-second test encodes): `h264_nvenc OK (4K OK), h264_amf OK (4K OK), h264_qsv failed, libx264 OK (4K OK),
hevc_nvenc OK (4K OK), hevc_amf OK (4K OK), hevc_qsv failed, libx265 OK (4K OK), av1_nvenc OK (4K OK), av1_amf failed,
av1_qsv failed, libsvtav1 OK (4K OK)`. DirectShow audio devices: `Microphone (fifine Microphone)`, `Chat Mix (Elgato Virtual Audio)`.

(a) 10 s of gameplay (camera turning, note blocks playing) at a 3840x2160 framebuffer, 4K Smooth, hevc_nvenc,
two separate audio tracks from real devices:
```
stream|index=0|codec_name=hevc|codec_type=video|width=3840|height=2160|pix_fmt=yuv420p|r_frame_rate=60/1|avg_frame_rate=314500/5241|nb_frames=629
stream|index=1|codec_name=aac|codec_type=audio|sample_rate=48000|channels=2|...|nb_frames=493
stream|index=2|codec_name=aac|codec_type=audio|sample_rate=48000|channels=2|...|nb_frames=493
format|duration=10.484000|tag:COMMENT=CraftPhone Recording Studio \| Native 4K (3840x2160) \| Minecraft screen \| 60 fps \| hevc_nvenc \| audio: Game audio, Microphone
frames 629, repeated 55, dropped 31 (all 31 drops in the first second, while FFmpeg/NVENC start)
AUDIO Game audio (Chat Mix (Elgato Virtual Audio)): mean -91.0 dB, max -84.3 dB -> silent
AUDIO Microphone (Microphone (fifine Microphone)): mean -56.3 dB, max -33.5 dB -> has sound
```
`avg_frame_rate` 314500/5241 = 60.0: the MP4 is remuxed from MKV, whose millisecond timestamps make the
container duration 10.484 s for 629 frames; `r_frame_rate` is exactly 60/1.

(h) Game FPS at 3840x2160 (vsync off, no FPS cap, light test world): final run **1799 / 1733 without recording
(before / after), 1398 while recording 4K60 HEVC** (about 21 % lower). Previous runs: 1812/1798 vs 1508,
1314/1462 vs 1199, 1119/1358 vs 1135. Final run 4K stats: 633 frames, 57 repeated, 31 dropped (56 / 31 of them
in the first second).

(b) 1080p30 software x264:
```
stream|index=0|codec_name=h264|codec_type=video|width=1920|height=1080|pix_fmt=yuv420p|r_frame_rate=30/1|avg_frame_rate=152000/5067|nb_frames=152
format|duration=5.066000|tag:COMMENT=CraftPhone Recording Studio \| Native 1920x1080 \| Minecraft screen \| 30 fps \| libx264 \| no audio
frames 152, repeated 0, dropped 0
```
(e) A/V sync, a white full-window flash and a 1 kHz beep for the first 100 ms of each recording second, 1080p60
h264_nvenc, measured from the file (signalstats luma onsets vs silencedetect onsets):
`SYNC offsets ms (+ = sound after picture): [0.19, -16.81, 0.19, 0.19, -16.81]` - at most one 60 fps frame.
In the unit pipeline test (synthetic frames, 30 fps): `[0.19, 0.19, 0.19, 0.19]` ms.

(d) Pause: 2 s recording, 2 s paused, 2 s recording -> `duration 4.066 s, 244 frames decoded` (one continuous file);
final run `4.082 s, 245 frames`. Note: in the final run that clip had 163 repeated frames (1 dropped), i.e. the
game delivered fewer new pictures than 60/s during it; the previous run had 6. Not explained yet; the file is still
continuous and the count is shown in the monitor.
Unit test: 1.5 s + (1.5 s paused) + 1.5 s -> 3.033 s.

(f) Phone window only (3D phone held, live screen High):
```
stream|index=0|codec_name=h264|codec_type=video|width=540|height=1140|pix_fmt=yuv420p|r_frame_rate=60/1|...|nb_frames=191
format|duration=3.182000|tag:COMMENT=CraftPhone Recording Studio \| Native 540x1140 \| Phone window only \| 60 fps \| h264_nvenc \| no audio
```
Video call only, with `RecordingRegions.setCallRect` set to the phone's app area (180x350 display units):
`width=540|height=1050|r_frame_rate=60/1`, `Native 540x1050 \| Video call only`.

(c) Crash: FFmpeg killed 3 s into a 1080p30 x264 recording -> "FFmpeg stopped unexpectedly; the part recorded so
far was kept"; the MKV decodes 30 frames; on the next scan it becomes "(recovered).mkv" and is listed as recovered;
the earlier recording's SHA-256 is unchanged. Unit test (killed after 3 s): MKV decodes 62 frames, recovered.

Library: thumbnail made by FFmpeg, rename keeps the extension, deletion of all other test recordings.
Screenshots: `craftphone-rec-01-recording-4k.png` (REC pill), `-02-phone-mode.png`, `-03-studio-record.png`
(Record tab with presets disabled and their reasons at 1920x1080, and the crash message).

(g) Consent: backend test above; client logic in `RecordingLogicTest.consentNeedsEveryoneAndDeclineOrWithdrawStops`.
A full two-client game test of the consent UI during a real call was **not** run.

## Limits and what was not verified
- **Native 4K**: the 4K test used `TestInput.resizeWindow(3840, 2160)`. The game then really renders a
  3840x2160 framebuffer and that is what was recorded (so the file is honestly native 3840x2160), but the
  physical window on the monitor was not necessarily that size. A user-sized 4K window was not tried by hand.
- Game/system audio: no working loopback on this PC (above). Call audio tap: not tested in a live call.
- Start-up: FFmpeg/NVENC need a moment to start; frames due then are dropped and filled by repeats (counted).
- Killed FFmpeg: the MKV keeps everything up to about the last second (pictures inside the encoder + 0.5 s clusters). Until 24 December it was 2 s: 1 s clusters, and x264 used 48 threads on the test PC,
  each holding one picture back; it now uses at most 16 (4K: 124 instead of 166 pictures a second).
- FPS numbers come from a light test world at very high frame rates; heavy worlds were not measured.
- F1 hides the HUD indicator. MP4 files lose the per-track titles (MKV keeps them).
- Consent: a group call where a third person joins during a recording is handled by the server (stop on
  newcomer) but only the two-person flow was tested end to end.
- The Studio UI was rendered and screenshotted in the game test; clicking through every control by hand was not done.

## Needs the user
- To record game audio: make a loopback capture device carry the game's sound (Windows "Stereo Mix", Wave Link
  routing to "Chat Mix", or a virtual cable), then pick it in Settings > Sound.
- FFmpeg must stay installed (not bundled for licensing).

## Sample
`client-mod/build/run/clientGameTest/recordings/Phone sample.mp4` (540x1140 phone window, ~51 KB) is the one test
recording kept; all others were deleted by the test.

## Integration review (2026-12-23)
Fixed: every recording during a call needs consent, whatever the mode (before, "Minecraft screen" modes could film a video call unasked, and a recording started before the call kept running); a call recording stops when the recorder goes offline; auto-delete only removes files that still have the `CraftPhone_<date>` name (it used to delete any old .mp4/.mkv in the chosen folder); the recorder can ask again after a dropped connection; the consent question is no longer covered by "Hide", arrives as a notification, and the user is told why a recording stopped.

Live, two real clients through the Redis code path (jedis-mock), `client-mod/restart-test.sh <dir> -PskipVideo`: client A 403 checks, client B 35, 0 failed: decline, allow, withdraw, recording started before the call, backend killed during the call. Not covered live: a third person joining during a recording, consent in a video call.

## Since then (2026-12-24)
Game audio no longer needs Stereo Mix, Wave Link routing or a virtual cable: "this game only" and "everything you hear" record what Windows plays.
See `aec.md`; the paragraphs above about missing loopback devices are out of date.

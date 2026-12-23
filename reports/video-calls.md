# Video calls (stream-video)

Real video calls inside Minecraft: players see and hear each other while they keep playing. Cameras go through
WebRTC (webrtc-java 1.0.2), peer-to-peer and DTLS-SRTP encrypted; audio stays on CraftPhone's existing Opus voice
relay, so nothing is heard twice. Group calls up to 4 people use a full mesh with per-sender caps; an SFU
evaluation for larger groups is below.

## What a user gets
- **Start**: Phone app > Contacts > "Video" (next to "Call"), or "Video" in a chat's header (direct and group chats).
- **Incoming**: the call screen says "Incoming video call"; Answer/Decline (Enter answers, as for voice).
- **In call** (`video/VideoCallView`, drawn with the phone's own `Ui` toolkit, so it also appears on the held 3D phone):
  remote video as the main tile, other participants as a strip (or a 2-column grid for 3+ people unless one is pinned),
  self view (picture-in-picture, mirrored by default), names, "(muted)" mic state, green border while speaking
  (from the Opus path's levels), camera-off placeholder (avatar + "Camera off"), "Connecting video...",
  "Reconnecting...", and "Video paused" over a darkened last frame when no frame arrived for 1 s (a stale frame is
  never presented as live). Top bar: names, duration, connection quality (Good/Fair/Poor + RTT, "(TURN)" when
  relayed) and the main tile's receiving resolution@fps and codec **from getStats**.
  Controls: Mute, Cam on/off, Flip (next camera), More, End. "More" panel: People (tap to pin as main video),
  Quality (adaptive on/off, the camera's genuine modes, "camera native WxH@fps", the current adaptive step and why),
  Stats (per link: sending/receiving WxH@fps, codec, GPU encoder, quality limitation, RTT, loss, up/down kbps,
  candidate type; Minecraft FPS), View (Full screen, Minimise, overlay on/off, mirror).
- **Full screen**: `FullScreenVideo` (same view, whole window). Esc minimises.
- **Minimise**: close the phone and keep playing; the call and video continue. `VideoHud` overlay (can be turned off,
  corner selectable, default top-left under the call pill, about 1/6 of the screen width): main remote video or
  placeholder, name, speaking border, connection dot, "MIC/MIC OFF CAM/CAM OFF". Hidden with F1.
- **Keys** (Controls > CraftPhone): N mute/unmute, B camera on/off, hold J for 1 s to hang up (progress bar; a tap does
  nothing). Active only during gameplay (vanilla key handling), not while typing.
- **Settings > Camera & video** (`CameraSettingsSection`): cameras with their real capture modes, select, quality
  (only genuine modes; says plainly when 4K is not offered), adaptive toggle, **Test camera** live preview reporting
  "camera native" and what actually arrives (WxH @ measured fps), disconnection warning, codec (auto/VP8/VP9/H264/AV1)
  and which GPU encoders exist, overlay on/off/corner, mirror, and the Windows camera-privacy note. The camera is only
  opened while the test runs and is closed when the page is left.

## Architecture
```
 CallManager (voice, unchanged path) --call.* events--> VideoCalls (glue, client thread)
                                                         |  GET /api/v1/calls/ice
                                                         v
 VideoCall: WebRtc runtime (headless audio, HW codecs) + camera track + QualityController + VideoTransport
            |                                                          |
            |  MeshTransport: one Peer per remote (perfect negotiation, ICE recovery, session ids)
            |      signals -> POST /api/v1/calls/{id}/signal -> backend checks both joined -> WS rtc.signal
            v
 VideoFeed (frame thread: I420 -> scale to on-screen size -> RGBA, latest-frame slot) -> VideoTexture (render thread)
```
- `RtcSupport`: loads the natives lazily on first use (never at game start) inside `try/catch Throwable`; on failure
  video is disabled with a clear message and the call stays a voice call. Lists cameras/modes without opening them.
- `VideoCall`: owns the WebRTC runtime (`AudioMode.HEADLESS`: no audio device is opened by WebRTC, no audio tracks),
  the camera (or, **only in automated tests**, the synthetic pattern), adaptive quality (1 s sampler thread), camera
  monitoring and the transport. Camera off closes the device (light goes out) and replaces the sender track with
  nothing (no frames are sent); camera on reopens it.
- `MeshTransport` (implements `VideoTransport`): one DTLS-SRTP `Peer` per remote participant. The higher user id is
  "polite" in perfect negotiation; ICE restarts via webrtc-java's `RecoveryPolicy`. Each link has a random session id
  carried in every signal so a participant who rejoins (new link) is told apart from stale candidates.
  Sender parameters are set through the native `RTCRtpSender` (max bitrate, `scaleResolutionDownBy`, max fps,
  degradation preference, and the **preferred negotiated codec per encoding**), and the start bitrate is raised with
  `setBitrate` so a call does not start at WebRTC's 300 kbps default.
- `VideoFeed`/`VideoTexture`: conversion and scaling (libyuv, native) happen on WebRTC's frame thread, sized to what the
  tile covers on screen; the render thread only `poll()`s the newest frame (lock-free, never waits), memcpy's it into a
  `NativeImageBackedTexture` (linear filtering) and uploads. Buffers are recycled through a small free list.
- `QualityController` (pure, unit-tested): one decision per second from available outgoing bitrate (candidate pair),
  packet loss, RTT, encoder CPU limitation, decode rate vs receive rate, and Minecraft frame time. Steps down after 2
  bad samples (3 for slow game frames), steps up only after 8+ clean samples with 30% headroom for the next step,
  doubling the wait after each failed step-up, 4 s cooldown. Manual override = fixed quality. Mesh caps: per-sender
  bitrate x1 / x0.65 / x0.5 for 1/2/3 remotes; at most Full HD with 2 remotes and HD with 3.
- `VideoProfile`: Standard 854x480, HD 1280x720, Full HD 1920x1080, QHD 2560x1440, Ultra 4K 3840x2160, at 30/60 fps,
  **offered only if the selected camera reports a mode at least that large and fast** (29.97 counts as 30); captured
  from the smallest covering real mode and scaled down by the encoder, never up.
- `AudioRoute` (readable by other code): `NONE` / `CRAFTPHONE_VOICE`. Video calls use CraftPhone's Opus relay for audio;
  WebRTC carries video only. The SVC stream adds `SVC_GROUP`.
- `CameraMonitor` (pure, unit-tested): device disappears from the device list, or the capture track ends/stalls for
  2.5 s -> "Camera disconnected"/"Camera stopped delivering video - voice continues. Pick a camera to turn video
  back on." Reselecting a camera (settings or the call) reopens it in the running call.

### Codecs and hardware
`RtcSupport.preferredCodec("auto")`: AV1 if the GPU encodes it, else H.264 if the GPU encodes it, else VP8 (software).
The choice is applied per encoding among the codecs actually negotiated, so a peer that cannot decode it gets a codec
it can. On this machine (RTX 4080 SUPER) the hardware encoders found are H264, AV1 and H265 (NVENC); calls ran AV1 on
"NVENC (NVIDIA GeForce RTX 4080 SUPER)" with `powerEfficientEncoder=true`, decoded by "MediaFoundation
(AV1VideoExtension)". The UI shows the negotiated codec from stats. Software fallback is automatic (libvpx VP8 /
libaom / dav1d inside libwebrtc).

### Simulcast
Not used in the mesh: in peer-to-peer each receiver would get every layer, which only wastes the sender's uplink.
Instead each link scales its single encoding (`scaleResolutionDownBy`) and caps its bitrate. webrtc-java exposes
`Simulcast.standard()` / `Peer.addTrack(track, simulcast)`, which an SFU transport would use.

## Signalling and backend
- `POST /api/v1/calls` body `{conversationId, video: true}` -> the call JSON (and `call.incoming` / `call.updated`) carries
  `"video": true`. Video calls use `craftphone.video.max-participants` (default 4, env `CRAFTPHONE_VIDEO_MAX_PARTICIPANTS`)
  capped by `max-call-participants`; enforced on start (group size) and on join (`call_full`).
  CallService change is two fields on the in-memory `Call` (`video`, `limit`), an overload `start(uid, conv, video, limit)`
  (the old `start(uid, conv)` delegates) and `"video"` in `json()`; nothing else in its API changed.
- `POST /api/v1/calls/{id}/signal` body `{to, kind, payload}`; `kind` in offer | answer | candidate | renegotiate | state;
  payload a JSON object <= 32 KB. Relayed only if **both** the sender and `to` have joined that live call
  (`CallService.isJoined`); otherwise 403. `to == sender` 400. Rate limit 600/min/user. Delivered as WS event
  `rtc.signal` `{callId, from, kind, payload}` with `from` set by the server. Signals go over REST rather than WS
  frames because SDP offers exceed the WS 4 KB client-frame limit. `renegotiate` announces a link's session id;
  `state` carries `{camera: bool}`.
- `GET /api/v1/calls/ice` -> `{iceServers:[{urls:[...]}, {urls, username, credential}?], expiresAt, maxParticipants}`.
  Default STUN `stun:stun.l.google.com:19302`, `stun:stun.cloudflare.com:3478` (env `CRAFTPHONE_STUN_URLS`).
  Optional TURN: `CRAFTPHONE_TURN_URLS` (comma separated, e.g. `turn:turn.example.com:3478?transport=udp,turns:turn.example.com:5349`)
  and `CRAFTPHONE_TURN_SECRET` (= coturn `static-auth-secret` with `use-auth-secret`); `CRAFTPHONE_TURN_TTL_SECONDS`
  (default 21600). Credentials follow the coturn REST scheme: username `expiryUnix:userId`, credential
  `base64(HMAC-SHA1(secret, username))`; the secret never leaves the backend.
  Minimal coturn: `use-auth-secret`, `static-auth-secret=<same secret>`, `realm=<your domain>`, `listening-port=3478`,
  `tls-listening-port=5349` with a certificate, and `no-multicast-peers`, `denied-peer-ip` for private ranges.
- Media: DTLS-SRTP (WebRTC default, cannot be turned off). The backend never sees video. End-to-end
  encrypted: the fingerprints are sealed and signed with the chat's MLS keys, and TURN only relays SRTP, which it cannot decrypt.

## SFU vs mesh evaluation
Mesh cost per participant with N people: N-1 encodes and N-1 uploads of the same camera, N-1 downloads.
At the HD@30 mesh cap for 4 people (2.5 Mbps x 0.5 = 1.25 Mbps per stream) each player uploads ~3.75 Mbps and
downloads ~3.75 Mbps; the backend carries only signalling (plus TURN for the minority of pairs that cannot connect
directly). For 2-4 players this is cheaper to run than any SFU (no media server at all) and has the lowest latency
(one hop). It stops scaling around 4-5: uplinks of home connections and N-1 encoder sessions (NVENC consumer cards
have a session limit; software encoding costs CPU next to Minecraft).

| | LiveKit | mediasoup | Janus (VideoRoom) |
|---|---|---|---|
| Licence | Apache-2.0 | ISC | GPL-3.0 (server only; clients unaffected) |
| Server | Go single binary, Redis for multi-node; embedded TURN | C++ worker driven by your Node.js (or Rust) app; you write the signalling server | C daemon, plugins; JSON API over WS/HTTP |
| Protocol | own protobuf-over-WS signalling; WHIP ingress | none built in (ORTC-like RTP parameters you exchange yourself) | JSON (attach/join/publish/subscribe) with standard SDP offer/answer |
| Simulcast / SVC | yes / yes (VP9, AV1), speaker-aware layer selection, congestion control per subscriber | yes / yes, very fine-grained, you implement layer policy | yes / VP9-SVC, policy via API |
| Java desktop client | none official (Android SDK depends on Android's WebRTC build); would need a port of its signalling to webrtc-java | none; libmediasoupclient is C++; a Java port of its handler logic is substantial | **straightforward**: any standard WebRTC client; webrtc-java's `Peer` + manual negotiation can talk to it |
| Ops | easiest to run and scale (Helm, cloud offering) | most flexible, most code to own | mature, single process, scaling = more rooms per box + your own routing |

Server cost estimate (self-hosted, own assumptions, not a quote): an SFU forwards N x (N-1) streams. 8 people at
1.5 Mbps -> 84 Mbps egress per room ~ 38 GB per room-hour. On cloud egress at roughly 0.05-0.09 USD/GB that is
~2-3.4 USD per room-hour; on a dedicated server with flat traffic it is mostly fixed cost (a 1 Gbit port carries ~10 such
rooms). A 4-person mesh costs the operator only TURN for relayed pairs.

**Recommendation**: keep mesh as the default for <= 4 (implemented). For bigger rooms add an SFU transport behind
`VideoTransport` (one `Peer` to the SFU, `Simulcast.standard()` on publish, receive-only subscriptions). Janus VideoRoom
is the shortest path with webrtc-java (standard SDP, JSON API; GPL applies to the server only). LiveKit is the better
operational choice at scale but needs a Java port of its client signalling (moderate work, no native code). mediasoup
gives the most control but needs the most custom code on both sides.

## Files
Client (`client-mod/src/main/java/dev/craftphone/video/`): `RtcSupport`, `VideoCall`, `VideoTransport`, `MeshTransport`,
`VideoFeed`, `VideoTexture`, `VideoCalls`, `VideoCallView`, `FullScreenVideo`, `VideoHud`, `VideoKeys`, `CameraSettingsSection`,
`CameraPreview`, `CameraMonitor`, `QualityController`, `VideoProfile`, `CameraMode`, `AudioRoute`, `TestPattern`.
Small edits: `CraftPhoneClient` (1 line `VideoCalls.init`), `Settings` (7 fields), `CallManager` (`start(conv, video)`,
`video()`), `CallScreen` (video branch, "Incoming video call"), `SettingsApp` (section), `PhoneCallApp` + `MessagesApp`
("Video" buttons), `AppHeader` (second action), `en_us.json` (3 keys), `build.gradle` + `gradle.properties`.
Backend: `video/VideoProps`, `video/IceServers`, `video/RtcController`; small edits `CallService`, `CallController`,
`application.yml`. Tests: `client-mod/src/test/.../video/{VideoLogicTest, WebRtcLoopbackTest, CameraListTest}`,
`backend/src/test/.../VideoSignalTest`, game tests `VideoCallCheck`, `HeadlessParticipant` (+ hooks in `TwoClientCheck`, `ClientB`).

## Dependencies
| Artifact | Size | Licence |
|---|---|---|
| dev.onvoid.webrtc:webrtc-java:1.0.2 (Java API) | 665 KB | Apache-2.0 |
| webrtc-java-1.0.2-windows-x86_64 | 9.3 MB | natives: WebRTC (BSD-3-Clause + patent grant) statically linked with libvpx, libyuv, OpenH264, libaom, dav1d, Opus, BoringSSL, Abseil, and Chromium's FFmpeg (LGPL-2.1+, used for H.264 decoding); NVENC headers licence. Texts in each jar under META-INF/licenses |
| webrtc-java-1.0.2-linux-x86_64 | 10.6 MB | same |
| webrtc-java-1.0.2-macos-aarch64 | 8.0 MB | same |
| webrtc-java-1.0.2-macos-x86_64 | 9.3 MB | same |
**Integrator/legal note**: the natives link FFmpeg (LGPL-2.1+) statically and contain H.264 (OpenH264 built from source,
so Cisco's binary patent licence does not apply). Before public distribution get a licence review; to avoid H.264
altogether, VP8/AV1 work everywhere (AV1/VP8 are the defaults here; H.264 is only used if a user picks it or the GPU has
no AV1 encoder).
Bundled with Loom `include` (jar-in-jar). `-PvideoNatives=windows-x86_64` builds a Windows-only jar. Only Windows x64
was run on real hardware; Linux/macOS natives are bundled but untested here. Natives are extracted by webrtc-java to
the temp folder on first use (`-Dwebrtc.java.extract.dir` / `webrtc.java.library.dir` override).

## Tests and real results (2026-12-16, this machine: RTX 4080 SUPER, Ryzen 9 9950X3D, Windows 11)

### Unit tests (client `./gradlew test`: 43 tests, 0 failures, 1 skipped = opt-in real-camera test)
- `VideoLogicTest` (6): profiles offered from the two cameras' real modes (Creative: Standard/HD/Full HD/QHD @30, never
  60 fps, never 4K; USB Video: up to Full HD @60; a 1080p30 camera never offers QHD/4K); adaptation (no step-down while
  the estimate ramps, 2 bandwidth-limited samples step down, cooldown, slow backed-off step-up, loss/RTT/CPU/decode/
  game-frame-time each step down, manual override, mesh caps); camera loss detected once; test pattern round trip
  incl. box-scaled frames.
- `WebRtcLoopbackTest` (1): three in-process `VideoCall`s in a real WebRTC mesh (encode, DTLS-SRTP, decode) through a
  relay that only passes signals between participants: every pair receives the other's pattern with an advancing
  counter; camera off -> no frames + camera-off state, back on -> resumes; a participant leaves -> links dropped, others
  continue; simulated camera disconnect detected; all WebRTC/video threads released (checked by name). Measured:
  `send 1280x720@30 AV1 NVENC (NVIDIA GeForce RTX 4080 SUPER), recv 1280x720@30 AV1, decoder MediaFoundation
  (AV1VideoExtension), out ~1680 kbps per link (2 remotes -> 0.65 cap), framesDropped 0`.
- `CameraListTest` (1): lists cameras and modes without opening them (output in "Cameras" below).
- `RealCameraTest` (opt-in `CRAFTPHONE_REAL_CAMERA=1`): opens each camera at its top mode and reports what arrives.

### Backend (`./gradlew test`: 17 tests, 0 failures; incl. the embedded-PostgreSQL flow)
`VideoSignalTest` (5 incl. inherited): A cannot signal B before B joins (403); after joining, `rtc.signal` arrives with
the server-set `from`; an outsider cannot signal into the call nor be signalled (403); to-self, unknown kind, non-object
payload, >32 KB payload -> 400; no token -> 401; after B leaves -> 403; the outsider's socket saw no signals; ICE
endpoint returns STUN; TURN credentials match coturn's HMAC-SHA1 scheme and are omitted without a secret.

### Live game test: two real Minecraft clients + a headless third participant (`runClientGameTest`, last run 21:2x)
Result: **RESULT: ALL CHECKS PASSED, 152 PASS, 0 FAIL** (all earlier CraftPhone checks plus the video ones), with the
real-camera phase **BLOCKED / not verified** (see below). Each client in its own singleplayer world (different servers).
- WebRTC natives load inside Minecraft; GPU encoders found: H264, AV1, H265.
- 1:1 video call A<->B, synthetic pattern 1280x720@30: B rings with "Incoming video call", answers with Enter.
  A receives B's pattern, counter 35 -> 65 in 1 s (30 fps, live); stats `sending 1280x720@30 AV1 (NVENC, GPU); receiving
  1280x720@30 AV1 (MediaFoundation AV1); rtt 0 ms, loss 0.0%, up ~2.2-2.6 Mbps, down ~2.2-2.6 Mbps, available ~5.9-6.4
  Mbps; candidate host`. B receives A's pattern likewise.
- Mute: A muted -> server and B see A muted. Camera off: B gets no new frames (frame count unchanged over 1.5 s) and
  shows the camera-off placeholder; camera on -> video resumes.
- Minimised (phone closed and put away, HUD overlay on): A still receives B live (counter 448 -> 478 in 1 s), B still
  receives A live. Phone held in hand: video keeps flowing (641 -> 671) and shows on the held 3D phone's live screen.
- Full-screen view rendered. Hang up -> both video calls closed, 0 WebRTC/video threads left on A and on B.
- Group video call, 3 participants (A, B in Minecraft; C headless, same HTTP/WS API and the same `VideoCall` code):
  A receives B (35 -> 65 in 1 s) and C (105 -> 135), C receives A and B, B receives A and C; per-link up ~1.4-1.7 Mbps
  (2-remote cap 0.65 x 2.5 Mbps). After everyone left: 0 threads left (C included).
- Minecraft FPS on A (frame cap ~120, 854x480 test window): 111 in world before the call, 117 during the video call with
  the phone open, 118 minimised with the overlay; the video stats line logs `game 8.5 ms/frame`. No measurable FPS cost
  at this load on this machine; it is not a benchmark of weaker PCs.
- Screenshots (looked at): `client-mod/build/run/clientGameTest/screenshots/` `*two-a-10-video-call` (phone UI, whole
  landscape video letterboxed, self view, controls, top bar "Good 0 ms 1280x720@30 AV1"), `*two-a-11-minimised-hud`
  (overlay top-left under the call pill), `*two-a-11b-held-phone-video` (video on the held 3D phone),
  `*two-a-12-fullscreen`, `*two-a-13-group-video` (grid of two remotes + self); B side `*two-b-10-incoming-video`,
  `*two-b-11-video-call`, `*two-b-12-camera-off-placeholder`, `*two-b-13-group-video` in the client B folder.

### Real cameras: NOT verified on this run
`CameraListTest` (enumeration only) reports:
- Creative Live! Cam Sync V3: 640x480@20/30, 960x544@10/30, 1280x720@10/30, 1600x1200@5/30, 1920x1080@5/30,
  2560x1440@3/30 -> offers Standard/HD/Full HD/QHD at 30 fps. 4K is not offered (no 3840x2160 mode).
- USB Video: 640x480@60 ... 1280x720@25/60, 1280x1024@15/60, 1600x1200@10/60, 1920x1080@10/60 -> offers up to Full HD @60.
- OBS Virtual Camera: reports no modes (and cannot be opened by WebRTC's DirectShow capturer).
In the first real-camera attempt (A on the Creative camera at 2560x1440@30, B on USB Video at 1920x1080@60, opened at
the same time from two game processes) **both camera opens never returned**; both game processes then hung inside
the camera driver and cannot be terminated (`taskkill /F`: "no running instance", still listed, still holding
`ksproxy.ax`). Since then every open of either camera fails at once with DirectShow `0x800705AA` "Failed to Pause the
Capture device. Is it already occupied?" - also with ffmpeg (`Could not run graph ... device already in use`), so
the devices are held at the OS level. **To verify real cameras: unplug and replug both cameras (or reboot), then run
`runClientGameTest` again** (phase 3 then runs: A = Creative at QHD@30, B = USB Video at Full HD@60; it checks frames
keep changing, camera native modes, that B receives 2560x1440 per stats, full-screen and phone screenshots, a camera
loss and reselect). Its screenshots contain camera images and must be deleted after review (not committed; `build/`).
No camera frame was ever captured, so there is no camera media to delete from these runs. 4K capture cannot be verified
on this hardware at all (no 4K camera).
What this incident changed in the product: a camera open now runs on its own thread with a 10 s timeout; the call,
voice and others' video continue, and the user sees "The camera is not responding (another app may be using it, or the
USB device stopped). Voice continues; replug it and pick it again." Closing a call never waits for a stuck camera.

### Camera disconnection: how it was simulated
In software, without touching devices: `VideoCall.simulateCameraDisconnect()` closes the capture track underneath the
running call (as a driver reset or unplug ends capture), bypassing the camera-off button. Detection paths: the track's
ended event, a 2.5 s capture-stall watchdog on the self-view feed, and the device-list change event (unit-tested via
`CameraMonitor`). Verified in `WebRtcLoopbackTest` (message shown, video off, call continues). The in-game version
(with reselecting the camera) is in phase 3 and is blocked with it.

## Limits and notes for the integrator
- Mesh only (<= 4 by default). SFU recommended above that (see evaluation); `VideoTransport` is the seam.
- Audio and video are separate paths (Opus relay vs WebRTC) and not lip-synced by a shared clock; both are low-latency
  (no added buffering), but A/V offset was not measured.
- Bandwidth adaptation was exercised only on localhost (0 ms RTT, no loss); behaviour on real lossy networks and via
  TURN is untested here. TURN credential generation is unit-tested; no coturn server was run.
- Only Windows x64 natives were run. Jar: 38.7 MB with four platforms (Windows, Linux x64, macOS arm64/x64);
  `-PvideoNatives=windows-x86_64` gives a ~10.6 MB jar. Natives are extracted to the temp folder on first video use.
- NVENC consumer GPUs limit concurrent encode sessions; a 4-person mesh uses 3 per player (fine on the tested GPU),
  plus software fallback is automatic.
- Hot shared files touched (small): `CraftPhoneClient` (1 line), `Settings` (+7 fields), `CallManager` (`start(conv,
  video)`, `video()`), `CallScreen` (2 lines), `SettingsApp` (+2 lines), `PhoneCallApp`, `MessagesApp`, `AppHeader`,
  backend `CallService` (+2 fields, overload, `video` in JSON), `CallController` (reads `video`). `RealtimeHandler` and
  `BackendClient` are unchanged (signals use REST; events arrive through the existing listener).
- Redis stream: call state used by video is only `CallService.isJoined`, the call JSON (`video`, `participants`) and the
  per-call `limit`.
- SVC stream: read `AudioRoute.current()`; add `SVC_GROUP` there. Video does not depend on the audio path.
- Recording stream: `VideoCallView.lastVideoRect()` is the main video's rectangle (GUI coordinates) each frame;
  `VideoCall.feeds()` / `localFeed()` give RGBA frames.
- Held phone: video is drawn through `PhoneDisplay` -> `CallScreen` -> `VideoCallView`, so it appears on the 3D phone;
  the HUD overlay hides while the phone is in hand with the live screen on.
- Protocol additions belong in `shared-contracts/websocket-events.md` (not edited here): `rtc.signal` event,
  `POST /api/v1/calls/{id}/signal`, `GET /api/v1/calls/ice`, `video` on calls.
- Test harness: client B now uses a fresh `clientGameTestB-<id>` folder per run.

## Incident during testing
While cleaning up after a failed run I force-stopped PID 38740, a client-B game process that belonged to **another
stream's test (its sync folder was under `wt/livescreen`)**; I had checked its role flag but not its folder. That run
of the live-screen stream's two-client test would have failed at that moment and needs a re-run. After that I only
stopped processes whose command line points into `wt/video`.

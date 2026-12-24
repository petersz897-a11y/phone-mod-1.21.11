# Simple Voice Chat integration

When every participant of a CraftPhone call (voice or video) is on the same Minecraft server, and that server runs
Simple Voice Chat (SVC) and the CraftPhone companion (this jar), the call's audio moves into a private SVC group and the
CraftPhone relay stops for that call. Otherwise, for example when players are on different servers or a server has no
SVC, calls stay on the CraftPhone relay. Video always goes over WebRTC; only the audio path changes.

## API found and used

- Artifact: `de.maxhenkel.voicechat:voicechat-api` from `https://maven.maxhenkel.de/repository/public`. Versions run
  2.1.12 to 2.6.27. CraftPhone compiles against **2.6.0** (`compileOnly`, never bundled). 2.6.0 is the oldest API that
  ships the `voicechat_api` mod id, and it has everything used here. I diffed the 2.6.0 and 2.6.27 sources: 2.6.27 only
  adds methods (`VolumeConfigAccessor`, `createPacket`, `VoiceHostEvent.getPlayer`), so 2.6.x versions are
  API-compatible.
- Mod used in tests: Modrinth `simple-voice-chat` `fabric-1.21.11-2.6.28`, the newest for 1.21.11 on 2026-12-17. It
  bundles `voicechat-api-2.6.27.jar`. The game log shows `voicechat 1.21.11-2.6.28 \-- voicechat_api 2.6.27`.
- Plugin registration: a `"voicechat"` entrypoint in `fabric.mod.json` points at `dev.craftphone.svc.CraftPhoneSvcPlugin
  implements VoicechatPlugin`. SVC instantiates it only when SVC is installed. `"suggests": {"voicechat": "*"}`; there is
  no `depends`, so CraftPhone loads without SVC.

### Exact API calls

Server side (`SvcServerBridge`, `CraftPhoneSvcPlugin`):

| Call | Purpose |
|---|---|
| `EventRegistration.registerEvent(...)` for `VoicechatServerStartedEvent` and `VoicechatServerStoppedEvent` | Get and drop `VoicechatServerApi` |
| `VoicechatServerApi.getConnectionOf(UUID)` | A player's voice connection |
| `VoicechatConnection.isInstalled()`, `isConnected()`, `isDisabled()` | Eligibility: SVC installed, voice connected, voice not disabled |
| `VoicechatConnection.getGroup()`, `setGroup(Group)`, `setGroup(null)` | Move players in and out, and back to their previous group |
| `VoicechatServerApi.groupBuilder().setName("CraftPhone call").setPassword(random 96-bit hex).setHidden(true).setPersistent(false).setType(Group.Type.ISOLATED).build()` | The private call group |
| `VoicechatServerApi.getGroup(UUID)`, `getGroups()`, `removeGroup(UUID)` | Restore the previous group if it still exists; clean up; diagnostics |
| `PlayerStateChangedEvent` | Re-decide when someone connects, disconnects or disables voice chat |
| `JoinGroupEvent.cancel()` | Refuse anyone else who tries to join a call group (it is also hidden and has a password) |
| `JoinGroupEvent` / `LeaveGroupEvent` from a call member (not caused by CraftPhone) | That call falls back to the relay for everyone |
| `MicrophonePacketEvent.cancel()` (sender from `getSenderConnection()`) | CraftPhone's Mute button inside an SVC group |
| `Group.getId()`, `getName()`, `getType()`, `isHidden()`, `hasPassword()`, `isPersistent()` | Checks and diagnostics |

Client side (`CraftPhoneSvcPlugin`, `SvcStatus`): `ClientVoicechatConnectionEvent.isConnected()`,
`VoicechatClientApi.isMuted()` and `isDisabled()` (read in that event), `MicrophoneMuteEvent.isDisabled()` and
`VoicechatDisableEvent.isDisabled()`. Fabric Loader's mod list gives "installed" (`voicechat`) and the API version
(`voicechat_api`).

## What the API can and can't do (as used here)

- Groups: it can create them (normal, open, isolated; password; hidden; persistent), move a connection in and out, list
  them, and remove them. Non-persistent groups are deleted by SVC when they empty, so `removeGroup` usually returns false
  because the group is already gone.
- Isolation: in an `ISOLATED` group, members hear only each other and nearby non-members don't hear them. Nobody outside
  the call hears call audio.
- Per-participant volume: **the API can't set it.** 2.6.27 adds a read-only `VolumeConfigAccessor`; there is no setter.
  Players use SVC's own "Adjust volumes" screen. CraftPhone's call volume setting only affects the relay.
- Mute: the client API has `isMuted()` but no setter. CraftPhone's Mute in SVC mode works by having the server drop that
  player's `MicrophonePacketEvent`s while they are a muted call member. SVC's own mute key also works.
- Deafen: SVC calls deafen "disable voice chat". The client API can read it (`isDisabled()`) but can't set it. A
  disabled player is not eligible, so the call stays on the relay.
- Client connection state: available only through `ClientVoicechatConnectionEvent`. The diagnostics panel shows
  "unknown" until the first event arrives. The server-side `VoicechatConnection.isConnected()` drives routing.
- Speaking indicators: the client API has `isTalking(UUID)` keyed by Minecraft UUID. The call screen knows CraftPhone
  user ids, not Minecraft UUIDs, so in SVC mode the CraftPhone speaking dots stay idle. SVC's own group HUD shows who
  is talking.

## Design

- **Explicit audio route** (`video/AudioRoute`): `NONE`, `CRAFTPHONE_VOICE`, `SVC_GROUP`. `CallManager.audioRoute()` is
  the single source of truth, and `VideoCalls` copies it to `AudioRoute.current()`. In `SVC_GROUP` the CraftPhone audio
  engine and the `/voice` socket are closed, so nothing is captured, sent or played by CraftPhone. They restart
  automatically if the route drops back.
- **Proof of call membership:** the backend endpoint `GET /api/v1/calls/{id}/route-key` returns a random per-call key,
  only to users who joined the call. Clients announce `(callId, key, joined participant count, muted)` to the companion
  (`craftphone:call_announce`). The companion groups players who announce the same call id and key. It uses SVC only if
  all of these hold:
  - the number of announcers equals every announcer's participant count, and there are at least 2;
  - every announcer is eligible in SVC;
  - SVC's server is running;
  - nobody has opted out.

  A guessed call id without the key never matches. An extra player who knows the key breaks the count, so nobody is
  grouped. The pure rule is `svc/RouteDecision`, and it is unit-tested.
- **Order, so nothing is heard twice:**
  - Switching to SVC: the companion first tells clients `SVC_GROUP` (`craftphone:call_route`), so the relay stops, and
    then forms the group.
  - Switching back: it first takes players out of the group, then tells clients to use the relay.
  - If forming the group fails, or a read-back doesn't show every member in it, the call is marked unusable and goes
    back to the relay. Clients are never left believing a group exists that doesn't.
- **No cross-server assumption:** routing is decided only by the companion of the server the players are on, from
  players actually connected there. A player on another server keeps the whole call on the relay. When a client leaves
  the server, it switches back to the relay at once.
- **Optional dependency safety:**
  - No class outside `svc/CraftPhoneSvcPlugin` and `svc/SvcServerBridge` touches SVC types, and those two are loaded
    only by SVC.
  - The API version is checked against 2.6.0, and every event handler catches `LinkageError`. Either failure turns off
    only this integration, and calls keep the relay.
  - `-Dcraftphone.companion.disabled` also disables the server part.
- **Key conflict found by the live test:** SVC binds M (mute) and H (hide icons) by default, the same as CraftPhone's
  open and hold keys. In the test, pressing the open key did not open the phone. When SVC is installed, CraftPhone now
  defaults to **K** (open) and **U** (take out / put away). All stay rebindable in Controls.
  Corrected on 2026-12-24: the second key was J, which also hangs up when held, and call mute stayed on N, which turns SVC off.
  Call mute is now **Y** with SVC. The game test checks that no default key is used twice.

## Files

- `client-mod/src/main/java/dev/craftphone/svc/`:
  - `RoutePayloads`: the announce and route payloads.
  - `RouteDecision`: the pure rule.
  - `CallRouter`: server state, ordering, Fabric events.
  - `VoiceGroups`: the interface the router needs.
  - `SvcServerBridge`: the SVC server API.
  - `CraftPhoneSvcPlugin`: the SVC plugin.
  - `SvcStatus`: installed, version and client state.
  - `SvcClient`: client announcer and route receiver.
  - `SvcDiagnostics`: the Settings panel and the call-screen label.
- Small additive edits:
  - `CallManager`: route, mute flag, relay counters, `setSvcRoute`.
  - `video/AudioRoute`: `+SVC_GROUP`.
  - `VideoCalls`: route from `CallManager`.
  - `CraftPhoneCommon`: payload registration and `CallRouter.initServer()`.
  - `CraftPhoneClient`: `SvcClient.init()` and the K/J defaults with SVC.
  - `CallScreen`: the "Audio: ..." line.
  - `SettingsApp`: the diagnostics panel in Calls & audio.
  - `fabric.mod.json`, `build.gradle`, `gradle.properties`.
- Backend: `CallService.routeKey()` (random 128-bit per call, joined participants only) and
  `CallController GET /{id}/route-key`. `CallFlowTest` checks the key is the same for both participants and refused to
  an outsider (403) and before answering (403).
- Tests:
  - `client-mod/src/test/java/dev/craftphone/svc/RouteDecisionTest.java` (8 tests).
  - `client-mod/src/gametest/java/dev/craftphone/gametest/SvcCheck.java`, plus hooks in `TwoClientCheck`, `ClientB`
    and `TwoClients`.

## Tests and real results (2026-12-17)

- `cd client-mod && ./gradlew test`: BUILD SUCCESSFUL. `RouteDecisionTest` ran 8 tests with 0 failures.
- `cd backend && ./gradlew test --tests '*CallFlowTest*'`: 4 tests, 0 failures.
- Live test:
  - Command: `./gradlew runClientGameTest -PtestBackend=http://localhost:18106 -PwithSvc -PskipVideo`.
  - Setup: two real clients, each with SVC 2.6.28 and CraftPhone.
  - Result: `RESULT: ALL CHECKS PASSED`. A had 174 PASS, B had 34 PASS. `-PskipVideo` was used because the webcams on
    this PC are stuck.
  - Different servers (A in its own world with companion and SVC, B in its own world without a companion):
    - `PASS A and B on different servers: A's call audio uses the CraftPhone relay`
    - `PASS companion keeps the relay because B is elsewhere: 'The other participants are not on this server'`
    - `PASS B's own world (no shared server): call audio uses the CraftPhone relay` (B's log)
  - A's LAN world (SVC voice server on an ephemeral UDP port), excerpt:
    ```
    PASS lan: Simple Voice Chat server running, A and B connected to it (server API: installed, connected, not disabled)
    PASS lan: A's call audio routed to SVC_GROUP
    PASS lan: voice chat API: the call group contains exactly A and B
    PASS lan: call group is isolated, hidden, password-protected, not persistent (exists type=ISOLATED hidden=true password=true persistent=false)
    PASS lan: A's CraftPhone relay packets stopped (sent 128->128, received 53->53)
    PASS lan: B: SVC_GROUP frozen sent 4->4 received 6->6
    PASS lan: CraftPhone mute -> server drops A's voice chat microphone packets
    PASS lan: after hang-up A is back in 'lobby', B in no group, the call group is gone
    PASS lan: only 'lobby' remains on the voice chat server
    ```
  - Real **dedicated server**:
    - Setup: `worldBuilder().createServer()` with online-mode off and max-players 4. SVC voice ran on UDP 24506
      (`Voice chat server started at port 24506`). A connected through `connect()`; B connected over the network.
    - Same checks, all PASS, for example `dedicated: A's CraftPhone relay packets stopped (sent 138->138, received
      57->57)` and `dedicated: B: SVC_GROUP frozen sent 9->9 received 12->12`.
  - Screenshot: `client-mod/build/run/clientGameTest/screenshots/0063_craftphone-svc-lan-call-screen.png` shows the call
    screen with "Audio: Simple Voice Chat group" and SVC's group HUD with both heads.
  - Relay packets before the switch: A sent 128 (LAN) and 138 (dedicated) relay packets while ringing, before B
    answered and the group formed. At that point no SVC group existed, so the audio was not duplicated.
- Microphone and speakers (the user allowed real devices):
  - Test SVC client config: `config_version=1`, `onboarding_finished=true`, `microphone_activation_type=VOICE`,
    `muted=true`, `voice_chat_volume=0.0`. Gradle writes it into `build/run/clientGameTest/config/voicechat/`, and the
    test copies it into B's fresh folder.
  - SVC opened the real microphone through OpenAL (`ALMicrophone` lines in the logs). It was muted, so nothing was
    transmitted, and playback volume was 0.
  - No recordings were made: the recording key was never pressed, and a search found no audio files in the run folders.
  - The `config_version=1` line matters: without it SVC's migration resets `onboarding_finished=false`. Onboarding then
    reports voice chat as disabled, so routing correctly stays on the relay. This is what the first live run showed.

## Limits

- Speaking dots on the CraftPhone call screen are idle in SVC mode (see above). Per-player volume and deafen use SVC's
  own UI.
- Who can join a call group: a modified client that knows a call's route key, is a joined participant, and is on the
  same server could stand in for an absent participant whose Minecraft identity it can't prove. The companion can't
  verify CraftPhone user ids. Only joined participants get the key, and the count rule blocks extra players.
- On offline-mode servers, Minecraft UUIDs aren't authenticated. This doesn't weaken the key rule, but SVC itself warns
  that its encryption isn't secure in offline mode.
- If the route key request fails, the client doesn't retry for that call, and the call stays on the relay.
- Brief transitions: the relay stops when the companion says SVC, a moment before players are moved, so there can be a
  short gap but never double audio.
- `-PwithSvc` loads SVC with `-Dfabric.addMods` (Fabric Loader remaps it at runtime). Loom's `modLocalRuntime` can't be
  used because SVC 2.6.28 was built with Loom 1.19.7 and this project uses Loom 1.16.1.
- SVC is "All Rights Reserved". It is downloaded from Modrinth's maven for local dev/test runs only (SVC's API docs
  recommend this), and it is never bundled or redistributed.

## Setup for server owners

1. Install Fabric API, Simple Voice Chat (2.6.x for 1.21.11) and the CraftPhone jar on the server. The same jar is the
   companion. Open SVC's UDP port (default 24454, `config/voicechat/voicechat-server.properties`).
2. Players need CraftPhone and Simple Voice Chat on their clients, connected to voice chat (SVC's onboarding done, voice
   chat not disabled).
3. Nothing else to configure. Calls between players on this server move into a private, hidden, isolated group. Calls
   with anyone elsewhere use the CraftPhone relay. Groups in SVC must stay enabled (`enable_groups=true`, the default).
4. Diagnostics: in the phone, Settings > Calls & audio > "In-game voice (Simple Voice Chat)" shows whether SVC is
   installed, the API version and compatibility, the voice server connection (or "unknown"), whether this server has
   the companion with SVC, the current call's route, and why.

## Review fixes (2026-12-22)

- **Push-to-talk in the voice chat group:** the client announced only Mute, so with CraftPhone push-to-talk on and SVC on voice
  activation the microphone was live without holding the key. `CallManager.micSilenced()` (muted, or push-to-talk on and not
  held) is announced instead, and the server drops those microphone packets.
- **Mic state in the group:** the call overlay showed nothing and the call screen no pill. Both now show it, including SVC's own mute.
- Results: client unit tests 101 run, 0 failed, 1 skipped; backend 17 run, 0 failed; live run with `-PwithSvc -PskipVideo`:
  client A 392 PASS, client B 33 PASS, 0 FAIL (LAN and dedicated server, with new push-to-talk checks in both phases).

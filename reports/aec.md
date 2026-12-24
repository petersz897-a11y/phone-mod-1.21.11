# Echo cancellation with WebRTC, and game sound for the Recording Studio

Branch `stream-aec`. "Simulated" and "real hardware" are kept apart everywhere below.

**The most important limit first: echo removal has not been measured on real speakers.** The default output of this
PC is a headset (Corsair Void Wireless v2) and the fifine microphone cannot hear it: a chirp played on it correlates
0.019-0.020 with the microphone, silence gives 0.016. All echo numbers are from simulated rooms.

## Design

```
speaker thread   call sound ------------------> sound card
                                                    |  WASAPI loopback of the output device (LoopbackCapture)
                                                    v  (call, Minecraft, other programs)
                                               AudioTimeline  (placed by time stamp, follows clock drift)
microphone  -> AudioEngine.readFrame -> VoiceProcessor -> EchoAligner -> WebRTC (or EchoCanceller) -> gate -> Opus -> CallCrypto
```

- **WebRTC.** `AudioProcessing` in webrtc-java 1.0.2 works on its own, without a peer connection. It does echo
  cancellation (AEC3), noise suppression (moderate) and automatic volume (AGC2, digital). Each has a switch in Settings >
  Calls & audio, all three on by default. If the library can't load or fails during a call, the old `EchoCanceller` takes over
  (echo only). The settings and the call screen say which one runs and what it listens to, for example "WebRTC, no
  echo heard yet, all sound on Headset Earphone (...)" or "built-in, call sound only (reason)".
- **Reference.** `LoopbackCapture` records what the output device plays, through JNA/COM, no new native file. It reopens
  by itself after a change of default device, unplugging or exclusive mode; Windows converts rate and channels. When
  nothing plays Windows sends nothing, and `AudioTimeline` gives silence for that time. Without loopback the call's own
  sound is the reference, and the status line says so.
- **Drift.** `AudioTimeline` places packets by time stamp and follows the difference between both clocks (small Kalman
  filter, 16-tap interpolation).
- **Realigning.** WebRTC's own delay search needs about 2 s. `EchoAligner` searches every 40 ms over 0-500 ms, moves the
  reference and replays the last 240 ms to the canceller, so it knows the room at once.
- **Headphones.** A canceller that runs without an echo mutes the user's own voice. So it runs only after an echo was
  proven, and stops after 10 s of audible sound without one.
- **Real microphones deliver in blocks.** The fifine driver hands over 31 ms at a time, and Java's blocking `read` looks
  only every ~15 ms. That looked like lost audio 152 times in 10 minutes. `AudioEngine.readFrame` now polls each
  millisecond and subtracts what is still waiting. The microphone buffer is 200 ms instead of 60 ms; the block size stays 31 ms
  with either, so this adds no delay.

### Game sound in the Recording Studio

"Game audio" is off by default, as before. "From" offers:

- **this game only** (default choice): WASAPI process loopback, Windows 10 2004 or newer;
- **everything you hear**: loopback of the output device;
- the recording devices as before.

If "this game only" can't be opened, the track falls back to the device and is named so.

**What "this game only" contains.** Windows is asked for the process tree, but in the measurements only direct children
of the process were caught, not grandchildren. The phone's browser plays from a process below its helper, so **sound of web pages is not in
the track** (measured below). The studio says this next to the choice. Voices of a voice chat mod are part of the game's
sound and are recorded; the studio asks the user to get those players' OK.

**Consent.** `RecordingStudio.inCall`, `ConsentState.stopReason` and `CallConsent` are unchanged: a recording stops when a call
starts, and recording a call needs everyone's OK. In addition the game track is silent while call sound is audible,
and shortly after, unless everyone agreed *and* "Call audio" is on. This is checked when sound is captured and again when it is
written. The first version checked only when writing: a recorder that hung through the end of a call could have picked the
voices up afterwards. A test reproduced it, and it is fixed.

**No voices twice.** With loopback on, the call voices are already in the game track, so no separate call track is
made. With a recording device as source the call track is separate, as before.

## Measurements: real hardware

| What | Result |
|---|---|
| Can the microphone hear the output? | **No** (headset). Chirp 0.019-0.020, silence 0.016 |
| Loopback captures what is played | chirp correlation 1.000, device and process loopback |
| Opening | device 138 ms, process 13 ms |
| 10 minutes, microphone and output, final code | **0 realignments**, speaker/microphone and recording side; estimated drift between the two within 17 ppm of 0, within 6 ppm from minute 5 |
| 55 start/stop cycles of the call audio | Windows handles 769 -> 770, threads 9 -> 9 (none of ours left), private memory 205-209 MB after the first cycles |
| 55 cycles of game-only capture | handles 781 -> 781, threads 9 -> 9, memory 211-212 MB |
| WebRTC library load | 395-490 ms, once, at the first call |
| Game sound in a recorded file (6 note blocks, live game) | all 6 in the file; 12-15 ms after the time stamp of Windows in the last two runs (one 60 fps frame is 16.7 ms) |
| Other program's tone meanwhile | 22.5 and 23.9 dB above its surroundings on the device, 2.1 and -0.2 dB in the file (absent) |
| Web page's tone in the phone's browser | device 24.4 dB, browser helper only 89.5-90.2 dB, **this game only -7.1 dB (absent)** |
| Child processes in "this game only" | direct child 86-88 dB, grandchild -3 to -5 dB (absent) |

The 10-minute run used the production classes for reading, clocks and timeline with a silent stream playing. It shows that
both clocks stay aligned, **not** that echo is removed. No sound was kept. All processor cores were loaded for the first
minutes on purpose. The same run with the old 60 ms microphone buffer had 5 realignments under load and none afterwards.

**This pair of devices hardly drifts.** Microphone and headset both run 19-20 ppm off the PC clock, in the same direction (measured
over 150 s). So the real run shows stable alignment, but following a real drift is shown only by the simulation (120 ppm).

**Game-only capture on long recordings.** Windows stamps this capture by the PC clock, but the sound plays at the headset's pace. Measured
over 17.5 minutes: the captured sound starts 18 ms later than it is heard, gains 1.2 ms per minute, and Windows
sets it back to 19 ms after about 15 minutes. So sound in the file is 0-20 ms later than it was heard, however long the recording is
(until 24 December another 15 ms came on top, see below). "Within one frame" therefore holds against
the time stamps of Windows, not strictly against what is heard. Whether the correction every 15 minutes can be heard was not checked.

CPU and delay (Ryzen 9 9950X3D, machine 4-5 % busy, simulated sound):

| | CPU per 10 ms | 20 ms frame, median / 99 % / longest | Delay, headphones | Delay, cancelling |
|---|---|---|---|---|
| Built-in | 0.329 ms | 0.99 / 1.24 / 2.72 ms | 0 | 5.3 ms |
| WebRTC, echo | 0.311 ms | 0.99 / 1.20 / 3.14 ms | 3.8 ms | 12.1 ms |
| WebRTC, all three (default) | 0.334 ms | 1.02 / 1.32 / 3.08 ms | 9.8 ms | 18.1 ms |

Most of the CPU time is the search for the echo, not the canceller.

## Measurements: simulated rooms

`AecSimulation`: a room, clock drift, and a microphone that delivers like the real one (31 ms blocks). The speech
was made with the text-to-speech of Windows and is not in the repository; `AecBenchTest` is skipped, visibly, without them.

Echo reduction (ERLE, higher is better) at 80 ppm drift, remaining echo in brackets:

| | Call sound only | Call and game sound |
|---|---|---|
| Shipped before (built-in, call sound) | 8.2 dB (-28.6 dBFS) | 3.6 dB (-22.9) |
| Built-in, call sound (fallback without loopback) | 13.3 dB (-33.6) | 3.8 dB (-23.1) |
| Built-in, loopback | 12.4 dB (-32.8) | 16.3 dB (-35.6) |
| WebRTC, call sound | 42.5 dB (-62.8) | 7.3 dB (-26.6) |
| WebRTC, loopback | 38.8 dB (-59.1) | 39.2 dB (-58.5) |
| **WebRTC, loopback, noise, volume (default)** | **38.9 dB (-59.2)** | **51.4 dB (-70.7)** |

Without any drift the shipped canceller reaches 27.6 dB on call sound and 3.4 dB with game sound.

10 minutes per configuration, call and game sound, -120 and +120 ppm, ERLE per minute:

| | First minute | Minutes 2-10 | Worst second |
|---|---|---|---|
| WebRTC, loopback, noise, volume | 53.8-56.4 dB | 60.1-62.1 dB | 43.6 dB |
| WebRTC, loopback, noise | 53.8-56.4 dB | 60.1-62.1 dB | 43.6 dB |
| WebRTC, loopback | 41.6-44.2 dB | 47.9-49.8 dB | 31.3 dB |
| Built-in, loopback | 19.7-21.5 dB | 25.2-33.1 dB | 8.9 dB |
| WebRTC, call sound | 7.4 dB | 6.9-7.2 dB | 0.7 dB |
| Built-in, call sound | 4.1-4.2 dB | 3.7-4.3 dB | -1.5 dB |

No configuration drifts away or diverges.

Realigning after a delay jump, 112 jumps each, target under 500 ms:

| Jump | Sound | In time | Median | 90 % | Worst |
|---|---|---|---|---|---|
| 20-280 ms | call | **112 of 112** | 140 ms | 240 ms | 480 ms |
| 20-280 ms | call and game | **104 of 112** | 160 ms | 380 ms | 1000 ms |
| 3.5-8 ms | call | 101 of 112 | 180 ms | 480 ms | 880 ms |
| 3.5-8 ms | call and game | 95 of 112 | 200 ms | 640 ms | 1000 ms |
| 20-280 ms, shipped before | call | 1 of 112 | 1580 ms | | |
| 20-280 ms, shipped before | call and game | 23 of 112 | 1600 ms | | |

**The 500 ms target is met for every large jump with call sound, not for every jump with game sound.** The late ones need more
sound before the new delay is certain; deciding earlier caused wrong moves.

The user's own voice (default configuration):

- Headphones: -1.0 dB, 0 of 166 quarter seconds lost, no false echo in 10 minutes.
- Speakers, both talking all the time over game sound: -6.1 dB on average, 24 of 166 quarter seconds lowered by more
  than 10 dB; in the first 5 s -13.3 dB and 7 of 14.

## Limits

- No real-speaker result (above). It needs speakers the microphone can hear.
- The simulated speech is synthetic, not recorded from people.
- Talking at the same time on speakers costs parts of your own voice, most in the first seconds.
- Without loopback, game sound still leaks (7 dB WebRTC, 4 dB built-in).
- Noise suppression treats steady sounds as noise: a 440 Hz test tone loses 13 dB, speech 1 dB. The live call checks
  play a tone, so they switch it off. A held note of an instrument would suffer too.
- Jumps under about 3 ms are left to WebRTC itself.
- The first call loads the library, about 0.4-0.5 s on the audio thread.
- Fixed on 24 December: the game track lagged the picture by 15 ms, the time the recorder waits for late packets. The recorder now
  writes all sound 15 ms later instead, so the wait is not in the file (measured with simulated packets: 0-3 ms off). Windows itself stamps
  each new capture differently: 14 captures of one click were 7 ms apart, so a check against a second capture can differ by that much.
- Device change, unplugging and exclusive mode are handled in code, but were not triggered on the real devices: that would have changed the
  user's sound settings. The simulation covers the resulting delay jump.
- The unit test limits for the reduction are 20 dB (WebRTC) and 8 dB (built-in). They were 25 and 10 before the simulated
  microphone delivered in blocks like the real one.

## Tests

On the merged code (main e40575f), 24 December 2026:

- Client unit tests: 212, 0 failed, 4 skipped and shown as skipped (`AecBenchTest` 3, needs speech files; `RealCameraTest` 1).
  The run before failed once in `TokenVaultTest.signOutRemovesTheSavedToken`: its assertions held, but its temporary folder
  could not be deleted. That test is from main and not touched here.
- Backend tests: 50, 0 failed.
- Live test with two clients (`-PtestBackend=http://localhost:18109 -PskipVideo -PbrowserTest`): 504 checks of client A passed,
  client B's own checks passed. Video calls were skipped. The calls in it use a test tone, not the microphone.

`GameSoundCheck` (new, in the live test) plays the note blocks, an unrelated program's tone and a web page's tone.

## Lines to change in the shared documents

- `KNOWN_ISSUES.md:3`, replace with: "Echo cancellation (WebRTC, reference is everything the speakers play) is measured only in
  simulated rooms, not on real speakers yet. When both sides talk at once on speakers, parts of your voice get quieter. If
  Windows can't provide the speaker sound, only the call's own sound is removed, and the settings say so. Headphones remain
  best." Add: "Game audio 'this game only' does not contain sound from web pages in the phone's browser."
- `CHANGELOG.md`, add: "Calls use WebRTC's echo cancellation, noise suppression and automatic volume (each with a
  switch); Minecraft's and other programs' sound is removed too. The built-in canceller stays as fallback. Recording Studio
  records game audio without a Stereo Mix device: this game only, or everything you hear."
- `DECISIONS.md`, add a row: "Echo cancellation through WebRTC's audio processing (webrtc-java, already bundled for video),
  reference from WASAPI loopback through JNA. Replaces the decision of 2026-12-16 (pure Java), which stays as fallback." In line 14 the end
  ("no echo cancellation yet ... candidate for AEC") is out of date.
- `FEATURE_STATUS.md:62`: add noise suppression and automatic volume.
- `FEATURE_STATUS.md:81`: "WebRTC echo cancellation with the speakers' real sound as reference, built-in fallback; 39-51 dB
  in simulated rooms. Not tried on real speakers." Remove "Cannot remove Minecraft's own sounds".
- `FEATURE_STATUS.md:82`: automatic gain control: "Implemented, tested in simulation".
- `PROGRESS.md:8`: "Echo cancellation: WebRTC with loopback reference, simulation-tested; built-in fallback."
- `PROJECT_PLAN.md:9`: no change needed ("simulation-tested" is still true).
- `TESTING.md`: the live test also covers game audio (`GameSoundCheck`); update the unit test count.
- `TODO.md:3`: remove automatic gain control; the real-speaker check stays open.
- `reports/recording.md:77-78, 182, 192`: game audio no longer needs Stereo Mix or a virtual cable; see this report.

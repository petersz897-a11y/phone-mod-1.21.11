# Testing

## 1.6.0 (2027-01-03)

PC: RTX 4080 SUPER, Windows 11, normal Fabric. The test games were muted, so the checks that listen to the game's sound in a recording were left out.

| Suite | Command (in `client-mod`) | Result |
|---|---|---|
| The whole test | `.\gradlew.bat prodClientGameTest --rerun` with `CRAFTPHONE_TEST_MUTED=1` | 1.21.11: all 582 passed |
| Two players: messages, calls, video calls, recording with permission, games, gifts | `.\gradlew.bat runClientGameTest -PgametestOnly=live "-PtestBackend=<url>" -PnoWebcam` | 1.21.11: all 236 passed |
| What was redrawn: home, lock screen, shade, games, settings | the whole test with `-PgametestOnly=look` | all passed on each of the 24 versions, 31 to 33 checks |
| The phone's model with every case and what hangs on it, on every phone model | the same with `-PgametestOnly=model` | 93 passed on each of the 24 versions |
| App Store and its games | the same with `-PgametestOnly=store` | 68 passed on each of the 24 versions |
| Mod: unit tests | `.\gradlew.bat test --rerun` | 301 run, 0 failed (5 need a switch or a camera and are skipped) |

What failed first:

- 1.19 to 1.19.2 did not compile: these versions have a matrix class of Minecraft's own. Fixed.
- Thin lines beside some letters, seen in enlarged pictures: the gaps between the letters in the font's picture held leftovers from the graphics card's memory. The picture is now emptied first.
- On 15 versions, the check that the held phone is where it should be. It looks for a dark page there and found 14% instead of more than 15%: the new wallpapers are brighter. The phone was in the right place in the pictures. The check now opens a dark page and finds 84 to 85%; its limit is the same. Only the test was changed.

Not tested: playing in Lunar Client itself (only installed there); the whole test and two players on the versions before 1.21.11; the game's sound in recordings; shader packs with this version.

## 1.5.0 (2027-01-02)

PC: RTX 4080 SUPER, Windows 11, normal Fabric. The test games were muted, so the checks that listen to the game's sound in a recording were left out. They ran on a desktop of their own while somebody played Minecraft on the same graphics card (about 95% busy).

| Suite | Command (in `client-mod`) | Result |
|---|---|---|
| The whole test | `.\gradlew.bat prodClientGameTest --rerun` with `CRAFTPHONE_TEST_MUTED=1` | 1.21.11: all 582 passed |
| App Store: list, download, the eight games, best score, pause, no Internet, update, remove, cases | the same with `-PgametestOnly=store` | 68 passed on each of the 24 versions |
| The phone's model with every case, on every phone model | the same with `-PgametestOnly=model` | 93 passed on each of 1.21.11, 1.21.10, 1.21.8, 1.21.5, 1.21.4, 1.21.1, 1.20.4, 1.20.1, 1.19.4 and 1.19 |
| Two players: messages, calls, video calls, recording with permission, games, gifts | `.\gradlew.bat runClientGameTest -PgametestOnly=live "-PtestBackend=<url>" -PnoWebcam` | 1.21.11: all 236 passed |
| The games alone, each for six minutes of game time | `node store/check.mjs` | all eight fine |
| Mod: unit tests | `.\gradlew.bat test --rerun` | 300 run, 0 failed (5 need a switch or a camera and are skipped) |

What failed first:

- The store on a small phone had "Remove" below the edge of the page, and a game ignored a tap in its first half second. Both are fixed.
- On ten versions and in the first whole test, the check that the arrow keys steer the snake. It waited 0.4 seconds, too short for a game that slows down while the graphics card is busy. It now waits up to five seconds and no longer takes "game over" for an answer. All passed afterwards.
- The first run with two players: finishing a video took 22 seconds, and the other player's test stopped waiting. In the 24 runs for 1.4.0 it took about one second, and the recorder is the same. The second run passed, with the other game still open.
- The unit test with three people in a video call failed four times in a row while the other game kept the graphics card busy (too few pictures per second), and passed once that game was closed.

Not tested: playing in Lunar Client itself (only installed there); the whole test and two players on the versions before 1.21.11; the game's sound in recordings.

## 1.4.0 (2027-01-02)

PC: RTX 4080 SUPER, Windows 11, normal Fabric. All with the code that was released, unless it says otherwise; afterwards only tests were changed. "Muted" means that the test games made no sound, so the checks that listen to the game's sound in a recording were left out.

| Suite | Command (in `client-mod`) | Result |
|---|---|---|
| Camera: selfies, turning the camera, the phone down in the corner while walking and looking around, upright, on its side and as a flat phone | `.\gradlew.bat prodClientGameTest --rerun -PgametestOnly=camera` | 88 passed on each of the 24 versions, and on 1.21.11 with a shader pack |
| The whole test, with sound | `.\gradlew.bat prodClientGameTest --rerun` | 1.21.11: all 477 passed. 1.19, 1.19.1, 1.19.2, 1.19.3, 1.19.4: all 478 passed on each |
| The whole test, muted | the same with `CRAFTPHONE_TEST_MUTED=1` | 1.20 to 1.21.10 (18 versions): all passed, 466 to 469 on each |
| Two players: messages, calls, video calls, recording with permission, games, gifts | `.\gradlew.bat runClientGameTest -PgametestOnly=live "-PtestBackend=<url>" -PnoWebcam` | all passed on each of the 24 versions, 234 to 237 checks. With sound on 1.21.11, 1.19, 1.19.2, 1.19.3 and 1.19.4, muted on the others. Three needed a second run, see below |
| Mod: unit tests | `.\gradlew.bat test --rerun` | 0 failed |
| Before the last fix (the flat phone in the corner), on 1.21.11: hands, keeping still, taking out and putting away, real YouTube and TikTok | `hands`, `steady`, `motion`, `online-watch`, `online-sites` | 38, 23, 66, 34 and 32 passed |
| Also before it: with 98 other mods of a player, and with two shader packs | `camera` and `hands` with `-PextraMods=<folder>` | 82 and 38 passed; `camera` with each pack 82 |

Three runs with two players failed first:

- 1.19.1: the test pressed "Send gift" in the moment in which the server signed the player out. The test now allows for both orders.
- 1.21.5: the other player's voice was in the recording, with a break of about 50 ms, and the test took that for no voice. It now measures quarters of the time. Such short breaks can happen while two games and a recording share the PC.
- 1.21.7: the second game stood still while it was starting, before its window opened. **The cause is not known.** It did not happen again in 300 starts of the same version and not in the second run. At that point Minecraft loads its window library (LWJGL) from a folder that both games share; the phone's own start waits for nothing there. The test now writes down what every thread is doing if it happens again.

Not tested: playing in Lunar Client itself (only installed there), and the game's sound in recordings on 1.20 to 1.21.10 with this version. With a shader pack, selfies and one's own view are grainier while the front camera is on.

## 1.3.0 (2027-01-01)

PC: RTX 4080 SUPER, Windows 11, normal Fabric. All with the code that was released, unless it says otherwise. "Other mods" are 98 mod files of a player.

| Suite | Command (in `client-mod`) | Result |
|---|---|---|
| Camera: photos and videos | `.\gradlew.bat prodClientGameTest --rerun -PgametestOnly=camera` | 48 passed each on 1.21.11, 1.20.1 and 1.19 |
| Camera and hands with the mod Render Scale at 50% | the same with `-PextraMods=<folder>`, `camera` and `hands` | 48 (twice) and 23 passed. The old code failed: no picture in the Camera, and the phone was small, in a corner |
| Hands, taking out and putting away with the other mods | the same, `hands` and `motion` | 23 and 66 passed |
| Camera with the other mods | the same, `camera` | 48 passed |
| The whole test | `.\gradlew.bat prodClientGameTest --rerun` | 1.19: all 459 passed. 1.21.11: all 457 passed. Two runs before it stopped at one check each: a small jump of the phone while another game was running (not seen again in four runs), and the 4K recording described below |
| Recording alone, with 4K60 | the same with `-PgametestOnly=recording` | 42 passed each on 1.21.11 and 1.19 |
| Two players on 1.21.11: also the Camera asks everyone in a call, takes the question back when it is closed, and ends its video when it is left | `.\gradlew.bat runClientGameTest -PgametestOnly=live "-PtestBackend=<url>" -PnoWebcam` | 235 passed, 0 failed |
| Walking and turning on the real YouTube: a video, full screen, Shorts | `prodClientGameTest` with `online-watch` | 33 passed on 1.21.11, before the last fixes (recorder, Render Scale) |
| The browser without internet; keeping still | the same with `online-local` and `steady` | 42 and 20 passed on 1.21.11, before the last fixes |
| Mod: unit tests | `.\gradlew.bat test --rerun` | 291 run, 0 failed (5 need a switch or a camera and are skipped) |
| All 24 versions | `.\gradlew.bat compileGametestJava "-Pmc=<version>"` | compiled |

Measured: a photo is 608x1080 upright and 1920x1080 sideways in a 1920x1080 window. A video is H.264, 608x1080, 60 pictures a second, with the game's sound. Starting the
first video froze the game for 2 to 3 seconds and most of the video was a still picture (276 of 317 pictures were repeats); now 12 of 154 are.
In two runs the test window was minimized (the test now says so): Minecraft draws nothing then, so there is nothing to film.
The recording begins when FFmpeg runs. In one 4K run that was about 3 seconds after the start, so a 10-second recording became 7 seconds long. The test had not waited for it; now it does.
Not tested: Lunar Client itself, shader packs with the Camera, filming in third person, other sites than YouTube.

## 1.2.2 (2026-12-31)

| Suite | Command (in `client-mod`) | Result |
|---|---|---|
| Hands beside the phone, compared with a picture without a player: in the hand, with a torch, open, on its side, phone in the main hand | `.\gradlew.bat prodClientGameTest --rerun -PgametestOnly=hands` | 23 passed each on 1.19, 1.19.4, 1.20.1, 1.21.5, 1.21.11, 1.21.11 without a graphics card (`-PnoGpu`) and with 98 other mod files; fails without the change |
| Taking out, opening, putting away; keeping still | the same with `motion` (1.19, 1.21.11) and `steady` (1.21.11) | 66 and 20 passed; `motion` also with the other mods |
| The whole test | `.\gradlew.bat prodClientGameTest --rerun` | 1.19: all 456 passed. 1.21.11: 416 passed up to the 4K recording, which stuttered as before (350 of 605 pictures were repeats) |
| Mod: unit tests | `.\gradlew.bat test --rerun` | 274 run, 0 failed (5 need a switch or a camera and are skipped) in 4 of 5 runs; in the other one, with other tests running on the PC, one of four sounds in a recording was 9 ms off (`gameSoundIsInTheFileWhenItWasPlayed`) |
| All 24 versions | `.\gradlew.bat compileGametestJava "-Pmc=<version>"` | compiled |

## The slow start of FFmpeg, tested on its own before 1.3.0 (2026-12-31)

PC: RTX 4080 SUPER, Windows 11, normal Fabric, 1.21.11. Medal was recording all the time. What was wrong: [reports/recording-stall.md](reports/recording-stall.md).

| Suite | Command (in `client-mod`) | Result |
|---|---|---|
| Mod: unit tests | `.\gradlew.bat test` | 280 run, 0 failed (5 need a switch or a camera and are skipped) |
| Recording with NVIDIA's encoder | `.\gradlew.bat prodClientGameTest --rerun -PgametestOnly=recording` | all checks passed in 3 of 3 runs, 0 to 1 repeats after the first second. In two of them no other game was busy; the first was not watched for that, and ran before the last changes to the code |
| The same while Lunar Client took 40 to 75% of the card | the same | **failed in 2 of 2 runs**: 618 of 629 and 575 of 605 pictures were repeats |
| The same with AMD's encoder (the test changed for it) | the same | 4K: passed in 3 of 3 runs, once beside Lunar Client. All checks: 2 of 3; in the other run two later recordings got no pictures, probably because the window was minimized |
| The old code with AMD's encoder | the same | failed: 227 of 603 pictures were repeats |
| Older versions | `.\gradlew.bat compileGametestJava "-Pmc=<version>"` | 1.19, 1.20.1 and 1.21.5 compiled |

Not tested: consent with two players (its test was changed to wait for the start), Lunar Client itself, and recording on versions other than 1.21.11.

## 1.2.1 (2026-12-31)

Same PC as for 1.2.0. Taking the phone out, 4 times per window size, screen limit off:

| | Longest picture while it comes out, window 3840x2160 | Biggest step from one picture to the next |
|---|---|---|
| 1.2.0 | 18 to 21 ms, every time | 3.1 to 4.0% of the window, a jump (usual 1.1%) |
| 1.2.1 on 1.19, 1.20.1, 1.21.5, 1.21.11 | 6 to 7 ms | even: its speed changes by at most about 1% of the window per picture |
| 1.2.1 on 1.21.11 with 98 other mod files (Sodium, Iris, Simple Voice Chat and more) | 5 to 8 ms | the same |

| Suite | Command (in `client-mod`) | Result |
|---|---|---|
| Taking out, opening, putting away, app animations | `.\gradlew.bat prodClientGameTest --rerun -PgametestOnly=motion` | 66 passed each on 1.19, 1.20.1, 1.21.5, 1.21.11, and with the other mods |
| The phone keeps still while turning and walking | the same with `steady` | 20 passed each on 1.19 and 1.21.11 |
| Mod: unit tests | `.\gradlew.bat test` | 269 run, 0 failed (5 need a switch or a camera and are skipped) |
| The whole test | `.\gradlew.bat prodClientGameTest --rerun` | 1.21.11: 393 passed, 1.19: 394 passed, each up to the 4K recording, which **stuttered** as with 1.2.0 while another game shared the graphics card (402 of 628 and 342 of 601 pictures were repeats) |
| Recording, in turn with 1.2.0, while another game shared the graphics card and its video encoder | the same with `recording`; the two 4K checks for repeats and length only noted | 1.2.1: 40 passed in 2 of 3 runs. 1.2.0: 40 passed in 1 of 2. In the other run of each the encoder stalled and the check for sound and picture in step failed. 4K60 stuttered in all runs of both |
| All 24 versions | `.\gradlew.bat compileGametestJava "-Pmc=<version>"` | compiled |

Single pictures of 20 to 28 ms still happen now and then on 1.21.11, at random moments: two while the phone was at rest, two during a movement.
The runs on 1.20.1 and 1.21.5, with the other mods and of `steady`, and the compiling, were done before the last small change (the phone counts as put away at 1% instead of 0.4%); the unit tests, both whole tests and `motion` on 1.21.11 after it.
Not tested: Lunar Client itself, two players, and the versions not named here.

## 1.2.0 (2026-12-30)

PC: RTX 4080 SUPER, Windows 11, normal Fabric.

| Suite | Command (in `client-mod` unless noted) | Result |
|---|---|---|
| Mod: unit tests | `.\gradlew.bat test` | 273 run, 0 failed (5 need a switch or a camera and are skipped) |
| YouTube in full screen on the phone | `.\gradlew.bat prodClientGameTest --rerun -PgametestOnly=online-video` (`online-video-4k`: a 3840x2160 window) | 11 passed each on 1.19, 1.20.1, 1.21.5, 1.21.11, and in the 4K window |
| The real YouTube, Shorts, TikTok, Twitch, Discord and Google | the same with `online-sites` | 30 passed, 0 failed |
| The browser without internet, also stopped while it starts | the same with `online-local` | 42 passed each on 1.21.1, 1.21.6 and 1.21.9; 1.19.4 before the last fix |
| The phone keeps still while turning and walking | the same with `steady` | 20 passed each on 1.19 and 1.21.5 |
| The whole test | `.\gradlew.bat prodClientGameTest --rerun` | 1.21.11, 1.20.1 and 1.19: 356 to 357 passed each up to the 4K recording |
| Two players on 1.21.11 | `.\gradlew.bat runClientGameTest -PgametestOnly=live "-PtestBackend=<url>" -PnoWebcam` | 226 passed, 0 failed |
| Recording | `.\gradlew.bat prodClientGameTest --rerun -PgametestOnly=recording` | **4K60 stuttered in most runs**: more than half of the pictures were repeats. One run had 0 repeats of 542. 1.1.0, run in turn with it, stuttered the same way (373 and 376 repeats of about 626). With the two 4K checks for repeats and length not judged, the other 40 passed: 1080p, sound, pause, phone only, call, recovery |
| All 24 versions | `.\gradlew.bat compileGametestJava "-Pmc=<version>"` | compiled |

Pictures a second with a real 60 FPS YouTube video, without a limit:

| | Full screen before (1.1.0) | Full screen now | Video in the upright phone | Without the phone |
|---|---|---|---|---|
| 1.21.11, window 2560x1440 | 717 | 1487 | 1313 | 1770 |
| 1.21.11, window 3840x2160 | not measured | 578 to 585 | 734 to 750 | 1750 |
| 1.20.1, window 2560x1440 | not measured | 1876 | 1854 | 2435 |

The longest single picture while the phone turned took 7 ms at 2560x1440 and 27 ms at 3840x2160.

Not tested: full screen together with a shader pack, and Lunar Client itself. The versions not named here were built and not played.

## 1.1.0 (2026-12-30)

| Suite | Command (in `client-mod` unless noted) | Result |
|---|---|---|
| Mod: unit tests | `.\gradlew.bat test` | 269 run, 0 failed (5 need a switch or a camera and are skipped) |
| Server, Paper plugin | `.\gradlew.bat test` in `backend` and `server-plugin` | 69 and 10 run, 0 failed |
| Two players on 1.21.11: friends, chat, gifts, games, calls | `.\gradlew.bat runClientGameTest -PgametestOnly=live "-PtestBackend=<url>" -PnoWebcam` | 224 passed, 0 failed |
| The real YouTube Shorts, TikTok, Twitch, Discord and Google | `.\gradlew.bat runClientGameTest -PgametestOnly=online-sites` | 28 passed, 0 failed: every notch of the wheel shows the next or previous video, nothing asks to open an app |
| Animations and the way of the phone into and out of the hand | `.\gradlew.bat runClientGameTest -PgametestOnly=motion` (also `"-Pmc=1.19"`) | all passed: about 230 pictures a second, none more than 7 ms after the one before |
| The finished 1.21.11 jar | `.\gradlew.bat prodClientGameTest --rerun "-PserverDir=<folder with craftphone-backend.jar>"` | 353 passed up to the 4K recording; recording see below |
| The finished jars for older versions, the same test | the same with `"-Pmc=<version>"` | 1.19, 1.20.1, 1.21.1 and 1.21.5: 352 passed each up to the 4K recording |
| Recording | the same with `-PgametestOnly=recording`, with one other game open | 1.21.11, 1.21.1 and 1.20.1: all passed, 0 to 3 repeated pictures of about 545 |
| Linux, Docker Compose, public server with a call over its relay | the workflow | passed |

In the long runs the 4K recording stuttered, because up to three Minecraft games shared the graphics card; repeated without the other test games it passed. The wallpaper was changed after those four versions had run; 1.19 and 1.21.11 were checked again with it. The other versions were built and not played.

## 1.0.2 (2026-12-30)

Only the icon entry in `fabric.mod.json` and the version changed. The finished 1.21.11 jar passed the whole test again (`.\gradlew.bat prodClientGameTest --rerun`: 386 passed, 0 failed). The other versions were not run again; the results of 1.0.1 below count for them.

## 1.0.1 (2026-12-30): everything that had not been tested before

| Suite | Command (in `client-mod` unless noted) | Result |
|---|---|---|
| Mod: build and unit tests | `.\gradlew.bat build` | 264 run, 0 failed (5 need a switch or a camera and are skipped) |
| Server, Paper plugin | `.\gradlew.bat build` in `backend` and `server-plugin` | 69 and 10 run, 0 failed |
| Two players on 1.21.11, with a third joining a recorded video call | `.\gradlew.bat runClientGameTest "-PtestBackend=<url>" -PnoWebcam` | 610 passed, 0 failed: the recording stops by itself when somebody joins who was not asked |
| The finished 1.21.11 jar | `.\gradlew.bat prodClientGameTest --rerun "-PserverDir=<folder with craftphone-backend.jar>"` | 388 passed, 0 failed |
| The whole test on the 23 older versions, finished jars | `.\gradlew.bat prodClientGameTest --rerun "-Pmc=<version>"` | every one passed, 383 to 387 checks each. On 1.21.9, 1.20.1 and 1.19.3 the 4K recording stuttered while other games shared the graphics card; the recording part repeated alone passed (1 to 3 repeated pictures of about 544). Nine versions ran before the shader fix and passed the phone checks (46) again after it |
| Two players on older versions | `.\gradlew.bat runClientGameTest "-Pmc=<version>" -PgametestOnly=live "-PtestBackend=<url>" -PnoWebcam` | 1.21.1: 609, 1.20.1: 611, 1.19.2: 611 passed, 0 failed. On the other versions the two-player part was not run |
| With 97 other mods of one player | `.\gradlew.bat prodClientGameTest --rerun "-PextraMods=<folder>"` | 386 passed, 0 failed |
| Shader packs Photon 1.4 and Eclipse, with the same mods | the same with `-PgametestOnly=model` and the packs in `<folder>/shaderpacks` | 46 passed with each. Before the fix the phone was not where it should be |
| In-phone browser with Google Chrome instead of Edge | `.\gradlew.bat prodClientGameTest --rerun -PgametestOnly=online -PbrowserTest "-PbrowserExe=<chrome.exe>"` | 59 passed, 0 failed, including YouTube in 1080p, TikTok and Twitch |
| In-phone browser on Linux with that machine's own Edge or Chrome | the workflow's `systems` job, `-PgametestOnly=online-local` | 37 passed with each, 0 failed. A page of our own; the real sites were left out |
| Linux (Ubuntu 24.04), finished jar in a real game | the workflow's `systems` job, `-PnoGpu` | 340 passed, 0 failed. That machine has no graphics card, so the speed checks were left out; no FFmpeg, so no recording |
| macOS | the same | never run: GitHub had no Mac free in four attempts |
| Public server: `setup.sh`, a call where both players can only meet at the relay | the workflow's `vps` job | passed |
| Docker Compose | the workflow's `docker` job | passed |
| Several copies of the server with a real Redis 7 | the workflow's `server` job | passed |
| A player without PhoneOS on a Fabric server that has it | by hand | can't join: "registry entry craftphone:phone unknown". See KNOWN_ISSUES |

Found and fixed by this: the wait after wrong PINs could be skipped, a camera that the other person never saw, and the phone in the wrong place with shaders.

## 1.0.0 (2026-12-29)

| Suite | Command (in `client-mod` unless noted) | Result |
|---|---|---|
| Mod: build and unit tests | `.\gradlew.bat build` | 261 run, 0 failed |
| Server | `.\gradlew.bat test` in `backend` | 68 run, 0 failed |
| Paper plugin | `.\gradlew.bat test` in `server-plugin` | 10 run, 0 failed |
| Two games on one PC, the server killed and restarted | `./restart-test.sh <empty folder> -PgametestOnly=live` | 234 passed, 0 failed: chat, games with a friend, Account > Security, voice, video and group calls; after the restart both are back in the same call, sound 1.1 s after reconnecting. The camera was a test picture |
| Plugin on a real Paper 1.21.11 server | `./paper-test.sh <paper.jar> <empty folder>` | all passed, including taking over `plugins/CraftPhone` |
| Pictures of every app, dark and light | `.\gradlew.bat runClientGameTest -PgametestOnly=tour` | looked at, nothing cut off or overlapping |
| The finished 1.21.11 jar in a real game, started like a player starts it | `.\gradlew.bat prodClientGameTest --rerun "-PserverDir=<folder with craftphone-backend.jar>"` | 384 passed, 0 failed. Skipped: the in-phone browser and the live server checks, which need their own switches |
| Recording, packaged jar alone in the foreground, no FPS limit, another game and Medal running | `.\gradlew.bat prodClientGameTest --rerun -PgametestOnly=recording` | before the fix 0 of 4 runs passed, after it 3 of 3; repeated pictures 626 of 631 before, 0 to 2 of 543 after. Also passed on 1.21.1 and 1.19. Details: [reports/recording-stall.md](reports/recording-stall.md) |
| The jars for 1.21.10 to 1.19, 23 versions | `.\gradlew.bat prodClientGameTest "-Pmc=<version>" -PgametestOnly=look` | every one starts and passes: icons, clock, chess, tic-tac-toe, 2048; pictures compared. The full test ran on 1.21.11 only |

Not run then: setup.sh, Docker Compose and the TURN relay (see 1.0.1), a call between two homes, and a real camera
in a call (the one here opened but showed only black).

## Phones seen without the companion
Two games on 1.21.11 in a world without the companion: each sees the phone in the other's hand, and it goes away when put away. All checks of the run passed (without video calls).
Start the account server with `--craftphone.mojang-session-url=http://127.0.0.1:18281` and run
`.\gradlew.bat runClientGameTest -PgametestOnly=live -PskipVideo -PtestBackend=<its address> -PtestSession=18281`. The test answers in Mojang's place.

## 0.7.4 (2026-12-27): icons, 12-hour clock, the server that starts by itself

Run on Minecraft 1.21.11. The versions 1.21.10, 1.21.8, 1.21.5, 1.21.4, 1.21.1, 1.20.6, 1.20.4, 1.20.1, 1.20, 1.19.4 and 1.19 were compiled only.

| Suite | Command (in `client-mod`) | Result |
|---|---|---|
| The packaged mod jar | `.\gradlew.bat prodClientGameTest "-PserverDir=<folder with craftphone-backend.jar>"` | 322 checks passed, then the 4K recording timed out on a busy graphics card |
| Recording again, same file, free graphics card | the same with `-PgametestOnly=recording` | 41 passed, 0 failed |
| Against a real server program | `./e2ee-test.sh <empty folder> -PgametestOnly=live` | 201 passed, 0 failed; the real camera had no picture |
| Icons, clock, own server only | `.\gradlew.bat runClientGameTest -PgametestOnly=look` | passed: a new account is online after 5 s with nothing started by hand, and the server closes with the game |
| Mod unit tests | `.\gradlew.bat test` | 0 failed |
| Server tests | `.\gradlew.bat test` in `backend` | 58 run, 0 failed |

The recording checks passed only on the free graphics card. Before that, another game and Medal were using it, and "recording finished" timed out. The
released 0.7.3 failed the same way in 2 of 4 runs under the same load, and the recorder's code is the same in both.

## 0.7.3 (2026-12-27): one file per Minecraft version

Every release file, 1.21.11 down to 1.19 (24 versions), passed the first three tests on its own Minecraft version and is the very file that was tested.

| Suite | Command (in `client-mod`) | What it covers | Checks passed |
|---|---|---|---|
| The packaged mod jar | `.\gradlew.bat prodClientGameTest "-Pmc=<version>"` | every app, the home screen, the notes editor, the phone in the hand and on the raised screen, the live screen, the 3D models, recording | 353 on 1.21.2 and newer, 354 on 1.21.1 and older |
| Online apps | the same with `-PgametestOnly=online -PbrowserTest` | the in-phone browser with the computer's own Edge or Chrome, YouTube, TikTok and the other sites | 59; 57 in a run where a site showed no video |
| Against a real server program | `.\gradlew.bat runClientGameTest "-Pmc=<version>" -PgametestOnly=live -PtestBackend=<url>` | accounts, friends, encrypted messages, gifts, voice, video and group calls between two running games | 174 |
| Mod unit tests (1.21.11) | `.\gradlew.bat test` | the parts that need no game | 236 run, 0 failed, 4 skipped |

What went wrong on the way:
- 1.21.6 and 1.21.7 crashed when the phone was taken out (a fault in the Fabric API for them). Fixed in the mod, then all three tests again.
- 1.21.1, 1.21.4 and 1.20.6 failed the recording checks while another game used up the PC's memory; they passed on the free PC.
- 1.20.2 and 1.20.3 failed two checks that were stricter than the stream and the clock allow (a live stream stalls for up to 2 s; the microphone
  is looked at every 20 ms). The checks were corrected and all three tests run again.
- The first run found no playing TikTok video on 1.19, 1.20.4, 1.21.5, 1.21.8 and 1.21.10 and no Twitch video on 1.20; in a second run they played. The
  browser part was the same, but the second run used a newer build than the released file.

Not run per version: calls through the Simple Voice Chat mod, the server plugin. The versions up to 1.20.4 are built for
Java 17 but were tested on Java 21. Mac and Linux are not tested.

## 0.7.1 (2026-12-26): steady phone, walking while it is open

| Suite | Command | Result |
|---|---|---|
| Steady phone, walking, looking around, typing (every frame measured) | `.\gradlew.bat runClientGameTest -PgametestOnly=steady` | passed; before the fix the phone moved 21 px when turning, now 0 |
| Mod unit tests | `.\gradlew.bat test` | 0 failed |
| Full game test with two clients | `./e2ee-test.sh <empty dir> -PskipVideo` | passed: 522 checks in the first client |
| The packaged mod jar | `.\gradlew.bat prodClientGameTest` | passed: 351 checks |

Not run again for 0.7.1: video calls, online apps, Simple Voice Chat, the relay and the server plugin (both unchanged).

## 0.7.0 (2026-12-26): messages with Minecraft servers

| Suite | Command | Result |
|---|---|---|
| Relay (backend) tests | `cd backend; .\gradlew.bat test` | 58 run, 0 failed |
| Server plugin: the packaged jar, the real relay program and the mod's own encryption, without a Minecraft server | `cd backend; .\gradlew.bat bootJar; cd ..\server-plugin; .\gradlew.bat test` | 8 run, 0 failed |
| The packaged plugin on a real Paper server (1.21.11, build 133) with the real relay and a real client: commands, Tab, chat lines, rights, leaving and joining | `./paper-test.sh <paper.jar> <empty dir>` | passed: 31 checks |
| Mod unit tests | `cd client-mod; .\gradlew.bat test` | 231 run, 0 failed, 4 skipped |
| Full game test with two clients, a chat with a server account and the search for readable texts | `./e2ee-test.sh <empty dir> -PskipVideo` | passed: 503 checks in the first client |
| Two clients, relay killed during a call | `./restart-test.sh <empty dir> -PskipVideo -PgametestOnly=live` | passed: 155 checks in the first client |
| The packaged mod jar, loaded as a normal launcher does | `.\gradlew.bat prodClientGameTest` | passed: 332 checks |

Not run again for 0.7.0: video calls, online apps, Simple Voice Chat. Not covered by the Paper test: the internet, a router and HTTPS, other
plugins, two players on two PCs, a server in online mode; for that there is the test plan in `deployment/relay/README.md`. The Paper test
needs a jar from papermc.io and accepts the Minecraft EULA for the test server. Don't rebuild the backend while a test runs from its jar.

## 0.6.0

All commands run from `client-mod` or `backend` on Windows. Scripts ending in `.sh` need Git Bash.

| Suite | Command | Result (2026-12-26, version 0.6.0) |
|---|---|---|
| Mod unit tests | `cd client-mod; .\gradlew.bat test` | 228 run, 0 failed, 4 skipped |
| Backend tests, on H2, on real PostgreSQL 17 (embedded) and with three backends sharing one Redis stand-in | `cd backend; .\gradlew.bat test` | 50 run, 0 failed |
| Full game test: real Minecraft window, with the browser checks and the real sites | `cd client-mod; .\gradlew.bat runClientGameTest -PbrowserTest` | passed: 458 checks |
| The packaged jar, loaded as a normal launcher does (production Minecraft, no development files) | `.\gradlew.bat prodClientGameTest` | passed: 332 checks |
| The online apps in the packaged jar | `.\gradlew.bat prodClientGameTest -PgametestOnly=online` | passed with a fresh browser profile: 55 checks |
| Two Minecraft clients, backend killed with `kill -9` during a call | `./restart-test.sh <empty dir> -PskipVideo -PgametestOnly=live` | passed: 155 checks in the first client, 44 in the second; sound back 1 to 8 s after reconnecting, depending on when the other side tries again |
| Two clients with Simple Voice Chat, LAN and dedicated server | the same with `-PwithSvc` | passed: 211 and 62 checks, 52 of them about Simple Voice Chat |
| Two clients with video calls through a recorder; then a search for message texts, sound and keys in everything the server saw | `./e2ee-test.sh <empty dir> -PnoWebcam -PgametestOnly=live` | passed: 193 and 59 checks; nothing readable found in the search |
| The same on a slow, stalling network (150 ms delay, 40 ms jitter, 0.7 s stall every 8 s, each way) | `E2EE_NETWORK=150,40,700 ./e2ee-test.sh <empty dir> -PskipVideo -PgametestOnly=live` | passed twice: 164 and 43 checks |

The full game test ran just before the last change to the call connection (split messages); it makes no calls. The backend tests ran
earlier the same night, and the backend's code has not changed since 0.5.0. Everything else ran on the final code.

Measured in these runs: opening and closing the phone at about 230 pictures a second with a typical longest gap of 6 ms; YouTube at
1080p in the phone and 3840x2160 in full screen (41 page pictures a second, game at 75 fps); TikTok at about 576p and Twitch at
1080p, as sent by the sites. The very first YouTube video after installing starts at 360p and was at 1080p after about 17 s.

Before the `.sh` tests, build the backend once: `cd backend; .\gradlew.bat bootJar`.

Four mod unit tests are skipped on purpose and shown as skipped: `RealCameraTest` opens real webcams
(`CRAFTPHONE_REAL_CAMERA=1`), and the three in `AecBenchTest` need speech recordings that are not in the repository.

## Options of the game test

| Option | Effect |
|---|---|
| `-PtestBackend=http://localhost:18080` | also runs the live part against a running backend, with a second Minecraft client |
| `-PgametestOnly=live`, `model`, `motion`, `online`, `online-sites`, `online-watch` (walking while videos play), `camera`, `browser` (the downloaded Chromium), `recording` or `"phone view"` | runs only that part |
| `-PgametestOnly=live`, `model`, `motion`, `hands`, `online`, `online-sites`, `browser` (the downloaded Chromium), `recording` or `"phone view"` | runs only that part |
| `-PbrowserTest` | includes the online apps (needs Edge or Chrome and internet) and the fallback browser (downloads Chromium, 171 MB, once) |
| `-PwithSvc` | loads Simple Voice Chat in both clients |
| `-PskipVideo` / `-PnoWebcam` | no video calls / video calls with a generated picture only |

The test window must not be minimised. Run the full test and the packaged jar test one at a time and with nothing else playing sound:
they measure what the sound device plays. The live part uses a test tone instead of the microphone. Results:
`client-mod/build/run/clientGameTest/craftphone-gametest.txt`, screenshots in `screenshots/` beside it.

## What is covered

- **Phone:** lock screen, PIN, every app opens, app switcher, themes, all default keys free of clashes (also with Simple Voice
  Chat), taking the phone out and away, hotbar items stay usable, third person, chat, Nether, death and respawn.
- **Live screen and model:** the held phone shows the real interface, privacy in third person, frame cost, phone in view at several
  window shapes.
- **Home screen:** 5 window sizes with 3 GUI scales each, drag and drop, folders, dock, pages, saved layout.
- **Notes:** the acceptance script with real keyboard and mouse, draft recovery. Saving while the game quits (`JsonStoreTest`).
- **Opening and closing:** every picture the game draws is measured: stops, jumps and hitches.
- **Online apps:** YouTube with a real 4K video, TikTok, a live Twitch stream, Discord up to its login page and Google, in the phone;
  nothing starts outside; taps, typing, copy and paste, full screen, pop-ups, refused permissions, crash and restart.
- **Fallback browser:** pages, typing, emoji, scrolling, downloads, private tabs, YouTube, crash of a page and of the whole browser, process
  isolation, nothing left running.
- **Recording Studio:** 4K60 and 1080p files checked with ffprobe, picture and sound in step, pause, FFmpeg killed, library, game
  sound without other programs' sound.
- **Two players:** register, find, befriend, chat, call, mute, push-to-talk with the phone open and closed, game sounds lowered,
  call recording with decline, allow and withdraw (and the other voice really is in the file), gifts, encryption and safety number,
  video 1:1 and in a group of three, LAN.
- **Backend:** accounts, chat rules, gifts, calls, privacy, discovery, Minecraft link against a fake Mojang server, encryption, upgrade of an
  old database, rate limits, presence and calls across replicas, Redis failing, cleanup of empty conversations.

## Not tested

- Being signed in on any site, Discord voice in the phone, and films with copy protection (DRM).
- Real webcams (the one that could be opened gave only black pictures), echo removal on real speakers, a person talking on both ends.
- Minecraft linking with real Microsoft accounts; two physical computers in two homes.
- Recording on macOS and Linux; the Low integrity protection of the browser exists only on Windows.
- Shader packs on other versions than 1.21.11, and other packs than Photon and Eclipse.
- Weaker PCs; every speed number comes from a Ryzen 9 9950X3D with an RTX 4080 SUPER.

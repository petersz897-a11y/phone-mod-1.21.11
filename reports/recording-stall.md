# Why recordings stood still

Three causes: the game itself keeps the encoder waiting (fixed in 1.0.0), a slow start of FFmpeg (fixed after 1.2.1), and another game that keeps the card
busy (not fixed, see the end).

## 1. Our own game leaves the encoder no turn (fixed in 1.0.0)

**What happened:** with an NVIDIA encoder the finished video was often almost a still picture (626 of 631 pictures were repeats), or stopping took more
than a minute. The phone said nothing. Until 0.7.4 our notes blamed "a busy graphics card".

**Cause:** Minecraft in the foreground, drawing as fast as it can, leaves NVIDIA's encoder no turn on the card. Measured on 2026-12-29 (RTX 4080 SUPER,
3840x2160, another game and Medal running) with an FFmpeg of its own beside the packaged game, one second of video each:

| Beside the game | Time |
|---|---|
| NVENC, game without a limit (585 to 700 FPS), four different settings | 9 s (given up) to 45 s |
| NVENC, lower priority for the game on the graphics card (`D3DKMTSetProcessSchedulingPriorityClass`) | 12 s (given up) |
| NVENC, game limited to 60 or 120 | 1.0 to 1.3 s |
| AMD's encoder (the processor's own graphics), or x264 | 1.1 s, 0.5 to 0.7 s |

A limit of 120 was enough in one recording and not in another. Our tests seldom saw it: a test window behind another one isn't favoured by Windows.

**Fix:** while the graphics card encodes, the game draws at most 66 pictures a second, and fewer (down to 30) after each second in which more than a quarter
of the pictures got lost. The switch is in Recording Studio > Settings > "Limit the game's FPS". An encoder that writes nothing for 15 seconds ends
the recording with a message and keeps the part before.

## 2. FFmpeg started late, and the video never caught up (fixed after 1.2.1)

**What happened:** more than half of the pictures of most 4K60 recordings were repeats, also without another game.

**Cause,** measured on 2026-12-31 (same PC, Medal recording all the time):
- Windows took 2.8 to 3.3 s to start FFmpeg from the running game the first time, and 0.25 to 0.5 s later on. Outside the game it takes 4 to 29 ms. Why Windows
  is slow there is not known. We started it on the game's own thread, so the game stood still too, and the recording's clock was already running.
- The video therefore began about 180 pictures behind. NVIDIA's encoder manages about 120 pictures a second at 4K, so writing these repeats took seconds,
  and the new pictures of that time were lost.
- The FPS limit took those losses for an overloaded encoder, lowered the game to 49 and then 36 FPS, and never raised it again. From then on a 60 FPS video
  had to repeat pictures, although each write took only 2.8 ms.

Reading pictures back, converting them (2.4 ms) and the pipe were not the cause: FFmpeg alone took 264 to 293 pictures a second when it threw them away, 194 with x264
and 121 with `hevc_nvenc`. Medal's own encoder was not the cause either: it ran during the good recordings too.

**Fix:** FFmpeg starts on a thread of its own and the clock waits for it. While the game delivers no pictures, the gap is filled at once. The FPS limit
goes up again after each second without a loss. The first second still loses some pictures while the encoder opens.

| 4K60, pictures after the first second that are repeats | Before | After |
|---|---|---|
| NVIDIA (`hevc_nvenc`) | 373 of 625, 384 of 626 | 1 of 544, 0 of 544 with no other game busy; 0 of 545 without a look at the card's load |
| AMD (`hevc_amf`) | 227 of 603 | 0 of 541, 0 of 541, 1 of 545 |

## 3. Another game keeps the card busy (not fixed)

While a second Minecraft (Lunar Client) took 40 to 75% of the card, NVIDIA's encoder stood still for up to 2.5 s at a time: 618 of 629 and 575 of 605
pictures were repeats (for the first, the load was measured just after it). Our limit slows down only our own game. The same without our game, only FFmpeg fed with 240 pictures at 60 a second (4 s):

| Encoder | Time |
|---|---|
| `hevc_nvenc` | not done after 25 s |
| `hevc_nvenc`, FFmpeg with high priority on the graphics card | 24 s |
| `hevc_amf` (the processor's own graphics) | 4.0 s |
| `libx264`, fastest setting | 4.0 s |

One of the good AMD recordings was made while that game was running. So: with another game open, choose the AMD encoder in Recording Studio > Settings.

Not explained: in two test runs one short recording at 1080p or of the phone alone still lost many pictures (172 of 193 with NVIDIA, 291 of 717 with AMD). In
one run two recordings got no new pictures at all; probably the window was minimized, because Minecraft then skips the step where we take the picture.

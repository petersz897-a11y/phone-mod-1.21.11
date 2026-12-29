# Why recordings stood still (fixed in 1.0.0)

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

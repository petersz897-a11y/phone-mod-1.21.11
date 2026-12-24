# External integrations

Each service has its own adapter; a failure stays inside that app.

| Service | What works now | How | Needs for more |
|---|---|---|---|
| Web browser | Search (Google/DuckDuckGo/Bing), addresses, bookmarks, history, private mode | In the phone on Windows x64: Chromium (JCEF 152) in its own process, downloaded once after asking. Elsewhere, or if you prefer: the system browser | H.264, AAC and DRM need a different Chromium build with licences |
| YouTube | Search, saved channels, shortcuts | The official site in the phone's browser; a video was played in a test | Data API key for search results in the phone's own design |
| Twitch | Search, saved streamers, categories | The official site in the phone's browser. Not opened in a test; streams that need H.264 will probably not play | Helix API needs a client ID |
| TikTok | Search, creators, tags | The official site in the phone's browser. Not opened in a test; videos that need H.264 will probably not play | No general public API |
| Google | Search + Gmail/Calendar/Drive/Maps shortcuts | Official URLs | OAuth client (per-service scopes) for account features |
| Discord | Invite links, open app (`discord://`), open web client | Official URLs | OAuth app for account linking; bot token for bot features. No self-bots or user-token use, ever. CraftPhone chat is separate from Discord. |
| Simple Voice Chat | A call's sound runs in a private group when everybody is on the same server with it and the CraftPhone companion | Official plugin API, 2.6 or newer; nothing bundled | - |
| FFmpeg | Encoding for the Recording Studio | The FFmpeg installed on the PC, as a separate process; not bundled | - |
| Weather | Current conditions + 5-day forecast for a typed city | Open-Meteo geocoding + forecast APIs (no key, non-commercial use free) | - |

No external credentials are stored in the mod. When OAuth integrations are added, client secrets will live on the backend only and the mod will use the system browser with PKCE.

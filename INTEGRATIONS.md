# External integrations

Each service has its own adapter; a failure stays inside that app.

| Service | What works now | How | Needs for more |
|---|---|---|---|
| Web browser | Search (Google/DuckDuckGo/Bing), addresses, bookmarks, history, private mode | Opens the system browser (`ExternalLinks`) | Embedded browsing: JCEF or another Chromium off-screen renderer, packaged natives, input bridging (planned) |
| YouTube | Search, saved channels, shortcuts | Official youtube.com URLs | Embedded player: browser engine + IFrame Player API rules; Data API key for in-phone search results |
| Twitch | Search, saved streamers, categories | Official twitch.tv URLs | Embeds need an HTTPS `parent` domain (not possible from a game client without a hosted page); Helix API needs a client ID |
| TikTok | Search, creators, tags | Official tiktok.com URLs | Official embed needs a browser engine; no general public API |
| Google | Search + Gmail/Calendar/Drive/Maps shortcuts | Official URLs | OAuth client (per-service scopes) for account features |
| Discord | Invite links, open app (`discord://`), open web client | Official URLs | OAuth app for account linking; bot token for bot features. No self-bots or user-token use, ever. CraftPhone chat is separate from Discord. |
| Weather | Current conditions + 5-day forecast for a typed city | Open-Meteo geocoding + forecast APIs (no key, non-commercial use free) | - |

No external credentials are stored in the mod. When OAuth integrations are added, client secrets will live on the backend only and the mod will use the system browser with PKCE.

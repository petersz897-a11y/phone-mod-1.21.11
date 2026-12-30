# External integrations

Each service has its own adapter; a failure stays inside that app.

| Service | What works now | How | Needs for more |
|---|---|---|---|
| Web browser | Search (Google/DuckDuckGo/Bing), addresses, bookmarks, history, private mode | In the phone, drawn by the PC's own Edge or Chrome (invisible, own profile, private pipe). Without either: Chromium (JCEF 152), downloaded once after asking | - |
| YouTube | The site, search, saved channels, shortcuts | youtube.com in the phone; played at 1080p, full screen on the turned phone at up to 1440p in a test | Data API key for search results in the phone's own design |
| Twitch | The site, search, saved streamers, categories | twitch.tv in the phone; a live stream played at 1080p in a test | Helix API needs a client ID |
| TikTok | The feed, search, creators, tags | tiktok.com in the phone; the feed played in a test | No general public API |
| Google | Search + Gmail/Calendar/Drive/Maps shortcuts | The sites in the phone | OAuth client (per-service scopes) for account features |
| Discord | The web client, invite links | discord.com in the phone; tested up to its sign-in page. The Discord program is never started | OAuth app for account linking; bot token for bot features. No self-bots or user-token use, ever. PhoneOS chat is separate from Discord. |
| Simple Voice Chat | A call's sound runs in a private group when everybody is on the same server with it and the PhoneOS companion | Official plugin API, 2.6 or newer; nothing bundled | - |
| FFmpeg | Encoding for the Recording Studio | The FFmpeg installed on the PC, as a separate process; not bundled | - |
| Weather | Current conditions + 5-day forecast for a typed city | Open-Meteo geocoding + forecast APIs (no key, non-commercial use free) | - |

No external credentials are stored in the mod. When OAuth integrations are added, client secrets will live on the backend only and the mod will use the system browser with PKCE.

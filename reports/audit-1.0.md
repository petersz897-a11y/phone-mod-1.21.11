# Audit for 1.0.0

What was wrong before 1.0.0, where, and how it behaves now. Line numbers are those of the code before the fix (`5b53cf2`).
`backend/` paths are below `backend/src/main/java/dev/craftphone/backend/`, `mod/` paths below `client-mod/src/main/java/dev/craftphone/`.

## Server
| Where | Before | Now |
|---|---|---|
| `backend/auth/TokenService.java:80` | A lost answer to a session refresh looked like a stolen token: the player was signed out | The previous token works for two more minutes |
| `backend/auth/AuthController.java:135,146,152,166` | A signed-out device kept its live connection and call audio | Both are cut at once |
| `backend/auth/AuthController.java:161,175` | Unlimited guesses at the current password | 5 a minute |
| `backend/auth/AuthController.java:86,165` | Long passwords with accents or emoji ended in "server error" | A clear message |
| `backend/realtime/Presence.java:165` | A player whose connection died silently stayed "online" | Offline after two missed answers |
| `backend/realtime/RealtimeHandler.java:58` | One slow phone could hold up events for others | Every connection has its own queue |
| `backend/realtime/Presence.java:126` | Phones were told about changes before these were stored, and read the old state | Told after they are stored |
| `backend/realtime/Presence.java:89,98`, `backend/calls/VoiceRelay.java:68,133` | Connecting while another connection closed could lose the new one | Done in one step |
| `backend/calls/VoiceRelay.java:54` | Connections that never signed in stayed open for ever | Closed after 10 seconds |
| `backend/calls/CallService.java:205` | A call that failed to start went on ringing | It ends |
| `backend/calls/CallService.java:219` | Who declined a group call could not join later | They can while it runs |
| `backend/chat/ChatService.java:195` | A wrong read mark could hide future messages | It never goes beyond the last message |
| `backend/chat/ChatService.java:65` | Chats were sorted by number of messages | Sorted by the latest one |
| `backend/chat/ChatController.java:86` | Two people adding members at once could pass the group limit | Counted under a lock |
| `backend/discovery/MinecraftController.java:84` | While Mojang answered slowly, a database connection was blocked | Asked outside the transaction |
| `backend/common/AuthInterceptor.java:16` | No general limit for a runaway client | 1200 requests a minute |
| `backend/maintenance/CleanupJob.java:73` | Old sessions and log entries piled up | Removed after 7 and 90 days |
| `application.yml:5` | Anybody could fake their address in `X-Forwarded-For` and get round the login limits | Believed only from a private network |

## Mod
| Where | Before | Now |
|---|---|---|
| `mod/net/BackendClient.java` | Several requests renewed the session at once and signed each other out | One renewal at a time |
| `mod/net/BackendClient.java` | A dead connection was noticed only after minutes | A heartbeat notices it |
| `mod/apps/MessagesApp.java:136-141` | An answer that came late was shown in the chat opened meanwhile | It is dropped |
| `mod/apps/MessagesApp.java:248-252` | A text written offline was lost with the game | Kept encrypted, sent once, by itself |
| `mod/apps/MessagesApp.java:136` | Only the last 60 messages could be read | Scrolling up loads older ones |
| `mod/apps/SettingsApp.java:231-315` | Opening and closing sound devices froze the picture for a moment | Done in the background |
| `mod/voice/CallManager.java` | All call sound went through the server; without it the call was silent | Straight between players, the server as fallback |
| `mod/video/VideoCallView.java:90` | In a group video call your own picture covered a name | It has its own tile |
| `mod/net/BackendClient.java:260` | After signing out, apps still showed the old account | They start afresh |
| `mod/apps/SettingsApp.java`, server only | Password, other devices and account could only be managed with server commands | Account > Security |

## Found by the tests of the new parts
| Where | Before | Now |
|---|---|---|
| `mod/record/Recorder.java`, new `mixin/RecordingFrameLimitMixin.java` | A game drawing without a limit left the NVIDIA encoder no turn: almost a still picture, or no end when stopping ([measurements](recording-stall.md)) | The game holds back while the graphics card records |
| `mod/record/Recorder.java` | An encoder that hung without exiting was not noticed: the phone went on showing "recording", and stopping took more than a minute | After 15 seconds without a new byte the recording ends, keeps the part before and says so |
| `mod/apps/games/MatchScreen.java` | A move that failed to send while the live connection stayed up was never sent again | Tried again every 5 seconds |
| `mod/apps/SecurityPage.java` | The result was shown at the top of a page scrolled to its end | The page goes back to the top |

What is still open is in [KNOWN_ISSUES.md](../KNOWN_ISSUES.md).

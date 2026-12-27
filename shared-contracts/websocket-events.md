# CraftPhone WebSocket protocol (v1)

Endpoint: `wss://<server>/ws` (`ws://` only for local testing).

## Handshake
1. Client connects. No token in the URL (URLs end up in logs).
2. Client's first frame within 10 s: `{"type":"auth","token":"<access token>"}`. Anything else closes the socket (1008).
3. Server replies `{"type":"ready","data":{"userId":123}}`.

After every (re)connect the client must re-fetch what it may have missed over REST
(`GET /api/v1/conversations`, `GET /api/v1/conversations/{id}/messages?after=<lastSeq>`).
Events are a live convenience; the database is the record. Clients de-duplicate by message `id`.

## Server -> client events
All events: `{"type": "...", "data": {...}}`.

| type | data | when |
|---|---|---|
| `ready` | `{userId}` | auth accepted |
| `message.new` | Message | a message was stored in a conversation you belong to (also sent to the sender's other devices) |
| `message.updated` | Message | edited or deleted for everyone (`deleted: true`, `body: ""`) |
| `receipt.delivered` | `{conversationId, userId, seq}` | a member's device has everything up to `seq`; not sent for members who are invisible or hide their status |
| `game.invited`, `game.updated` | a game as in `GET /games/{id}` | to both players: an invitation, an answer, a move, the end |
| `conversation.new` | Conversation | you were added to a group |
| `typing` | `{conversationId, userId}` | a member is typing (expires client-side after ~4 s) |
| `friend.request` | `{id, from: User}` | someone sent you a request |
| `friend.accepted` | `{user: User}` | your request was accepted |
| `presence` | `{userId, online, status}` | a friend connected/disconnected or changed status (invisible users appear offline) |
| `gift.received` | GiftTransfer | a friend sent you a gift |
| `call.incoming` | Call | someone started a call in a conversation you belong to |
| `call.updated` | Call | someone joined, left, declined or (un)muted |
| `call.ended` | `{callId, conversationId, reason}` | reason: ended, missed, declined, cancelled |
| `rtc.signal` | `{callId, from, kind, payload}` | WebRTC signal from another participant of a video call (sent with `POST /api/v1/calls/{id}/signal`); `payload` is sealed with the chat's keys, `from` is set by the server |
| `call.recording.request`, `.consent`, `.decline`, `.started`, `.stopped`, `.withdrawn` | `{callId, userId, participants, reason?}` | somebody in your call asks to record it, answers, starts or stops. `userId` is -1 when the server stopped it (`reason`: participant_joined, requester_left) |
| `call.recording.error` | `{callId, reason}` | your last `call.recording.*` frame was refused: unknown_event, not_in_call, no_request, already_recording, consent_missing, nobody_to_ask, not_recording, nothing_to_withdraw, busy |
| `e2ee.changed` | `{conversationId}` | members joined or left, or a device changed the group keys: fetch the log, and remove devices that are gone |
| `pong` | - | reply to ping |

Messages with `encrypted: true` have an empty `body`; fetch the ciphertext from `GET /api/v1/e2ee/conversations/{id}?after=<last log id>`.

### Discovery and presence (0.4.0)
- `presence` data is now exactly what the receiving friend may see: `{userId, online, status, statusMessage?, inMinecraft?, usingCraftPhone?, server?}`. Missing fields mean hidden. `inMinecraft` comes only from the user's own game (`activity` frame), never from being connected.
- `friend.rejected` `{requestId, user}` to the sender when a request is declined; `friend.cancelled` `{requestId}` to the recipient when the sender withdraws it; `friend.removed` `{userId}` to the other side of an unfriend.

## Client -> server frames
| type | fields | effect |
|---|---|---|
| `auth` | `token` | must be first |
| `typing` | `conversationId` | relayed to other members if you are a member; rate it at most every 3 s |
| `ping` | - | server answers `pong` |
| `call.recording.request`, `.consent`, `.decline`, `.started`, `.stopped`, `.withdrawn` | `callId` | consent for recording a call; only for users who joined it. `started` is refused until every other participant consented |

Frames over 4 KB close the connection (1009).

- `{"type":"activity","inMinecraft":bool,"phoneOpen":bool,"server":"host"|absent,"holdingPhone":bool}`: what the game is doing. Sent on change and every 30 s. `server` is only sent if the player chose to share it (and the backend still applies `shareServer`).

## Call audio: `/voice`
First frame (text): `{"type":"auth","token":"<access token>","callId":N}`; you must have joined the call. Server answers `{"type":"ready"}`.
Client -> server binary: `[seq: uint16 BE][SFrame]`, at most 100 packets/s and 1308 bytes of SFrame.
Server -> client binary: `[sender user id: int64 BE][seq: uint16 BE][SFrame]`. The SFrame (RFC 9605, AES_128_GCM_SHA256_128) holds
one Opus packet (20 ms, 48 kHz mono, <= 1275 bytes); metadata is the 2-byte `seq`; key id = 40 random bits, 16 bits MLS leaf index,
8 bits MLS epoch; base key = MLS exporter, label `CraftPhone call audio`, context = call id in decimal. The server has no key. Muted senders are dropped. Slow receivers lose packets rather than queueing delay.

## Reconnection (client)
Exponential backoff with jitter: 1 s, 2 s, 4 s ... capped at 64 s. Refresh the access token before reconnecting;
on a 401 from refresh, sign out and ask the user to sign in again.

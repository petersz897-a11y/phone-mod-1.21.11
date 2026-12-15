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
| `conversation.new` | Conversation | you were added to a group |
| `typing` | `{conversationId, userId}` | a member is typing (expires client-side after ~4 s) |
| `friend.request` | `{id, from: User}` | someone sent you a request |
| `friend.accepted` | `{user: User}` | your request was accepted |
| `presence` | `{userId, online, status}` | a friend connected/disconnected or changed status (invisible users appear offline) |
| `gift.received` | GiftTransfer | a friend sent you a gift |
| `call.incoming` | Call | someone started a call in a conversation you belong to |
| `call.updated` | Call | someone joined, left, declined or (un)muted |
| `call.ended` | `{callId, conversationId, reason}` | reason: ended, missed, declined, cancelled |
| `pong` | - | reply to ping |

## Client -> server frames
| type | fields | effect |
|---|---|---|
| `auth` | `token` | must be first |
| `typing` | `conversationId` | relayed to other members if you are a member; rate it at most every 3 s |
| `ping` | - | server answers `pong` |

Frames over 4 KB close the connection (1009).

## Call audio: `/voice`
First frame (text): `{"type":"auth","token":"<access token>","callId":N}`; you must have joined the call. Server answers `{"type":"ready"}`.
Client -> server binary: `[seq: uint16 BE][Opus packet, 20 ms, 48 kHz mono, <= 1275 bytes]`, at most 100 packets/s.
Server -> client binary: `[sender user id: int64 BE][seq: uint16 BE][Opus packet]`. Muted senders are dropped. Slow receivers lose packets rather than queueing delay.

## Reconnection (client)
Exponential backoff with jitter: 1 s, 2 s, 4 s ... capped at 64 s. Refresh the access token before reconnecting;
on a 401 from refresh, sign out and ask the user to sign in again.

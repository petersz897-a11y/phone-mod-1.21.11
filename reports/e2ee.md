# End-to-end encryption

Direct messages, group messages, call audio and video signalling are end-to-end encrypted between CraftPhone clients.
The server delivers ciphertext and public keys and cannot read either. Branch `stream-e2ee`, migration V5.

## What is protected, and what is not

| | Protected from the server | How |
|---|---|---|
| Text of new messages and edits, direct and group | yes | MLS (RFC 9420) |
| Call audio over CraftPhone's relay | yes | SFrame (RFC 9605), keys from the MLS exporter |
| Video | yes | WebRTC mesh (DTLS-SRTP); its fingerprints are sealed and signed with keys from the chat's MLS group |
| Call audio in a Simple Voice Chat group | **no** | goes over the Minecraft server; the call screen says "Sound is not end-to-end encrypted (Simple Voice Chat)" |
| Messages from before the encryption | **no** | stay readable in the database, marked "Not encrypted" in the chat |
| Who, when, how long, how often, message sizes, members, devices, calls, read state, which message is a reply/edit/delete | **no** | metadata the server needs or can observe |
| Gift messages, profile, status, group names, reports | **no** | outside this work |

On the device: keys and readable history are in AES-256-GCM files under `config/craftphone/e2ee/`; the file key is random and
only in the operating system's credential store. Someone who copies the game folder gets nothing. Someone who runs programs as
the same operating system user gets everything, as with any desktop messenger.

## Design

**Library.** Bouncy Castle `bcprov`/`bcmls` 1.87 (MIT-style licence, text in `licenses/bouncycastle.txt`), pinned, bundled
through Loom `include`. Suite `MLS_128_DHKEMX25519_AES128GCM_SHA256_Ed25519`. No own algorithm.
libsignal-client was not used: it is AGPL-3.0 and would impose that licence on the mod.

**Devices.** Each signed-in game folder is one MLS leaf: an Ed25519 signature key whose credential is user id + device id. It
keeps 10-20 one-time key packages on the server and one last-resort package for when they run out.

**Groups.** One MLS group per conversation. Clients make it equal to the list of the members' signed-in devices: adding,
removing and signing out all cause a commit, so the keys change. `E2ee` is the engine; everything runs on its one thread.
- *New members* cannot read what came before. *Removed members and signed-out devices* cannot read what comes after.
  The server refuses messages while a departed device is still in the group, and tells the others at once (`e2ee.changed`).
- *Simultaneous changes*: the server accepts one commit per epoch (compare-and-set under the conversation's row lock). The
  loser follows the winner and tries again. Our own commit is saved before it is sent, so a lost reply or a crash is no problem.
- *A device that cannot follow* (damaged file, server restored from a backup) starts a new group ("generation").

**Server** (`e2ee/E2eeService`, `V5__e2ee.sql`): public packages handed out once, an ordered log of opaque entries, the group
roster. A plain-text message in an encrypted chat gets `409 encryption_required`. The client has no plain-text path at all:
without encryption it does not send and says why. Works with several replicas because all rules are database transactions.

**Trust.** The first keys seen of a contact are trusted. The safety number (60 digits, built like Signal's) covers all devices
of both people in the chat; both compare it and press "The numbers match". From then on only those keys count:
- another key of an *unverified* contact: warning in the chat and call; writing goes on;
- another key of a *verified* contact: messages, call audio and video signals stop until the user looks;
- another device on *your own* account: always shown, with "That is me" / "Sign it out";
- a message sent with a key you have not accepted is marked "New safety number";
- everyone who has the keys must be on the member list the phone shows. Whoever is not, or came later, or left and came back, is
  pointed out ("Someone was added"). If somebody in the chat was ever verified, everything stops until the user has looked.
  This includes ordinary additions to a group: every member is asked once per new person, also the one who added them.

**Calls.** One SFrame key per sender and epoch, derived from the MLS exporter with the call id. The key id carries 40 random
bits, the sender's leaf and the epoch; the nonce is a counter. A restart takes a new random key id, so a nonce is not used
twice. After a reconnect the key id is new as well, and the counter goes on. Receivers have a replay window. Position and sender
are authenticated. Without keys nothing is sent and nothing is played. The chat of a call cannot change under it, and only the
user's click opens the microphone or the camera. While it rings, the phone says whether the caller is verified in that very chat.

**Recording.** Unchanged from main: recording during a call needs everybody's consent and stops when somebody withdraws it, a
call starts or the connection to the backend drops. The consent goes through the server and is not encrypted.

**Upgrade.** V5 only adds tables and one column. Old messages stay as they are and are marked "Not encrypted". Editing one in a
chat that is encrypted by now stores the new text encrypted and removes the plain one.

**Server features that needed the text.** The server has no message search, so nothing was lost there. Previews, quotes and
notifications are filled in on the client. The 4000 character limit is checked by the client; the server limits ciphertext size.
Reports still arrive, but moderators cannot read an encrypted message, and the phone says so.

## Changes to the suggested design
- Encrypted messages are not in `messages.body`: the ciphertext lives in the ordered log, because it must be read in the same
  order as the key changes.
- Readable history is kept (encrypted) on the device: an MLS message can be opened only once.
- Video signals are sealed and signed instead of only authenticated, so the server does not learn fingerprints or addresses.

## Review
The reviewer was a separate security agent that read the code in four rounds; it ran nothing itself. This is not a professional
audit. All serious findings assume a hostile server.

| Round | Code | Result |
|---|---|---|
| 1 | `396c9db` | Blocked: 10 findings, one critical (forged messages and a silent listener without any mark), six high |
| 2 | `5899809` | 8 fixed, 2 partly. New: one high (a hidden *member* instead of a hidden device) |
| 3 | `3eaa632` | High and critical findings closed. Four medium gaps in the new member check and the ringing screen |
| 4 | `f8977d1` | **Approved**: no critical or high finding open, the four medium ones fixed |

Changed after round 4 and not reviewed: the merge of main, the wrapping of the caller line, clearing an old error when a call rings, and test code.

The attacks on the encryption engine are reproduced in `HostileServerTest` (19 tests), those on calls in `LiveCallCheck`. In round 1,
11 of 12 attack tests failed on the old code (the twelfth was itself wrong at first). For the last five fixes, each was taken
out on purpose and a test failed every time.

**Still open**

| Severity | What |
|---|---|
| low to medium | If somebody leaves a chat and a hostile server brings them back before the phone has loaded the member list again, there is no warning. |
| low to medium | "Caller verified" is about the account, not the name. A hostile server can show a verified contact under another contact's name, in the chat with that verified contact. |
| low | Key changes stay in the server's log for good. An account can cause 60 a minute and 600 an hour; there is no limit in bytes. |
| low | Whoever is named in the very first member list of a group is trusted without a warning (trust on first use). |
| low | While somebody is being removed, "Someone was added" can show for a moment. |
| low | Two suspected points were judged impractical, not tested: reuse of a handshake key when the server forces retries (only the 4-byte MLS reuse guard protects then), and replay of video signals within one epoch. |

## Test results
On commit `98382b5` (main `90acb4a` with the in-phone browser merged in), Windows 11, 23 December 2026:

| Run | Result |
|---|---|
| Backend unit and integration tests | 50 run, 0 skipped, 0 failed. 16 are about encryption: 7 on H2, the same 7 on PostgreSQL 17, 2 for the upgrade |
| Client unit tests | 191 run, 1 skipped, 0 failed. 65 are about encryption, 19 of them a hostile server |
| Full game test, two clients, `-PnoWebcam` | 462 checks passed, 7 min 22 s; real webcams reported as not verified, on purpose |
| Two clients with Simple Voice Chat | 213 checks passed. In a voice chat group the call screen says the sound is not end-to-end encrypted |
| `restart-test.sh`, backend killed during a call | 424 checks passed. Same call, encrypted again, new random key id |
| Upgrade, real V4 and V5 backend jars, H2 | 8 of 8 checks passed (run before the last merge; the backend code has not changed since) |

- **What the server saw** (full run): no message text and no key in its traffic, database, log or in A's game folder. Every audio
  packet it relayed had an SFrame header, and the test tone could not be heard in any of them. The only exceptions were the 10 plain packets that
  the test plants on purpose; they were found, and the phone refused them.
- **Nonces:** no key id was used on two connections and no pair of key id and counter came twice (full and restart run).
- **Restart:** the sound was back about 8 seconds after the backend was ready, in three runs. The clients retry at growing intervals.
- **Recording consent with encryption on:** a call starting stops a running recording; recording in a call asks first; "declined" means no
  recording; withdrawn consent stops it.
- **Upgrade:** one migration, sessions stay valid, all 43 messages read back the same and are marked as not encrypted, unread counts,
  replies, edits and deletions unchanged. The old chat then becomes encrypted and refuses plain text.

Two test problems came up on the way. The tone search once raised a false alarm: it read one public key id byte as the start of an Opus packet.
The same recording with its encrypted bytes replaced by random ones gave the same alarm in 60 of 60 simulations. The check now demands an
SFrame header on every packet and searches the encrypted part: no false alarm in 200 random recordings, and four deliberate leaks are all
caught, also one plain packet in 200. The folder scan once missed a file
that the phone was renaming; it now reads the renamed file.

The in-phone browser's own checks (`-PbrowserTest`) were not run here, because they download Chromium.

Run them: `gradlew test` in `backend` and `client-mod`; `client-mod/e2ee-test.sh <empty work dir> [-PnoWebcam] [-PskipVideo]
[-PgametestOnly=live] [-PwithSvc]` after `gradlew bootJar` in `backend`. It puts a recorder between two real Minecraft clients
and the backend, then searches the recording, database, server log and A's game folder for about 200 patterns: the message texts and
the real keys in several encodings. Every search also has to find a text that really is there.

## Limits
**Security**
- Trust on first use: before two people compare numbers, a hostile server can sit in between from the start. It can also invent
  a contact with a familiar name. The status says "verified" only when everybody in the chat was compared.
- The server can hold back, delay or reorder messages, and can make a client start a chat over. The old copy is kept and the user told.
- Group members cannot fake each other's messages or video signals, but a modified client could fake another member's *audio*
  frames: all members can derive every sender's key (SFrame without signatures).
- Audio recorded by the server could be replayed to someone who restarts the game within the same call and the same epoch.
  Old video signals can be replayed too; that can disturb a connection, not open one to somebody else.
- When one-time packages run out the last-resort package is reused, which weakens forward secrecy for that one invitation. Any
  member of a shared chat can use packages up (60 requests a minute).
- Bouncy Castle's MLS is young: no independent audit that we know of, and 25 TODO marks in its source. It accepted a
  group with a forged member, so `MlsGroup` checks every leaf itself. It cannot save its state, so `MlsState` reads private
  fields by reflection: **do not raise the version without running the tests.**
- Encrypted history and keys stay on the device after signing out; there is no button to remove them.
- Everyone in a chat can copy, photograph or record it. Recording Studio videos are normal, readable files.

**Everyday use**
- A new phone or game folder has no old messages. Neither does a device for the time it was signed out.
- A device whose sign-in expired (30 days unused) is removed and starts reading again only from its next sign-in.
- CraftPhone versions before this one can neither read nor write new messages in an encrypted chat.
- Without a working credential store (for example Linux without `secret-tool`) or with an old server, sending messages and
  starting calls is off, with the reason on screen. There is no fallback to unprotected keys.
- Until every member has opened this version once, those who have not are listed as "No encryption keys yet: can't read along".
- `shortcut:` a chat's file is rewritten for every message; split it when histories reach tens of thousands of messages.

**Not verified**
- Only Windows' credential store was used in the live tests. macOS and Linux go through the existing `CredentialStore` code.
- Real webcams were not opened; video ran with a generated picture.
- A packaged jar in a normal launcher, with the bundled libraries loaded by Fabric, was not started.

## Lines to change in the shared docs
**SECURITY.md**
- "Known gaps", replace "- Messages are encrypted in transit (with TLS) and stored in plain text on the server. **Not end-to-end
  encrypted.** Database backups must be encrypted." with: "- Messages from before the encryption and the metadata of all messages are stored in
  plain text on the server; database backups must be encrypted. New messages and calls are end-to-end encrypted, with the limits in
  `reports/e2ee.md` (trust on first use, metadata, young MLS library without an audit)."
- "What is protected", add: "- **Messages and calls**: end-to-end encrypted with MLS (RFC 9420, Bouncy Castle) and SFrame (RFC 9605).
  The server stores public keys and ciphertext, and refuses plain text in encrypted chats. Safety numbers show whether somebody sits in
  between. Not covered: metadata, older messages, call audio in a Simple Voice Chat group."
- "**Local data**", add: "Encryption keys and message history in `config/craftphone/e2ee/` are AES-256-GCM encrypted; the key is only
  in the operating system's credential store."
- "**Calls**", replace "nothing is recorded or stored" with "nothing is recorded or stored by the server, which relays encrypted audio it cannot decode".

**KNOWN_ISSUES.md** line 12, replace with: "- Calls are relayed through your CraftPhone server (not peer-to-peer). The audio is end-to-end
encrypted, except in a Simple Voice Chat group; the call screen says which. The server sees who calls whom and when."
Add: "- A new phone has no old messages. Older CraftPhone versions can neither read nor write new messages in encrypted chats. Without a system credential store, messages and calls are off."

**reports/video-calls.md** line 108, replace "Not end-to-end encrypted through TURN in the sense of SFrame (TURN only relays SRTP, which it cannot decrypt)." with:
"End-to-end encrypted: the fingerprints are sealed and signed with the chat's MLS keys, and TURN only relays SRTP, which it cannot decrypt."

**TESTING.md**, add a row: "End-to-end encryption, two clients through a recorder | `cd backend; gradlew bootJar`, then `cd client-mod; ./e2ee-test.sh <empty dir> -PnoWebcam` |
all checks pass", and the options `-PgametestOnly=live` (skips the offline checks) and `-PnoWebcam` (generated picture instead of a camera).

**ARCHITECTURE.md**, client: "- `e2ee/`: `E2ee` (engine for one device, own thread), `MlsGroup`/`MlsKeys`/`MlsState` (Bouncy Castle MLS), `CallCrypto`/`SFrame`/`CallKeys` (audio and signals),
`SecretFiles` (encrypted files), `SafetyNumber`." Backend: "- `e2ee/`: key packages, ordered log, one commit per epoch."

**CHANGELOG.md**, next version: "- End-to-end encryption for messages, calls and video, with safety numbers. Migration V5. Older clients can neither read nor write in encrypted chats."

## For whoever integrates this
- `messages.body` is empty for encrypted messages (`encrypted = TRUE`). Any new server feature that reads message text will see nothing.
- The hidden-while-recording option of Recording Studio hides message texts but not the quoted line above a reply. That comes from main and was not changed here.

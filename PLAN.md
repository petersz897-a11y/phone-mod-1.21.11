# Plan: finishing 1.0.0 (branch `phoneos-finish`)

## Decision first: what "the addon" is
The brief describes an addon that depends on a CraftPhone mod. This repository has no such addon: it *is* the phone mod
(`client-mod`), with its server (`backend`) and the optional Paper plugin (`server-plugin`). The mod is what gets renamed.
The brief also says that CraftPhone's own ids must not change and that existing worlds and configs must keep loading, so:

- **Renamed to PhoneOS:** everything a player or server owner reads: mod and plugin name, jar names, texts in the phone,
  key names, item names, commands (the old ones keep working), guides, icon.
- **Kept as `craftphone`:** the mod id, Java packages, asset namespace, network channels, config folder, encryption labels,
  environment variables and the server's address paths. Servers that require the mod check its id, older versions
  talk over these channels, and saved messages are encrypted under these names.

## Unfinished work
- [x] Server fixes with tests
- [x] Mod network fixes, texts that wait while offline
- [x] Voice directly between players (WebRTC), server as fallback
- [ ] Two-game test of that, with the server killed in the middle
- [ ] Minigames: chess (computer or friend), tic-tac-toe, 2048
- [ ] Look: light and dark, every GUI scale
- [ ] Free VPS setup: TLS, TURN, systemd, Docker Compose, Oracle steps
- [ ] Release workflow, version 1.0.0, release notes, install guide

## Afterwards
- [ ] Review of the whole project, fix what turns up
- [ ] Own improvements, one commit each
- [ ] Rename to PhoneOS
- [ ] Icon: 512, 128, 64 pixels
- [ ] Full tests, the packaged jar starts
- [ ] REPORT.md

Not part of this: publishing. Nothing is pushed from this computer.

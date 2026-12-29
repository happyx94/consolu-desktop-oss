# Consolu for Windows

An SSH client for Windows from Lu Labs: tabs and split panes, SFTP, port forwarding, jump hosts and Cloudflare Access,
in English and Traditional Chinese. Built with Kotlin and Compose for Desktop.

## Features

- **Terminal**: tabs, split panes, themes, cursor styles, find, log to file, type into several tabs at once.
- **Connections**: Direct, jump host chains (up to 5 hops, each with its own host key check), and Cloudflare Access
  over WebSocket without `cloudflared` (browser sign-in or a service token). A host can have several routes, picked by
  network.
- **Files**: SFTP browser with resumable uploads and downloads, a built-in editor, and "follow the terminal's folder".
- **Forwarding**: local (`-L`) and SOCKS (`-D`) forwards.
- **Keys**: generate or import keys, install one on a host, use an SSH agent; keys are kept in a vault protected by
  Windows DPAPI.
- **Import**: hosts from `~/.ssh/config` (including `ProxyJump` and `Include`) and backups from Consolu for Android.
- Auto-reconnect, host colours, custom shortcuts, a command palette and network discovery (LAN and Tailscale).

## Download

Get the MSI installer or the portable zip from [Releases](https://github.com/happyx94/consolu-desktop-oss/releases).
Every release file is built by GitHub Actions from this repository (`.github/workflows/ci.yml`); `SHA256SUMS.txt` lists
their checksums. Current builds are not code-signed yet, so Windows SmartScreen may warn on first install
(**More info → Run anyway**). See [Code signing policy](#code-signing-policy).

To uninstall, use **Settings → Apps → Installed apps → Consolu → Uninstall** (the MSI installs per user, no admin
needed). The portable build is removed by deleting its folder. Your hosts, keys and settings stay in
`%APPDATA%\Lu Labs\Consolu` (logs in `%LOCALAPPDATA%\Lu Labs\Consolu\logs`) until you delete those folders.

## Layout

- `shared/`: the pure-JVM core shared with the Android app (SSH, SFTP, Cloudflare Access, routes, keys, forwards,
  editor engine, stores, vault format, backup import).
- `desktop/`: the Windows app (UI, terminal, DPAPI vault, packaging).
- `tools/`: packaging helpers (see below).
- `docs/TESTBED.md`: the optional SSH test bed for integration tests.

## Build

Needs JDK 17.

```
./gradlew :shared:test :desktop:test   # unit tests (any OS)
./gradlew :desktop:run                 # run the app
./gradlew :desktop:packageMsi          # MSI installer (Windows only)
```

`packageMsi` uses jpackage and WiX (the Compose plugin downloads WiX). jpackage on Windows reads its argument file with
the ANSI code page, which garbles the "©" in the launcher's copyright; the build repairs it right after the app image
is made with `tools/winpkg/fix_exe_text.py`, which needs Python 3 and `pefile` (`pip install pefile`). Without them the
build still works and prints a warning.

`tools/build-windows-local.sh` builds a new MSI on Linux by patching the previous release's MSI, for releases that change
only Consolu's own code.

CI (`.github/workflows/ci.yml`) runs the unit tests and builds the MSI on a Windows runner; a `v*` tag also publishes
the GitHub Release.

## Tests

Unit tests need nothing else. Tests that talk to a real SSH server skip themselves unless the test bed in
[docs/TESTBED.md](docs/TESTBED.md) is set up.

## Release notes

See [RELEASE_NOTES.md](RELEASE_NOTES.md).

## Code signing policy

Windows releases are being set up for free code signing through the SignPath Foundation open source program. Once
that is approved, signed releases will carry this line: Free code signing provided by
[SignPath.io](https://about.signpath.io), certificate by [SignPath Foundation](https://signpath.org).

- Only files built by GitHub Actions from this repository's source are signed. Nothing built on a personal machine is
  ever submitted for signing, and no third-party binaries are signed with this project's certificate.
- Signing runs only for release tags (`v*`), and every signing request needs a manual approval before it is signed.
- Team roles:
  - Committers and reviewers: [@happyx94](https://github.com/happyx94) (maintainer). Pull requests from anyone
    without commit access are reviewed by the maintainer before they are merged.
  - Approvers: [@happyx94](https://github.com/happyx94).
- Everyone with one of these roles uses multi-factor authentication on GitHub and SignPath.

## Privacy

This program will not transfer any information to other networked systems unless specifically requested by the user
or the person installing or operating it.

In practice: Consolu connects only to the hosts you add and the routes you choose. Cloudflare Access sign-in talks to
Cloudflare only for hosts you set up that way. "Find hosts on my network" looks for SSH servers on your own local
network and tailnet and keeps the results on your PC; turn it off in Settings. There is no telemetry, no analytics and
no update check.

## License

Apache License 2.0, see [LICENSE](LICENSE). Third-party components keep their own licenses; see [NOTICE](NOTICE).

---

Consolu by Lu Labs, maintained by [@happyx94](https://github.com/happyx94).

# SSH test bed

Most tests are plain unit tests and run anywhere (`./gradlew :shared:test :desktop:test`). A smaller set talks to a
real SSH server and skips itself unless the test bed below is present. Nothing about the bed is stored in this
repository: hosts, fingerprints and credentials come from the environment and a local secrets folder.

## What the bed is

- **sshd** on `127.0.0.1:2222`, user `consolu` (key and password login). Sample files live under
  `/home/consolu/samples/0.2` (a 100 MiB `100mb.bin` among them) and `/home/consolu/ws-fixtures`.
- **Hop**: a second sshd reachable only from the bed's Docker network as `consolu-testbed-hop`, with the users
  `hopper` (key), `hoppw` (password), `hopfish` (fish shell) and `hopzsh` (zsh).
- **Echo**: `consolu-testbed-echo` on the same network, a TCP echo on 7777 and a small HTTP server on 8080, used by the
  port-forwarding tests.
- **Cloudflare Access route** (optional): the bed's sshd published through a Cloudflare Tunnel behind an Access
  application that accepts a service token.

## Secrets folder

`CONSOLU_TESTBED_SECRETS` (default `~/consolu-testbed/secrets`) holds throwaway test credentials. The tests read them by
path and never print, log or copy them.

| File | Used for |
| --- | --- |
| `id_ed25519`, `id_rsa4096`, `id_ecdsa256` | client keys for `consolu` |
| `id_ed25519_hop` | client key for the hop users |
| `consolupw.pass` | password for `consolu` |
| `cf_service_token.json` | `{"client_id": "...", "client_secret": "..."}` for the Access route |

## Environment

| Variable | Meaning |
| --- | --- |
| `CONSOLU_TESTBED_SECRETS` | the secrets folder above |
| `CONSOLU_IT_CF_HOST` | hostname of the Access route (default `ssh-test.example.com`, which does not resolve) |
| `CONSOLU_IT_BED_FPS` | the bed's host-key fingerprints, comma-separated, in the order ED25519, ECDSA-256, RSA-3072 |
| `CONSOLU_IT_HOP_FPS` | the hop's host-key fingerprints, comma-separated (ED25519, ECDSA-256) |
| `CONSOLU_IT_CLIENT_FPS` | fingerprints of `id_ed25519`, `id_rsa4096`, `id_ecdsa256`, comma-separated, in that order |
| `CONSOLU_E2E=1` | turns on the desktop end-to-end tests (`desktop/src/test/.../e2e`) |
| `CONSOLU_IT_DOCKER_LOGS=1` | lets a few tests read the bed container's logs |

Fingerprints use OpenSSH's `SHA256:` form (`ssh-keygen -lf`). Host keys are pinned: a test that sees any other key
fails instead of trusting it.

## Running

```
./gradlew :shared:integrationTest     # bed JUnit tests, forwarding, net and Access checks
CONSOLU_E2E=1 ./gradlew :desktop:test # adds the desktop end-to-end tests
```

The screenshot harnesses registered in `desktop/build.gradle.kts` (`c100aShots`, `sweepShots`, ...) need a display
(Xvfb on Linux) and most of them the bed as well. They are not part of `test`.

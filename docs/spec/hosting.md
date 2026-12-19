# Hosting

Where the server and the website run, how a release reaches them, where the copies of the state are, and what it costs (D-130, D-131, D-144). The server itself is in [server.md](server.md). One box, Docker Compose, Caddy for TLS, images built by GitHub Actions and pulled by a systemd timer, so a merge to `main` becomes a running server with nobody logging in.

## The box

An Oracle Cloud **Always Free** `VM.Standard.A1.Flex` (Arm) instance, Ubuntu 24.04 aarch64, in the tenancy's home region: the whole A1 allowance, 2 OCPUs and 12 GB, as one instance (it was 4 and 24 until June 2026, when Oracle halved it). With it come 200 GB of block storage and 10 TB a month outbound.

- **Idle reclamation.** Oracle's rule: an instance is idle if, over 7 days, its CPU at the 95th percentile, its network and (A1 only) its memory are each under 20%, all three together. This server idles, so it's at risk of being stopped, with about a week's emailed notice by Oracle's past practice. What stands against it: the account is on Pay As You Go (the owner's word, 21 Nov 2026), under which Always Free resources stay free, and which Oracle's 2023 notice said stops idle instances being stopped, though today's docs don't repeat that; and the heartbeat (§Monitoring), so a stopped box is noticed within a quarter of an hour. Memory held above 20% by the JVM's heap would game the rule, and isn't done. Recovery depends on which copies were active and how recently they succeeded.
- **"Out of host capacity"** on creating an A1 instance is common: another availability domain, or wait and try again, which can take days.
- A free-only account has no Oracle support, and one left idle 30 days can be deemed abandoned; the server's own activity keeps it from that.

## What runs on it

`deploy/`, three containers under Docker Compose at `/opt/decrastination` on the box, beside `.env` (mode 0600), `litestream.yml` and `data/`:

- `server`: `deploy/server.Dockerfile`, a JRE and the fat JAR, as uid 1000, `-Xmx1g` with the serial collector, leaving at once if it runs out of memory, limited to 1.5 GB (the other two to 128 MB each); 175 MB in use on the box with the real stores, measured 1 Nov 2026. The base image is published for arm64 and amd64 and a JAR is the same on both, so the image is made for both with nothing compiled under emulation.
- `web`: `deploy/web.Dockerfile`, Caddy, the built pages and `deploy/Caddyfile`: TLS, the static files, `/api` to the server, HSTS and the content security policy. Everything but the event stream is compressed (zstd, gzip), so a pull of whole stores is a fraction of their size, and each event arrives as it's sent. The built files under `/assets/` are kept a year by a browser, and the page itself is asked for again each time, so a deploy shows at once. In its logs Caddy removes request and response headers and the query fields `name`, `code` and `state`. Both of Caddy's loggers go through one filter, as a request that fails is written by the default one. Caddy gets and renews its certificate by itself. Ports 80 and 443 (and 443 UDP, for HTTP/3) are open in the VCN's security list and in the instance's iptables, both: Oracle's Ubuntu images refuse everything but SSH till the second is done, which `bootstrap.sh` does.
- `litestream`: `deploy/litestream.yml` streams the database to a private R2 bucket (§Litestream), a sidecar on the server's volume, so SQLite's locks hold between them. Its metrics are on the compose network alone (`addr: ":9090"`, no port published): the server reads its count of uploads with each heartbeat (`StreamWatch`, `LITESTREAM_METRICS`), and checks the host's report of whether Litestream is running. The count and last proven increase survive a server restart in SQLite. An initial or lower count sets a baseline. A stalled stream needs a subsequent increase to prove progress. Tried on Litestream 0.5.17 on a PC: with its bucket taken away, the count stood still and no count of errors came.

Each service gets only the secrets it uses (`deploy/compose.yaml`), all of them in `.env`, listed with no secret's value in `deploy/env.production.example`; nothing in `.env` is ever in the repository. The images are public on GHCR and hold no secret.

**DNS.** `decrastination.thomaswhite.me` is an A record to the instance's public address, at the domain's registrar. The site isn't on GitHub Pages, as the rest of the domain is.

## Releasing

CI builds both images on every PR. On `main` it publishes the server under a commit tag, then the website. The website image carries the server digest in `io.decrastination.server`. Only this last publication advances `pair-latest` and `pair-<version>` in the website package. A manual branch build publishes `pair-branch-<name>`, with slashes replaced by hyphens. Use `IMAGE_TAG=latest`, the version or `branch-<name>` in `.env`. The old independent tags stay where they are.

`decrastination-update.timer` checks every three minutes. A `.hold` beside `compose.yaml` holds deployments. `release.sh` pulls both images by [immutable digest](https://docs.docker.com/reference/cli/docker/image/pull/#pull-an-image-by-digest-immutable-identifier) and checks their revision and version labels. For a numbered release the version must also match `IMAGE_TAG`. A tag cannot select a release older than the one in `compose.override.yaml`. An intentional downgrade requires `pair.pin`. A disposable pair runs on an internal Docker network, without host mounts, published ports or production settings. Python 3 checks the version and protocol through Caddy, loads the site and its JavaScript and asks for the Work view with a test session. A failed check leaves the running pair alone.

The checked digests go into [Compose's override](https://docs.docker.com/compose/how-tos/multiple-compose-files/merge/) by one rename. Keep `compose.override.yaml` with `compose.yaml`. The updater stops public traffic only for the handover, so only one server writes the database. It checks the real server image and version before bringing the website up and checks its image too. After a local image prune, the updater can fetch the selected images again without replacing the previous rollback pair. An interrupted handover leaves `.deploying` in place. Each timer run reports a failure until the marker is cleared. Check the containers, database compatibility and selected pair before releasing that hold. Never start the website against an unchecked server.

**First installation on an existing box**

1. Set `.hold` and wait for any update holding `.update.lock` to finish. Preserve the current deployment files and record the known-good version and both image digests privately. Inspect the image IDs and `RepoDigests` only. Never log container environments.
2. Install the new `compose.yaml`, `release.sh`, `pair_probe.py` and executable `decrastination-update.sh` together under `/opt/decrastination`. Keep `.env`, `data/` and the Caddy volumes unchanged. The bootstrap script installs Python 3. On an existing box use `sudo apt-get install python3` if needed. Keep any unrelated override separately and resolve it before proceeding. Update the systemd copy of `decrastination-update.service` too. Its fifteen-minute timeout allows time for both pulls, preview and changeover. Install the replication script and units below before releasing the hold.
3. With a legacy version pin, create a one-line `pair.pin` containing `<version> sha256:<server digest> sha256:<web digest>` and a trailing newline. Use the recorded compatible pair only. Set `IMAGE_TAG` to that version. This explicit pin bypasses the new revision labels and still runs the disposable checks. A missing pair tag never falls back to moving images.
4. Publish the paired workflow. Wait for both image builds before selecting the new pair. Archive the legacy pin privately and set the wanted `IMAGE_TAG`. Release `.hold`, run `sudo systemctl start decrastination-update.service` and verify both image IDs, the version, sync and a representative page. Host file changes still require a separate installation.

A release that raises a store's version or the protocol's is installed on the phone before its merge deploys the server (D-138).

## Litestream

Litestream 0.5.18, pinned, a snapshot a day kept 14 days (D-154), its path in the bucket `db-2`. The nightly file in B2 is the long term (§The copies). The switch requests a change. Settings shows that request, the last fresh observation of the container and the age of the last confirmed upload ([server.md](server.md) §The switches).

**Enforcement.** `decrastination-replication.timer` runs at boot and about every minute. Its script checks `data/r2-off` independently of deployment holds, image pulls and the server's sleep switch. A missing database or `data/.recovering` prevents a start. A restored database starts with R2 off. Only the timer starts the replication service under its Compose profile. Docker's restart policy for Litestream is `no`. The script checks the container after each request and atomically publishes `data/r2-state`. A failed check leaves a failing service for inspection and the timer retries. Until a stop is confirmed, uploads and charges may continue.

**Existing boxes.** Install the new Compose file and updater together under a hold, as above. Copy `decrastination-replication.sh` to `/opt/decrastination/` with mode 0755 and its `.service` and `.timer` to `/etc/systemd/system/` with mode 0644. Run `sudo systemctl daemon-reload`, `sudo systemctl enable --now decrastination-replication.timer` and `sudo systemctl start decrastination-replication.service`. Verify the observed state against the request before releasing the hold. An existing, running container must pick up the new restart policy. Check it with `docker inspect --format '{{.HostConfig.RestartPolicy.Name}}' "$(docker compose --profile replication ps -q litestream)"` when enabled. If disabled, verify there is no running container. Leave the timer enabled through a rollback. Test the decisions locally with `bash deploy/test-replication.sh` and `bash deploy/test-recovery.sh`.

**Its requests.** Each of Litestream's timers is a request to R2, and most are Class A (PUT and LIST; DELETE is free), of which R2 gives a million a month free. On Litestream's defaults that was passed in November 2026, and the rest billed. What did it, read in 0.5.18's source and counted in the bucket on 11 Nov 2026:

- A LIST reads a whole level. The S3 client lists by prefix alone and skips what it doesn't want on its own side (`s3/replica_client.go`, `newFileIterator`), so each listing is a request for each 1,000 files in the level.
- L1 to L3 keep every file till it's behind the oldest snapshot kept (`Store.EnforceSnapshotRetention`). With a write each minute (the heartbeat's) and L1 compacted every 30 s, L1 gained about 2,600 files a day.
- L0's retention check lists all of L1, then L0, every 15 s whether anything's changed or not (`Compactor.EnforceL0Retention`): about 150,000 requests a day ten days in, and growing. Litestream's metrics count its PUTs and DELETEs, never its LISTs, so the count it gave was far short of the bill.

So `deploy/litestream.yml` sets each timer itself. A day, with L1 holding its 14 days (96 files a day, 1,344 in all, two requests a listing):

| Setting | Default | Set | Class A a day |
|---|---|---|---|
| `sync-interval` (the replica's) | 1s | 1m | up to 1,440 PUTs |
| `l0-retention-check-interval` | 15s | 10m | 144 checks, 432 LISTs |
| `levels` (L1, L2, L3) | 30s, 5m, 1h | 15m, 1h, 6h | about 300: a PUT and a LIST of the level below each |
| `snapshot.interval` | 24h | 24h | a few |

About 2,200 a day, 66,000 a month, worked out from the code and the counts rather than measured: the real figure, by day and by kind, is read once a day and shown in Settings → Storage (§Monitoring). What it costs: a box that's lost loses up to its last minute of writes, not its last second, and a restore to a moment lands on a 15-minute boundary rather than a 30-second one. The phone holds its own copy either way.

**A fresh path.** Files under an old path go on being listed for as long as they'd be kept, so a change of the timers comes with a new path (`db-2` since November 2026). The new path starts empty, so Litestream's local state is reset first (`litestream reset`, with Litestream stopped): its next sync then uploads one fresh snapshot, where otherwise it would try every L0 file since the first, most of them long gone. `restore -timestamp` reaches back to the move and no further; the old path's files stay till an R2 lifecycle rule on that prefix expires them, and are restored from with a copy of the config naming the old path.

**R2's free tier**: 10 GB stored, a million Class A operations and ten million Class B a month, no egress charge. The history the database keeps is thinned to stay inside it (D-151), and the snapshots' 14 days are what the stored size turned on (D-154).

## The copies

The aim is three independent copies (D-144). Each can be stale or absent. Check the last successful write before relying on one.

1. **Litestream's stream to R2**, normally attempts a sync each minute while enabled. Network, host and bucket faults can leave a longer gap.
2. **The nightly file in Backblaze B2** (the `nightly` job, [server.md](server.md) §Jobs): needs a configured destination, a successful upload and an awake server applying commands. It writes a Backup-format file, as the phone writes ([storage-and-backups.md](storage-and-backups.md)), readable with no SQLite and no server, as the phone's Import and the website's take it. About 400 KB a file. The bucket's lifecycle rule hides a file 60 days after it's written and deletes it 60 days after that. Both numbers do work: a file named by its date is never replaced, so nothing else would ever hide it, and a key that can write can hide every file at once, so the second 60 is the time there is to notice.
3. **The phone**: shared stores as of the last successful sync, and the phone's own backup when configured.

**WhatsApp history** (`data/messages.db`, D-181, D-201). The phone can refill it from WhatsApp's own backup. Litestream copies the state database to R2. New WhatsApp jobs there hold only references. Needs you items there may contain a short source quotation. Nightly and reset files omit Needs you. All those copies can include deliberate quotations kept in chat. Existing snapshots may contain older queued prompts ([messages.md](messages.md)).

**Files** (`data/files/`, D-191): each kept a week, sent from your PC, your mail or your own device, so a new box starts with none ([server.md](server.md) §Files).

**Nightly checks.** B2 uploads default to enabled. Set `B2_ENDPOINT`, `B2_KEY_ID`, `B2_APPLICATION_KEY` and `B2_BUCKET` in the box's `.env`. Missing settings and rejected uploads both leave the night due. Correct the settings and recreate the server with the selected image. It retries a pending night on the next turn. A successful reset upload cannot clear the alert. With `HEARTBEAT_URL` configured, the server reports a missed window after an hour, even with R2 off. The check pauses in mirror mode and during sleep. An accepted write cannot prove continued retention. Keep the independent restore drill.

To deliberately disable B2, set `B2_ENABLED=false` and recreate the server. This also disables reset uploads and the nightly alert. If R2 is off too, neither service copies the server's changes off the box.

**What holds the nightly copies.** The configured uploader can write and delete files and change lifecycle rules. It cannot list or read the files. Object Lock is enabled, but the bucket has no default retention. The lifecycle rule schedules disposal and cannot prevent a key holder from removing backups earlier. Keep recovery access separate. A change to retention needs its own upload test, including the checksum requirements of the S3 endpoint.

## A new box, restoring, rolling back

**Installation.** From a copy of the whole `deploy/` directory, run `sudo ./bootstrap.sh` to install Docker, the firewall rules and the files in `/opt/decrastination`. Fill in `.env` there. A plain rerun updates an existing installation only. For a genuinely new installation use `sudo ./bootstrap.sh fresh`. Only this makes a missing master key. Keep it separately. Even on this path a replica found in R2 stays isolated.

**Recovery on a replacement box.** Leave the old deployment stopped, both timers disabled and its data intact. Stop the PC worker. Keep the installed APK, a fresh private copy of the phone's data including `sync.json` and `outbox.json`, and any newer database, WAL and credentials. Keep public traffic off the replacement. Use images with the recovery command and matching store versions. Leave any `.hold` in place until its reason is understood.

1. Install as above with an empty `data/` directory. Supply the **original** `MASTER_KEY`. Run `sudo ./bootstrap.sh recover`, optionally followed by an RFC 3339 timestamp for a point in the retained history. Both timers and the stack stop before Litestream restores. The file `data/.recovering` blocks ordinary starts and updates across reboots. Never start Compose or remove the flag by hand.
2. Read the flag. With `restoring`, retry `recover` on this box only when the marker is the sole entry in `data/`. Correct any bucket or credential mistake first. If any file or directory was created, preserve the whole folder and use an empty replacement. With `restored`, including when `fresh` finds a replica, supply the original key and take a separate copy before `sudo ./bootstrap.sh prepare`. It checks SQLite integrity, authenticates the encrypted credentials and sets mirror mode. A missing credential record or failed key check needs investigation. Never replace the key to get past it.
3. With `prepared` run `sudo ./bootstrap.sh reconcile` in the foreground. Its only listener is published on the box's loopback port 8090. Forward it over SSH (`-L 127.0.0.1:8090:127.0.0.1:8090`), then `adb reverse tcp:8090 tcp:8090`. On the paired phone use the debug command `sync-server` with `url` set to `http://127.0.0.1:8090` ([commands](storage-and-backups.md#commands-from-a-pc)). Don't unpair. The isolated server takes only a phone's seeds, photo uploads and switch. It reports its version. It refuses pulls and commands. There are no jobs, worker, website, outbound calls or replication.
4. Compare the newest edits on both copies before choosing the phone's as the seed. For every pending ID check the restored command record and the actual effects, including writes to other services. A missing record proves nothing. Preserve unmatched changes and stop on an uncertain outcome. A phone going back to mirroring can discard pending entries. Resolve them first and verify the outbox is empty. Account for any website edits absent from both copies. They cannot be recovered from this pair.
5. With the server confirmed in mirror mode, use `sync-mirror-again`, then `sync-send`. Check the stores, archive months, counts and last edits privately. Check for refused stores. Use `sync-switch` once they agree. Its full seed and answer are committed together. A lost switch reply can be requested again under the same ID, including after restarting `reconcile`. The following pull waits for normal service. Check that the phone has acknowledged the switch, that its revision matches and that no outbox entry remains. Confirming a clear also lets go of the recorded command text for that month. Check the commands first.
   A cleared month can be absent on the phone while SQLite holds an empty row. Compare the contents of such months because the hashes of two empty versions can differ. A nonempty month missing on the phone needs investigation. The server refuses to replace it with an automatic empty seed. **Only if the clear is proven** and both original copies are safe, stop reconciliation and run `sudo ./bootstrap.sh confirm-clear chat-archive-YYYY-MM.json` for that month. This clears the month and its history on the isolated working copy. Restart `reconcile` and repeat the comparison. If the month should survive, recover the missing messages before switching.
6. Restore the original HTTPS address with `sync-server`, remove the port forward (`adb reverse --remove tcp:8090`) and close the tunnel. Stop the foreground process. If disconnected, check for a surviving `decrastination-recovery` container. Reconcile any outstanding PC task with the worker and the actual effects before release. Never requeue a task from a snapshot. If the outcome is uncertain, stay isolated.
7. `sudo ./bootstrap.sh resume` checks the key and database again, the switch made in recovery, its revision, every store hash and readability, and that no explicit PC task is unresolved. Only then does it release the server, website and timers. Check both image versions, sync and a representative view before reopening traffic. Replication stays **off**. Check the independent copy and the intended R2 destination before switching it back on and verifying progress.

**Rolling back a release.** Set `.hold` first. Check both previous images can read the current data. Set `IMAGE_TAG` to the verified version and create `pair.pin` with both verified digests as above. Check `previous-pair.yaml` for the last selected pair. Release the hold and run the update service to repeat the checks. If compatibility is uncertain, preserve the state and repair forwards or use isolated recovery.

**Quarterly restore drill.** Restore an R2 point in time into an empty private folder. Keep replication, background jobs and public traffic off. Check SQLite integrity, the key against the sealed credentials, the newest edits and each store against the expected revision. Record any gap. Use the restricted recovery path above for the phone handover. Never start an ordinary commands server on a restored database for a test.

Separately, use a read-only key for the B2 bucket to retrieve a recent nightly file. Check its length and any supplied checksum. Import it into empty local stores with external calls disabled. Reopen the stores, check expected tasks and messages, and validate a fresh export. Check the file's own retention and legal hold independently of the bucket setting.

**Keep `MASTER_KEY` off the box as well.** A restored database's encrypted credentials can't be read without it.

## Secrets

| Secret | Where |
|---|---|
| Claude's key | `ANTHROPIC_API_KEY` in the box's `.env` (D-142) |
| Power Planner's and Gmail's sign-ins | the database's `credentials` table and `secrets.bin`, AES-256-GCM under `MASTER_KEY` from `.env`; entered on the website, never sent from the phone (D-143) |
| A phone's token | the phone's encrypted secrets; its hash in `devices` |
| GitHub's client id and secret, the allowed user id | `.env` |
| R2's keys (Litestream's), B2's key (the nightly file's), Cloudflare's analytics token | `.env`, each given to the one service that uses it |
| The Firebase project's service account | `FCM_SERVICE_ACCOUNT` in `.env`, the key file in base64 |
| Web Push's VAPID keys | `.env`, made by `docker compose run --rm server vapid-keys` |

A session is a random token held hashed, so there's no session secret.

## Monitoring

- **The heartbeat**: healthchecks.io (`HEARTBEAT_URL`), each minute from the server's jobs, in either mode ([server.md](server.md) §Jobs). A missed one means the box or the process is down, reclaimed included, or that it can't write to its database, or that a job has stuck, as it shares their loop; and it says it failed after 15 minutes without upload progress while R2 is enabled. A host report older than three minutes is unknown. A mismatch or unknown state lasting three minutes also fails the check, even when the request is off. An email to the owner after a quarter of an hour's silence (period 5 minutes, grace 10).
- **Storage**: what the box, R2 and B2 hold is read once a day and shown in Settings, with an alert at 80% and 95% of a free allowance (D-161). R2's figures come from Cloudflare's GraphQL analytics, with `CF_ANALYTICS_TOKEN`: a token that reads the account's analytics and can't read or write the bucket. With no token, Settings says R2 isn't read.
- **Logs** are JSON lines on stdout, `docker compose logs`, capped by Docker. No log line ever holds a store's content, a credential or a request header.
- There's no uptime check from outside, so Caddy failing alone goes unnoticed.

`private/tools/` has the box's helpers (its `README.md`): `box.py` to reach it, `box_health.sh`, `box_after_deploy.py`, `box_files.py` after a merge that touched `deploy/`.

## Security

- SSH by key only; `unattended-upgrades` on; Docker from Docker's repository; the containers run as non-root users; `.env` and `data/` are 0600 and 0700.
- Caddy: TLS only, HSTS for a year, `nosniff`, no referrer sent, no `Server` header; the content security policy keeps the pages to their own origin.
- Every `/api` route is behind the session or a device's token but `health`, `version`, `me`, sign-in and claiming a code; sign-in and claiming a code are rate-limited ([server.md](server.md) §Signing in).
- The database holds credentials only encrypted, and tokens only hashed. The R2 bucket is private, its keys scoped to it.
- The Firebase key is the console's default, of its `firebase-adminsdk` account, which holds Firebase's admin roles over the whole project: the server asks only for Cloud Messaging's scope, but a leaked key could ask for more. The project holds nothing but this app's registration; a key of an account with the Firebase Cloud Messaging API Admin role alone would narrow it. An ordinary change message carries only a revision. Read requests name the sources. Storage and spending alerts carry their text. The stores travel separately.
- The repository is public (D-79): the server's code, the compose file and the Caddyfile are world-readable, and nothing in them is a secret.

## Cost

Nothing a month but Claude's calls, the same calls as before under the same cap, while each free allowance holds: Oracle's Always Free instance, R2 (10 GB, a million Class A), B2 (10 GB), GHCR's public images, Let's Encrypt, one healthchecks.io check, Firebase Cloud Messaging. Paid once: R2's Class A requests past the million in November 2026 (§Litestream).

## What was read

The facts above about others' services were read from their own pages, and change: read them again before relying on one.

- Oracle Always Free (read 31 Oct 2026; the page updated 12 Jun 2026): the allowance, the reclamation rule, the capacity advice: https://docs.oracle.com/en-us/iaas/Content/FreeTier/freetier_topic-Always_Free_Resources.htm; its FAQ: https://www.oracle.com/cloud/free/faq/.
- Litestream's configuration and restore: https://litestream.io/reference/config/, https://litestream.io/reference/restore/, https://litestream.io/guides/s3-compatible/; its releases: https://github.com/benbjohnson/litestream/releases.
- R2's pricing and free tier (read 31 Oct 2026): https://developers.cloudflare.com/r2/pricing/.
- B2's keys, lifecycle rules and Object Lock (read 1 Nov 2026): https://www.backblaze.com/docs/cloud-storage-application-key-capabilities, https://www.backblaze.com/docs/cloud-storage-lifecycle-rules, https://www.backblaze.com/docs/cloud-storage-object-lock.
- Caddy's single-page-app pattern and its log filter: https://caddyserver.com/docs/caddyfile/patterns, https://caddyserver.com/docs/caddyfile/directives/log.
- Firebase Cloud Messaging's HTTP v1 send and installation ids (read 3 Nov 2026): https://firebase.google.com/docs/reference/fcm/rest/v1/projects.messages, https://firebase.google.com/docs/cloud-messaging/manage-tokens; a server's token from a service account: https://firebase.google.com/docs/cloud-messaging/auth-server.
- Web Push's library, `com.interaso:webpush`: https://github.com/interaso/webpush.

**Not verified**, and to be treated as unknown: that being on Pay As You Go stops reclamation today, or eases "out of host capacity" (community reports and a 2023 email only).

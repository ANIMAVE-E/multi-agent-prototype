# Workspace Server — project workspaces for the agents on one AWS VM

Zero-dependency Node service (only `http`/`fs`/`child_process`/`os`) that
gives the Multi Agent Leader/Employees a real place to work: files, shell,
git, and one port per **project**.

**Project-based, not Employee-based.** Nothing is pre-created per Employee.
When work is given, the Leader creates/opens a **project**; that creates the
project folder and, if Docker is available, one container for the project.
An Employee working inside a project can be scoped to
`employees/<employeeId>/` inside the project folder — that sub-directory is
created **on demand** by the first scoped request, so Employees only get
separate folders when the Leader wants collision isolation; otherwise they
share the project root. The Leader decides, per task.

## Exact VM steps (Ubuntu EC2)

1. Launch an Ubuntu 22.04/24.04 EC2 instance (2 vCPU / 4 GB is a sane start;
   size it to how many projects run at once). Note its public IP/DNS.
2. Security group inbound rules:
   - `22` (SSH) — **your IP only** (`<your-ip>/32`).
   - `8792` (workspace server) — **your IP only** if you call it from your
     phone/laptop browser directly. Never `0.0.0.0/0`: this API can run
     shell commands, the token is the only lock. If you put the HTTPS
     reverse proxy below in front, open `443` instead and keep `8792`
     closed to the internet (proxy talks to it on localhost).
   - Project ports (`18100` upwards) are bound to `127.0.0.1` on the VM by
     default, so they need no security-group rule. Only open that range if
     you deliberately set `WORKSPACE_PORT_BIND=0.0.0.0` to preview a
     project's app directly — again, your IP only.
3. SSH in and install:

   ```bash
   ssh -i your-key.pem ubuntu@<vm-public-ip>
   git clone https://github.com/ANIMAVE-E/multi-agent-prototype.git
   cd multi-agent-prototype/workspace-server
   sudo bash install.sh
   ```

   `install.sh` installs Node 22 (NodeSource), Docker and git, creates the
   `agents` user, creates `/opt/agents/workspaces`, generates a random
   token into `/etc/multi-agent-workspace.env` (chmod 600) **printing it
   once**, copies `server.js` to `/opt/agents/workspace-server/`, and
   enables the `workspace-server` systemd service. Save the printed token;
   it is what you paste into the app/website workspace settings. Re-running
   the installer never overwrites an existing token.
4. Verify on the VM:

   ```bash
   curl http://127.0.0.1:8792/health          # {"ok":true}
   systemctl status workspace-server
   journalctl -u workspace-server -f          # logs
   ```

## HTTPS (required for the website)

The website is served over `https://`, and browsers block an https page
calling a plain `http://` VM (mixed content).

**No domain yet — Cloudflare quick tunnel (what `install.sh` sets up):**
`sudo bash tunnel.sh` installs cloudflared and runs it as the
`workspace-tunnel` systemd service (`Restart=always`), then prints
`WORKSPACE_SERVER_URL=https://<random>.trycloudflare.com` after verifying
`/health` answers through it. Use that URL in Leader Settings > Workspace.
The URL changes whenever the tunnel service restarts — re-run
`sudo bash tunnel.sh` and paste the new URL. Do NOT start cloudflared by
hand with `nohup ... &`: it dies silently and the website then shows
"Failed to fetch" against a dead hostname. The bearer token still guards
every route except `/health`.

**Permanent — reverse proxy with a real certificate**, pointing at
`127.0.0.1:8792`. You need a domain name pointing at the VM (an A record),
then either:

**Caddy (simplest, automatic certificates)** — `/etc/caddy/Caddyfile`:

```
workspace.your-domain.example {
    reverse_proxy 127.0.0.1:8792
}
```

**nginx + certbot**:

```nginx
server {
    listen 443 ssl;
    server_name workspace.your-domain.example;
    # ssl_certificate / ssl_certificate_key filled in by certbot
    location / {
        proxy_pass http://127.0.0.1:8792;
        proxy_set_header Authorization $http_authorization;
    }
}
```

```bash
sudo apt-get install -y nginx certbot python3-certbot-nginx
sudo certbot --nginx -d workspace.your-domain.example
```

Then use `https://workspace.your-domain.example` as the workspace URL in
the app/website. With the proxy in place, close `8792` in the security
group; only `443` (and `22`, your IP) stay open.

## Environment variables

Set in `/etc/multi-agent-workspace.env` (see `install.sh`), then
`sudo systemctl restart workspace-server`.

| Variable | Default | Meaning |
|---|---|---|
| `WORKSPACE_TOKEN` | — (required) | Bearer token for every route except `GET /health`. Server refuses to start without it. |
| `WORKSPACE_ALLOW_NO_TOKEN` | unset | `1` = start with no auth. **Local testing only, never on the VM.** |
| `WORKSPACE_PORT` | `8792` | API listen port. |
| `WORKSPACE_HOST` | `0.0.0.0` | API listen address (set `127.0.0.1` when only the reverse proxy should reach it). |
| `WORKSPACE_ROOT` | `/opt/agents/workspaces` | Project folders live here. Falls back to `./workspaces` if not writable. |
| `WORKSPACE_PORT_BASE` | `18100` | First per-project port; each project gets the next free one, persisted in `registry.json`. |
| `WORKSPACE_DOCKER` | `auto` | `off` forces folder-only mode (no containers, no isolation). |
| `WORKSPACE_DOCKER_IMAGE` | `node:22-bookworm` | Per-project container image (`sleep infinity`, project folder mounted at `/workspace`). |
| `WORKSPACE_CONTAINER_CPUS` | `1` | `--cpus` limit per project container. |
| `WORKSPACE_CONTAINER_MEMORY` | `512m` | `--memory` limit per project container. |
| `WORKSPACE_PORT_BIND` | `127.0.0.1` | Host interface project ports bind to. |
| `WORKSPACE_DATA_DIR` | `<root>/.vm-log` | Metrics log, run state (`runs/`), encrypted key store (`runner.key`). |
| `WORKSPACE_METRICS_INTERVAL_MS` | `10000` | VM metrics sample interval (min 1000). |
| `WORKSPACE_LOG_MAX_BYTES` | `8388608` | Size cap of `metrics.jsonl` before pruning (7 days kept). |
| `WORKSPACE_MAX_PARALLEL_AGENTS` | CPU cores (max 8) | Backend runs: delegations / pipeline cards running at once. |
| `WORKSPACE_ALLOW_LOCAL_CLONE` | unset | `1` = `POST /github/clone` also accepts `file://` URLs. **Tests only.** |
| `GITHUB_API_BASE` | `https://api.github.com` | GitHub API base for the backend-run `github` tool (GitHub Enterprise). |

Agent commands (`/exec`) and git run with the server environment minus
its secrets: `WORKSPACE_*` and any `*TOKEN*`/`*SECRET*`/`*KEY*`-style
variable are removed, so `env` in a project never shows the server token.

## API

All routes except `GET /health` need `Authorization: Bearer <token>`.
CORS is `*` with the `Authorization` header allowed, so the web app can
call it cross-origin. Bodies are JSON; request body cap 8 MB, file read
cap 1 MB, exec/git output cap 200 KB (`truncated: true` when hit), exec
timeout default 30 s, cap 120 s.

Scoping: `exec`/`files`/`file`/`git` take `projectId` and an optional
`employeeId`. Without `employeeId` they work in the project root; with it
they work in `employees/<employeeId>/` inside the project (created on
demand, and paths cannot escape that sub-directory).

| Route | Body / query | Returns |
|---|---|---|
| `GET /health` | — (public) | `{ok:true}` only |
| `GET /info` | — | CPU cores/model/load, memory, disk (total/free), `dockerAvailable`, `projectCount`, uptime |
| `POST /projects` | `{id?, name}` | Create or open a project: folder + container `ma-<id>` if Docker works, else honest `mode:"folder"` (with `dockerError` when Docker failed). Allocates the project port. `201` created / `200` already existed. |
| `GET /projects` | — | All projects (id, name, port, mode, container, createdAt) |
| `DELETE /projects/:id` | — | Removes the container, **archives** the folder to `_archive/<id>-<timestamp>` (nothing is deleted), frees the registry entry |
| `POST /exec` | `{projectId, employeeId?, command, timeoutMs?}` | Runs `sh -lc` in the project (via `docker exec` when the project has a container). `{exitCode, stdout, stderr, truncated, timedOut, durationMs, mode}`. Env inside: `PORT` = project port, `PROJECT_ID`. |
| `GET /files` | `?projectId=&employeeId=&path=.` | Directory listing `{entries:[{name,type,size,modifiedAt}]}` |
| `GET /file` | `?projectId=&employeeId=&path=` | `{content, size}` (413 over 1 MB) |
| `PUT /file` | `{projectId, employeeId?, path, content}` | Writes file, creating parent folders |
| `POST /git` | `{projectId, employeeId?, action, url?, message?, githubToken?}` | `action`: `clone` (https/ssh/git@ URL, into the empty scoped dir), `status`, `diff`, `commit` (add -A + commit), `push`, `pull` (`origin HEAD`, fast-forward only). `githubToken` is used only when the URL / `origin` is `https://github.com/…`; it is sent as a one-off header, never written to git config, and scrubbed from output. Run via `execFile`, no shell, repo hooks and fsmonitor disabled. |
| `POST /github/clone` | `{cloneUrl, projectId, token?}` | Clones an `https://github.com/` repo (private with `token`) into a new project, same container rules as `POST /projects` |
| `POST /runs` | `{userText, agentId, agents[], system?, history?, threadId?, projectId?, githubToken?, connectedRepo?}` | Starts a backend run on the VM (work continues with the browser closed). Keys are stored AES-256-GCM encrypted in `runs/`, never returned (`apiKey: "masked (set)"`). |
| `GET /runs/active` | — | Active runs plus the 5 most recent |
| `GET /runs/:id` | `?since=<seq>` | Run state and events after `since` |
| `GET /runs/:id/stream` | `?since=<seq>` | Server-sent events: catch-up, then live deltas; closes when the run ends |
| `POST /runs/:id/control` | `{action: pause\|resume\|cancel\|steer, text?}` | Intervention. Cancel aborts in-flight provider calls; a steer goes to the Leader's next round |
| `GET /metrics` | `?history=360` | Live CPU/RAM/disk/network/GPU/containers/processes + history + summary |
| `GET /logs/summary` | — | Averages/peaks and work-speed summary |
| `GET /logs/download` | — | Full text log (overview + metrics history + events) |
| `POST /stats/reset` | — | Starts a new measurement window (nothing deleted) |
| `POST /speedtest/disk` | — | 64 MB write/read test in the data dir |
| `POST /speedtest/network` | — | Download/upload test against `speed.cloudflare.com` |
| `GET /export` | — | Portable bundle (runs, projects, metrics, events). No keys; messages are scrubbed of known keys and key-like text |
| `POST /import` | export bundle | Imports runs from another server (keys must be re-entered) |
| `GET /ping` | — | `{ts, serverTime}` for latency checks |
| `GET /events` | `?limit=100` | Recent event log (also appended to `events.log` in the root) |

Project/Employee ids: `^[a-zA-Z0-9_-]{1,64}$`. Paths that escape the
scoped directory (including through symlinks) are rejected with 403.

### Backend run tools (delegation and efficiency)

Agents in a backend run get these in addition to `workspace_*`, `github` and
the blackboard. They are information and access, not rules: nothing forces an
agent to use them.

| Tool | What it does |
|---|---|
| `run_pipeline` | A whole plan in one call: `cards[{id,title,task,dependsOn,agent?,role?,model?,effort?,persona?,context?}]`. Independent cards run in parallel waves by capacity. A card goes to the named employee (created from the Leader's key if it does not exist), or, with no agent, to the least busy employee of a matching role; one is created when all are busy and capacity has room. `agent:"self"` keeps a card on the Leader. A card also gets short summaries of the cards in its `dependsOn`. Optional per card: `check:true` + `projectId` (and `paths[]`, `employeeId`) runs `validate_project` on the files that card's employee wrote and sends only the failing files back to the same employee for `checkRetries` rounds (default 1, max 3); the Leader sees a one-line verdict. |
| `validate_project` | Machine check, no model tokens: `.js/.mjs/.cjs` (`node --check`), `.json`, `.py`, `.sh`, HTML structure with inline scripts, CSS braces. Parse only, nothing is executed. Returns failing files with errors plus a path/size/sha digest. |
| `run_status` | Per agent: calls, tool calls, tokens in/out, cached vs uncached input, active tasks; leader vs employee split; re-reads avoided; capacity. |
| `read_result` | Opens the rest of a long Employee reply (shown to the Leader as a short summary when over 2,500 characters). |
| `workspace_files` `read` | A file unchanged since the agent last read or wrote it returns a short note with its sha instead of the content; `force:true` returns it anyway. |

Context stays small by design: old tool output over 1,500 characters is cut to
head and tail in one batch once 60,000 characters have built up (the newest 12
results always stay whole), and a `context_compacted` event is logged. The
system prompt keeps everything run-specific at the end, so the part before it
is identical from run to run. Anthropic requests mark the system prompt, the
last tool definition and the newest message with `cache_control`. Token
counts are normalised so `uncached = tokIn - tokCached` for every provider.

### curl examples

```bash
TOKEN=<token printed by install.sh>
BASE=https://workspace.your-domain.example   # or http://<vm-ip>:8792

curl $BASE/health
curl -H "Authorization: Bearer $TOKEN" $BASE/info

# Create/open a project when work is given
curl -X POST $BASE/projects -H "Authorization: Bearer $TOKEN" \
  -H 'Content-Type: application/json' \
  -d '{"id":"shop-site","name":"Shop site"}'

# Employee One works in its own subdir inside the project (created now, on demand)
curl -X PUT $BASE/file -H "Authorization: Bearer $TOKEN" \
  -H 'Content-Type: application/json' \
  -d '{"projectId":"shop-site","employeeId":"employee-one","path":"index.html","content":"<h1>hi</h1>"}'

curl -X POST $BASE/exec -H "Authorization: Bearer $TOKEN" \
  -H 'Content-Type: application/json' \
  -d '{"projectId":"shop-site","employeeId":"employee-one","command":"ls -la && echo port=$PORT"}'

curl "$BASE/files?projectId=shop-site&employeeId=employee-one" \
  -H "Authorization: Bearer $TOKEN"

curl -X POST $BASE/git -H "Authorization: Bearer $TOKEN" \
  -H 'Content-Type: application/json' \
  -d '{"projectId":"shop-site","action":"status"}'

curl -X DELETE $BASE/projects/shop-site -H "Authorization: Bearer $TOKEN"
```

## Security notes (read once)

- **This API is remote code execution by design** — that is its job (agents
  run commands). The Bearer token is the only credential: keep it secret,
  rotate it by editing `/etc/multi-agent-workspace.env` and restarting the
  service, and keep the security group locked to your IP / the HTTPS proxy.
- **Docker mode** isolates each project in its own container (CPU/memory
  limits, only its folder mounted). **Folder mode has no isolation** —
  commands run as the `agents` user on the VM and can read other projects.
  `/info` and each project's `mode` tell you honestly which one you have.
- **Git runs on the host** for every project (including Docker ones), as
  the `agents` user. Hooks and fsmonitor are switched off, but repo-level
  git config written by an agent (e.g. filter drivers) can still run code
  on the host during a pull/checkout, while the GitHub token is in that
  git process. Use a fine-grained GitHub token limited to the repos the
  agents work on.
- The `agents` user is in the `docker` group, which is effectively root on
  the VM. That is required to create project containers; it is one more
  reason the token and the security group matter.
- Employee sub-directories prevent *accidental* collisions and path escapes
  through the file API; they are not a security boundary against a shell
  command running in the same project container.
- State on disk: project folders, `registry.json` (projects + next port),
  `events.log`, and `_archive/` for deleted projects — all under
  `WORKSPACE_ROOT`. Back up that directory to keep the work.

## Local test

```bash
node tests/workspace-server.test.mjs   # from the repo root
```

## Backend agent runner + VM monitoring (portable)

This same `server.js` is also the **backend runner**: when the web submits
work with a workspace connected, the run executes here (Main + Employees +
workspace tools), so refreshing, closing the browser, or switching the phone
off does not stop it. Reopening the web reconnects to the run and shows live
progress and the final result. It also serves `GET /metrics` (live CPU/RAM/
disk/load/containers/projects/top processes), keeps a metrics history log on
the machine (`.vm-log/metrics.jsonl`, sampled every ~10s, rotated, 7 days),
and `GET /logs/download` returns the full log (overview + metrics + events).

**This machine can be disposable.** Nothing here is hardcoded to one VM or
tunnel URL: run the same `server.js` on any always-on server, point the web
Leader Settings → Workspace at its HTTPS URL + token, and it works the same.
Data lives under `WORKSPACE_ROOT` (projects) and `WORKSPACE_DATA_DIR`
(default `<root>/.vm-log`: metrics log, run state, encrypted keys).
`GET /export` downloads runs/agents/logs **without raw keys**;
`POST /import` restores them on the new server (re-enter provider keys there).

**A domain alone does nothing.** For work to keep running with the browser
closed you need (1) this server process running 24x7 on an always-on machine
(small EC2/Lightsail/VPS is the recommended home — same code, your domain's
HTTPS reverse proxy in front), and (2) the web configured with that URL +
token. Cloudflare Workers/Durable Objects could host a runner variant, but
long agent loops, shell exec and Docker projects do not fit Workers limits,
so a small VPS/EC2 is the practical permanent home.

**Keys:** provider keys are sent only to this server over the authenticated
HTTPS channel, stored AES-256-GCM encrypted at rest (`.vm-log/runner.key`,
mode 600), decrypted in memory only, and never logged, exported, or shown in
Monitor/manifest/events/downloaded logs.

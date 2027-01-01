# Multi Agent Web

A multi-agent AI workspace you run with **your own API keys**. One **Main
Agent (Leader)** talks with you, creates **Employee** agents for the work,
and coordinates them. Each Employee has its own provider, API key, model,
effort level, role/persona and separate chatbot link.

**Live demo:** https://multi-agent-prototype.vercel.app/
**Android app (Multi Agent Android):** https://github.com/ANIMAVE-E/multi-agent

This repository is the **web** version only. The Android app lives in its
own repository above.

## Architecture

![Multi Agent Architecture](docs/architecture.svg)

Full backend Architecture: Main Leader → DAG Dealer & Splitter → Guard &
Smart Router → Employee tiers (Fast / Power / Specialist) → Checker &
Merger → Main Final → Final Result, with Shared Context & Semantic Cache,
Scoped Workspace & Tool Sandbox, Closed-Loop Monitor & Rebalancer and a
Targeted Retry-Fix Loop. Interactive version: `docs/architecture.html`.

## Screenshots

![Multi Agent Web desktop](docs/screenshots/web-desktop.png)

| Phone | Monitor |
|---|---|
| ![Multi Agent Web phone](docs/screenshots/web-phone.png) | ![Monitor](docs/screenshots/web-monitor.png) |

## Why

Most multi-agent demos lock you into one provider or hide what the agents
are doing. Here:

- **Bring your own key** — any OpenAI-compatible provider. Keys stay in
  your browser/device, masked, never logged or sent anywhere except the
  provider you configured — and, only if you connect your own workspace
  VM, to that VM for backend runs (stored there encrypted, never returned).
- **Leader + Employees** — the Main Agent decides itself vs. delegating,
  creates Employees per task, and picks model/effort by the work.
- **Architecture tools** — DAG Dealer & Splitter, Guard & Smart Router,
  Checker & Merger, context cache, retry-fix loop and a Monitor that shows
  tokens (cached vs uncached), time and who did what.
- **Real workspaces** — optional VM/workspace server
  (`workspace-server/`) so agents can code in a real folder, run tests and
  push to GitHub, streaming live over SSE. Chat history can sync through
  your own Cloudflare Worker (`cloudflare-chat/`) — provider keys never sync,
  and key-like text inside messages is masked before upload.
- **Universal MCP** — connect any MCP server; tools work for Main and
  Employees.

## Quick start

1. Open the [live demo](https://multi-agent-prototype.vercel.app/) or serve
   this repo statically (`index.html` is the whole website).
2. Tap **Add API**, choose a provider and paste your own API key.
3. Pick a model for the Main Agent and say hi. Ask for something bigger and
   watch it create Employees.

Optional pieces:

- `workspace-server/` — run on your own VM for coding workspaces
  (see its README; bearer-token protected, HTTPS tunnel recommended).
- `cloudflare-chat/` — deploy your own chat-sync Worker + D1.
- Android app — separate repository:
  [Multi Agent Android](https://github.com/ANIMAVE-E/multi-agent).

## Repository map

- `index.html` — the whole website (Chat, Employees, Monitor, MCP, Guide,
  Settings), served by Vercel.
- `tests/` — regression suites. Run all before pushing:
  `for t in tests/*.test.mjs; do node "$t"; done`
- `workspace-server/` — zero-dependency Node workspace/backend runner.
- `cloudflare-chat/` — optional chat-history sync Worker.
- `app-update/` — OTA update pointer (`version.json`) served to installed
  Android apps; the app source itself is in the Android repo.
- `docs/` — architecture and publishing notes.

## Roadmap

- Cloudflare chat sync hosted option.
- More provider presets and model-test coverage.
- Monitor: deeper per-agent efficiency analytics.

## Contributing

Issues and pull requests are welcome — see [CONTRIBUTING.md](CONTRIBUTING.md).
Good first areas: provider compatibility, Monitor/VM polish, docs and tests.
For the Android app, contribute in the
[Android repo](https://github.com/ANIMAVE-E/multi-agent).

## Privacy

No accounts, no tracking, no server-side key storage by us. Your keys and
chats live on your device unless you deploy the optional sync/workspace
pieces yourself: chat sync stores chats (not keys) in your Cloudflare D1;
a connected workspace VM receives provider keys for backend runs and keeps
them AES-256-GCM encrypted on that VM.

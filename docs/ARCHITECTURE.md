# Architecture

## Website (`index.html`, Vercel)
Single-file app, Stitch Final Design 1 (dark AMOLED), locked in `UI.env`
and guarded by `tests/ui-lock.test.mjs`.

- Sections: Chat (Main Leader), Employees, Monitor, Guide. No bottom nav:
  left drawer holds all four; Chat opens it from the composer top-right dot,
  other sections from the top-left hamburger circle aligned with the
  top-right talk/call pill.
- Providers: 17 auto-configured by name (Meta, Gemini, OpenAI, Claude,
  OpenRouter, Groq, DeepSeek, Mistral, xAI, Together, Fireworks, Cerebras,
  Perplexity, SambaNova, Hugging Face, Ollama, LM Studio). Live model list
  after key entry; Test All Models, 90s/model max, grouped results saved
  until manual retest.
- Model picker: selected agent's models only; default top 4
  Speed/Reliability/Overall/Coding; "+ Add models" (right corner, above the
  white Thinking-effort slider) opens Settings where tick circles add models
  to the picker, persisted per agent. Effort syncs picker ↔ Settings ↔ API
  payload per provider.
- Harness: Main has no persona/personality box or set personality (web + app);
  only the normal default that it is orchestrator/leader, whatever API
  provider is added. Main prompt = that identity + access information only (100% of the
  website via `site_access`, raw keys masked). Tools: `give_task_to_agent`,
  `create_employee`, `update_employee`, `delete_employee`, `site_access`,
  `plan_pipeline`/`run_pipeline`, `mcp_call`, `workspace_*`, `github`,
  blackboard/peer messaging and `show_output`/`draw_diagram`/`draw_chart`.
  Employees get
  identity/leader/persona/context/access info and `use_chatbot` (bridge
  server when set; honest unavailable otherwise, never fake replies).
- Voice call with Main: top-right talk pill, only call+mute in pill, white
  call button rotated down = disconnect, shrink to bare icon, live typing,
  Hinglish adaptive endpointing, chat usable during call.
- Persistence: localStorage (agents, keys, chats, picker models, test
  results, Monitor stats, current section). Keys leave the device only to
  the configured provider and, when a workspace VM is connected, to that VM
  for backend runs (encrypted at rest there). Optional chat sync sends
  chats (key-like text masked) to the user's own Cloudflare Worker.

## Android app (separate repo: ANIMAVE-E/multi-agent, React + Capacitor)
Standalone APK (`in.neotech.multiagent`) bundling the exact website UI
(React UMD bundled locally for offline UI; OTA banner is a React component).
Native plugins (`app/android-native/`):
- `VoicePlugin` — Android SpeechRecognizer (hi-IN, partial results,
  alternatives) + TextToSpeech, exposed as SpeechRecognition/speechSynthesis
  shims so the exact web voice code runs unchanged.
- `UpdatePlugin` — OTA download (base64 APK from `app-update/`), decode,
  Android installer, install-permission flow.
Same signing keystore for every update (kept outside the repo).
Publish flow: `docs/PUBLISH-UPDATE.md`.

## OTA
App checks `https://multi-agent-prototype.vercel.app/app-update/version.json`
on launch and via drawer → Check for updates. Newer `versionCode` shows an
in-app update card; Update now downloads and installs over the old app,
keeping data.

## Known limits
- Chatbot bridge must run on a small always-on machine (or owner API key);
  until then Employee chatbot work is honestly 0/unavailable.
- Without a connected workspace server, agents have no files/terminal;
  with one (`workspace-server/`) they get project folders (Docker
  containers when available), exec, files, git and backend runs.
- Voice reply TTS starts after the full model reply (no streaming yet);
  main lag is model thinking time.

## Final architecture (2026-12-30, v1.8.0 web + APK)
Append-only event log with sequence IDs (web localStorage, APK Room WAL DB v5)
+ live Monitor timeline; dynamic manifest (real models/tools/MCP health/
capacity, function/access info only); no token limit, no fixed maximum
agents, capacity-based waves and priority queue; pause/cancel/steer
intervention logged with Leader wakeups; normalized effort, free persona,
versioned config changes; Dealer/Checker advisory, Guard warn-only by
default (pause only explicit); universal MCP router with Leader tool
scoping and disconnect = interrupted/unknown, no silent retry; versioned
artifact bundles with fork/diff; shared blackboard + peer messaging;
provider backoff only for 429/503/network/empty reply (max 2, Retry-After
capped 10 s, quota-exhausted 429s not retried), secrets masked/never logged;
forkable runs, explicit archive, no auto-prune; sync by sequence-ID
export/import with live/stale state.

## Workspace server + backend runs (`workspace-server/`)
Zero-dependency Node server on the user's VM. Projects are folders
(one Docker container each when available). Backend runs execute the
Leader/Employee loop on the VM, so refresh/close does not stop work;
the browser follows a run over SSE and can pause/cancel/steer it. Run
state is checkpointed per tool round (only the top-level loop; every
in-flight tool call of the round is recorded, so a restart answers each
one as UNKNOWN). Steers go to the Leader's loop, never to an Employee
round. Pipeline cards run in waves of at most `WORKSPACE_MAX_PARALLEL_AGENTS`.
The GitHub token is used only for github.com remotes; agent commands and
git never see the server's own token.

## Chat sync (`cloudflare-chat/`)
Cloudflare Worker + D1. Per-device token (SHA-256 stored). Newer-wins per
chat (`updated_at`), stale pushes leave stored messages untouched, pull
cursor is server time (`synced_at`). Chat ids come from a random
per-device block so devices never collide on new chats.

## What is real in code today (modules vs the diagram)
The diagram (`docs/architecture.svg`) shows the target. This table is what the
code does now. Every module is an optional tool the Leader may choose; none is
forced on a small task.

| Module | Real today | Not built yet |
|---|---|---|
| DAG Dealer & Splitter | `run_pipeline` / `plan_pipeline`: cards with `dependsOn`, independent cards run in parallel waves by capacity (`WORKSPACE_MAX_PARALLEL_AGENTS`). A whole plan goes in one call. A card also receives short summaries of the cards it depends on, so the Leader does not copy context into each task. | Critical-path ordering; contract packs are information only, not enforced. |
| Guard & Smart Router | `routeWorker`: a card with no agent goes to the least busy employee of a matching role; when all are busy and capacity has room, one is created from the Leader's key (model/effort/role/persona from the card). `agent:"self"` keeps a card on the Leader. Browser-side Guard warns on cost/time. | Area lock, token/time circuit breaker, automatic fast-vs-power tiering by task. |
| Employees Fast / Power / Specialist | Each employee has its own model, effort, role, persona, context; the Leader picks them per card. | Nothing picks the tier for the Leader automatically. |
| Checker & Merger | `validate_project`: machine checks with no model tokens (JS/JSON/Python/shell syntax, HTML structure and inline scripts, CSS braces); returns only the failing files plus a path/size/sha digest. Optional per card (`check:true` with `projectId`): the server checks only the files that card's employee wrote (or the `paths` named) and the Leader sees a one-line verdict. | Schema/contract gates, automatic merge of conflicting edits. Files written through `exec` rather than `workspace_files` cannot be attributed to a card; the check then says it covered the whole project. |
| Shared Context & Semantic Cache | Stable prompt prefix (volatile values removed from the system prompt, block summaries instead of a sliding window, Anthropic `cache_control`), shared project folder, stored long replies (`read_result`), re-read dedupe by sha. | Semantic (meaning-based) cache; no cache-saving percentage has been measured yet. |
| Scoped Workspace & Tool Sandbox | One folder (and container when Docker is available) per project; `employeeId` sub-folders; path escape blocked; agent commands run without the server's secrets. | Per-task tool allow-lists (MCP tool scope exists on the web side). |
| Closed-Loop Monitor & Rebalancer | `run_status` (who did what, cached vs uncached tokens, capacity) for agents; Monitor log with who-did-what %, repeated-check flags, cached tokens per model call; routing uses live load. | Automatic rebalancing of a stuck agent's work. |
| Targeted Retry-Fix Loop | For a card with `check:true`: only the failing files go back to the same employee with the exact errors, 1 fix round by default (`checkRetries`, max 3), then pass/fail is reported. Provider retry is bounded (429/503/network/empty reply). | Escalation to a stronger model after failed fixes; re-dispatch of a card to a different employee. |

### New module: Context Compactor & Result Store
- **What it does:** keeps a long run's conversation small without losing work.
  Old, bulky tool output (more than 1,500 characters, older than the newest 12
  results) is cut to head and tail in one batch when at least 60,000 characters
  have built up. Long Employee replies (over 2,500 characters) go to the
  Leader as a short summary; the full text is stored and readable with
  `read_result`.
- **Where it connects:** inside every agent loop on the VM, between the
  Scoped Workspace (tool results) and the provider call; it feeds Shared
  Context (stored results) and the Monitor (`context_compacted` events,
  `run_status`).
- **Problem it solves:** full files and command output were resent on every
  round (Problem 3), and the conversation start changed every round, so the
  provider's prefix cache missed. Compaction happens in batches, so between
  batches the start of the conversation stays byte-identical.
- **Optional:** it changes what is resent, not what agents may do. An agent can
  run a tool again, or pass `force:true` to read a file again, at any time.
- **Not done yet:** the browser-side Leader (small tasks, no VM) only has the
  block-summarised chat history, not tool-result compaction.


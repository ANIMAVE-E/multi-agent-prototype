# Multi Agent — What We Are Building, Problems Faced, and How It Should Work

**Date:** 2027-01-01
**Project:** Multi Agent (Web + Android), open source
**Repos:** Web `ANIMAVE-E/multi-agent-prototype` · Android `ANIMAVE-E/multi-agent`
**Live:** https://multi-agent-prototype.vercel.app/

---

## 1. What this project actually is

Most AI apps give you **one assistant**. Multi Agent gives you a **team**.

- You talk to **one Main Leader agent**.
- The Leader understands your task, decides how big it is, and **spawns Employee agents** to do the actual work.
- **One API key you add = one Employee.** Each Employee has its own key, model, effort, role, persona and context.
- Employees work in parallel, in **waves by system capacity** — small work needs few agents, big work creates more, then releases them batch by batch.
- The Leader plans, assigns, coordinates, checks the merged result, and reports back to you.
- You mainly **notice, monitor and control when you want**. Otherwise the Leader controls.
- **Monitor** shows everything honestly: who did what, tokens (cached vs uncached), time, files, repeated checks, full detailed log.
- Web (laptop) and Android APK (phone) are both control surfaces. Heavy work runs on a backend/VM workspace so it continues even if the browser closes.
- **Bring your own key:** 17 providers auto-configured. Keys stay on the device, masked everywhere, never in chat/logs/cloud sync.
- **MCP is universal:** any MCP server can connect and its tools work for Leader and Employees.
- Architecture tools — DAG Dealer & Splitter, Guard & Smart Router, Checker & Merger, Shared Context & Semantic Cache, Tool Sandbox, Monitor & Rebalancer, Targeted Retry-Fix Loop — are **optional tools the Leader may choose**, never guardrails.

### The one core design rule

**No rules, no guardrails, no heavy pre-context for Leader or Employees.**
They get identity + full information about their functions and access, and they decide.
Every time we added strict instructions, the system got worse (see Problem 3). Every fix must be **information, access, or code structure** — not a rule that limits the agent's choice.

---

## 2. How it should work (the correct flow)

1. **You give a task** in chat (text or voice).
2. **Small task** (greeting, question, one small file): Leader answers directly, fast path, no VM, no Employees, no repeated checking.
3. **Big task:** Leader splits it (DAG Dealer), creates the right Employees with the right model/effort/persona for each part, and assigns work in parallel waves.
4. **Employees do ~90% of the actual work.** Each tries through its own chatbot/tools, decides its own retries, and returns a **short summary** — not full file dumps.
5. **Checker & Merger** verifies and merges. Machine/automatic validation first; model re-reading files only when something is actually wrong.
6. **Leader reports once:** what was made, preview/folder, which models/efforts were used, who did what, tokens spent.
7. **Everything persists:** chat, activity lines, output cards, project binding. Refresh/switch/close never loses work; backend run continues server-side.
8. **Monitor tells the truth:** Leader-vs-Employee split, cached vs uncached tokens, repeated-check warnings, full step log. Nothing hidden.
9. **Errors are clear and honest:** provider busy, billing suspended, token mismatch — shown plainly. No silent fallback to another model.
10. **New task = new project.** Old project is reference only if you ask to continue it.

---

## 3. Problems faced so far

### A. Leader behaviour problems (the heart of the project)

**Problem 1 — Leader does most work itself instead of spawning Employees**
- Seen repeatedly: Leader runs file/exec/workspace tools itself, burns its expensive tokens, Employees barely used.
- Example (earlier test): Main ~126.7k tokens, Employee 2 ~98.5k, Employee 1 ~50 tokens. That defeats the whole architecture.
- Cause: not missing tools — `create_employee` exists and works. The Leader doesn't judge work size and defaults to doing it itself.
- Correct way: information only, never a strict rule — Leader knows it can create Employees anytime, set model/effort/persona per work, spawn in capacity waves, ~90% of actual work by Employees, short summaries back. Monitor who-did-what % makes the split visible every run so we can tune by evidence.

**Problem 2 — Repeated checking / re-reading files (efficiency killer)**
- Agent checks the same file again and again after every step because it doesn't trust its own work. Leader itself reported ~90% of time on orchestration/checking, ~10% on actual writing.
- Cause: full-file rereads instead of one final check; Leader reading full Employee outputs instead of summaries; heavy process triggered even for small work.
- Correct way: check **once at the end**; automatic/machine validation (tests, syntax, preview render) instead of model rereads; Employees return short summaries; Leader opens full files only when stuck; Monitor flags repeated reads with a warning.

**Problem 3 — Strict instructions made agents worse**
- Heavy pre-context/rules caused: agents copying the app UI for every webpage request, a provider key pool limiting Leader choice (rolled back), refusal-like behaviour.
- Correct way: remove all strict pre-instructions. Agents are told **functions and access only, never UI**. A good-looking website request must produce a good-looking original website. Free will, information only.

**Problem 4 — Leader reused old project for a new task**
- New task continued the old test project instead of starting fresh.
- Cause: no code-level binding between chat thread and projectId; stale thread rebinding.
- Correct way: projectId bound to the chat at creation; switching chats switches project; new unrelated task = new project folder.

**Problem 5 — "Delete this chat" / "make five best employees" must work in words**
- Leader must control the app itself: create/update/delete Employees, delete/new/clear chat, set own model/effort, open sections — all by natural language, 100% access equal to user (Employees slightly less, full work access).
- Correct way: every app function exposed as a tool with clear information; verify by real user-style tests, not mocks.

### B. Token problems

**Problem 6 — Very high token burn**
- Leader doing everything itself + repeated checking + full files resent = huge burn in one task.
- Correct way: delegation (Problem 1), check-once (Problem 2), short summaries, stable context (Problem 7), right model/effort per Employee (cheap/fast for simple parts, powerful only where needed), effort default Low.

**Problem 7 — Token cache almost useless at first**
- 2026-12-29: 68.7K cached vs 1.1M uncached. 2026-12-30: 1.3M cached vs 551.6K uncached (~70%, better, still resending long context).
- Cause: prompt prefix not stable — changing order/content early breaks provider prefix caching; long history and full files resent every turn.
- Correct way: stable prompt prefix (fixed order: system → tools → manifest, dynamic parts last), summarise old history, never resend full files, Monitor shows cached vs uncached per agent/run. Target: high cache hit every day, not only after warm-up.

**Problem 8 — No token limit, but efficiency must come from design**
- We deliberately set **no token limit and no fixed max agents** — capacity decides. Efficiency must come from delegation, caching, summaries and fast paths, not caps.

### C. Speed, connection and persistence problems

**Problem 9 — Small tasks took the slow VM path**
- A plain "hi" went to the VM backend and failed with provider 503.
- Correct way: code-level small-task fast path in browser; VM only for workspace/files/exec/long/delegation work.

**Problem 10 — Work stopped on refresh / browser close**
- Page refresh interrupted running jobs; chats cleared on switch/refresh; activity lines disappeared.
- Causes: chat saved twice exceeding localStorage quota (silent throw); activity not persisted; run tied to browser.
- Correct way: backend runner keeps runs server-side; persistent SSE stream with heartbeat + resume by sequence ID; one canonical chat store; activity persisted per chat; Cloudflare chat sync (built, deployment pending) so history lives in Cloudflare + device, never only on VM/browser.

**Problem 11 — Duplicate final message, no message IDs**
- Final reply appeared twice; audit found no message-level ID/dedupe, full re-render from many sites.
- Correct way: stable message IDs, idempotent append everywhere (send/stream/reconnect/sync), incremental rendering.

**Problem 12 — Bridge/tunnel fragility**
- Cloudflare quick tunnel died silently ("Failed to fetch"); token mismatch showed raw 401; token exposed in a screenshot; browser-direct provider calls failed on slow mobile net ("empty reply / CORS").
- Correct way: tunnel as supervised service with health check, permanent HTTPS domain long-term, plain error messages ("VM unreachable", "Token does not match"), masked token fields, long runs + provider calls through backend with heartbeat/resume, bounded retry only for transient 429/503/network — empty/mid-stream drops marked interrupted honestly, Leader woken, shown in Monitor. No silent fallback.

**Problem 13 — Composer dead during run, no Stop/steer**
- Enter didn't work while running; banner replaced the reply; unclear if parallel chats worked.
- Correct way: composer always usable, typing steers, small Stop in chat, `stop/cancel/ruko` cancels, parallel chats independent, Working capsule inside VM section only.

### D. Output and UI problems

**Problem 14 — Diagrams as raw Mermaid/ASCII text**
- "Draw a diagram" returned code/text instead of a rendered diagram; Employee answered with text flow only; zoom made letters blurry.
- Correct way: in-chat diagram card — diagram only, no pills/buttons/editing/frame, full-scale, tight fit, vector-sharp at any zoom, labelled connected lines, no overlap/duplication, persists in chat, greeting never forces a diagram. Same universal card for chart/table/code/HTML/photo/video.

**Problem 15 — Monitor scattered, no detailed log, reset broken**
- Couldn't see how agents actually work, so problems couldn't be target-fixed; Reset stats tap did nothing; cards inconsistent sizes.
- Correct way: Overview | Agents | Detailed Log; every step logged (time, agent, tool, reason, files, duration, tokens, model/effort, status); who-did-what %; repeated-check flags; filters; download; visible Reset with last-reset time; one consistent compact card system, web and APK.

**Problem 16 — Picker/effort/provider confusion**
- Picker showed wrong providers/models, tap opened settings, effort not real/synced, test results not saved, provider errors unclear, GitHub chip invisible/logo wrong, preview blank for partial HTML.
- Correct way: picker only selected agent's provider (web top 4: Speed/Reliability/Overall/Coding; APK all pinned), tap stays in chat, effort default Low with real provider payloads and step-down on HTTP 400, live model list after key, test results saved until manual retest, clear errors, no fallback/retry layers, partial HTML labelled partial, fullscreen preview.

**Problem 17 — UI lock discipline**
- Stitch Final Design 1 only; composer card design never touched; web is 100% reference, APK fully native (never WebView) matching every section/option; desktop web needs its own layout, not stretched mobile; swipe opens left pane, no hamburger, no bottom floating nav.
- Lesson: pushed/harness-tested UI is not "done" — **user's phone check is the verdict**.

### E. Platform, account and delivery problems

**Problem 18 — APK behind web, signing/OTA breaks**
- Signing key changed (v1.8.1) so OTA from v1.8.0 impossible; manual uninstall/install needed, keys/chats at risk; APK send doesn't start backend runs itself; parallel chats partial; no GitHub token sheet in APK; Monitor/VM parity pending.
- Correct way: same signer forever after, OTA via release workflow with signing secrets in the Android repo, parity one by one with full regression, phone confirmation before "perfect".

**Problem 19 — Friend chatbot cannot connect**
- Friend's chat-only agent has no API key/server available (owner away, key forgotten). Bridge built and mock-tested, but real connection impossible without key/server. No bypass, no fake replies. Chatbot work in Monitor stays honestly 0 until bridge runs.

**Problem 20 — Provider/billing errors hidden**
- Meta account reported suspended (billing); app showed "empty reply / network" instead of the real cause.
- Correct way: surface provider's real error plainly; never silent-fallback.

**Problem 21 — Public launch hygiene**
- Personal board relay URL and personal names were in public code; repos mixed web+Android.
- Fixed 2026-12-31: secret/personal scan clean, web/Android split into two repos, MIT, README/CONTRIBUTING, real screenshots, Architecture diagram, good-first-issues, nothing personal in public repos — scan before every public push.

---

## 4. Rules that apply to every fix

1. **Rule No. 1:** full regression before/after every change; if anything previously passing breaks, do not merge/push.
2. **Information, not guardrails** for Leader/Employees. Free will preserved.
3. **No silent fallback/retry.** Clear errors; bounded retry only for transient pre-response 429/503/network.
4. **Keys/tokens masked everywhere** — never in chat, logs, Monitor, manifest, or cloud sync.
5. **Chats in Cloudflare + device, never only on VM.** VM is disposable workspace.
6. **UI locked** (Stitch Final Design 1, composer untouched); web reference, APK native parity.
7. **Nothing is "working/perfect" until user confirms on phone/browser/VM.**
8. **Public repos: nothing personal, scan before push.**

---

## 5. Priority order to fix next

| # | Fix | Why |
|---|---|---|
| 1 | Leader delegation reliably ~90% to Employees, waves by capacity | Core purpose; biggest token saving |
| 2 | Check-once + machine validation + short summaries | Kills repeated-check waste |
| 3 | Stable prompt prefix + history summarising (cache hit high daily) | Token cost + speed |
| 4 | Small-task fast path in code | Small work instant |
| 5 | Backend runs survive refresh/close + SSE resume | Trust: work never lost |
| 6 | Chat↔project binding + message ID dedupe | No mixing, no duplicates |
| 7 | Cloudflare chat sync deploy | History safe across devices |
| 8 | APK parity: backend runs, Monitor, VM, GitHub, OTA secrets | Phone control complete |
| 9 | Monitor evidence loop: who-did-what, repeated checks, cache % | Tune by data, not guess |

**Success looks like:** you give one big task, Leader spawns the right Employees in waves, they do ~90% of the work in parallel with cheap cached tokens and one final check, Monitor proves it, and you get one clean report with preview — fast, honest, and cheap.

---

## 6. Architecture modules are not a closed list

Current modules: DAG Dealer & Splitter (DAG = Directed Acyclic Graph), Guard & Smart Router, Employee Fast/Power/Specialist, Checker & Merger, Shared Context & Semantic Cache, Scoped Workspace & Tool Sandbox, Closed-Loop Monitor & Rebalancer, Targeted Retry-Fix Loop.

If a needed module does not exist yet, the agent working on this project should propose and add it — with its name, purpose, where it connects in the flow, and the problem it solves. New modules stay optional Leader tools, never guardrails, never forced on small tasks. Diagram and docs update with the code.

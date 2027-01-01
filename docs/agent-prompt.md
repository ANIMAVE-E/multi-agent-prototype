I am building Multi Agent, an open-source AI workspace (Web + Android). I talk to one Main Leader agent. The Leader should spawn Employee agents and get the actual work done through them. One API key I add = one Employee, each with its own model, effort, role, persona and context. Employees work in parallel in waves by system capacity. A Monitor shows honestly who did what, tokens cached vs uncached, time and a full detailed log.

Attached is a .md file with everything: what the project is, how it should work, every problem we have faced so far, and the correct way for each. Read it fully first.

What I actually want from you:

The top problems to solve are delegation, repeated checking, token cache and the small-task fast path — in that order — because together they decide whether this system is fast and cheap or slow and wasteful.

1. Delegation: Right now the Leader does most work itself and burns its expensive tokens. I want big work to reliably create Employees and get about 90% of the actual work done by them, batch by batch by capacity, with the Leader planning, assigning, coordinating and reporting. Important: no strict rules or guardrails for the Leader or Employees. We tried that and it made things worse. They get identity plus full information about their functions and access, and they decide. So solve this with information, access and code structure — not instructions that limit their choice.

2. Repeated checking: Agents re-read and re-check the same files again and again, so most time goes in orchestration instead of work. I want check-once at the end, automatic/machine validation where possible, Employees returning short summaries, and the Leader opening full files only when something is actually wrong.

3. Token cache: Most tokens were uncached (one day 1.1M uncached vs 68.7K cached). I want a stable prompt prefix, old history summarised, full files never resent, and cached vs uncached visible per agent in Monitor. No token limit and no fixed maximum agents — efficiency must come from design, not caps.

4. Fast path: Small tasks like "hi" or one small file must answer directly and instantly. No VM, no Employees, no repeated checking. VM/backend only for workspace, files, exec, long or delegation work.

After these, the same file lists the rest: runs surviving refresh/browser close, chat-project binding, message dedupe, Cloudflare chat sync, APK parity. Tell me your order if you disagree with mine, and why.

How I want you to work:

- First tell me what you understood and your plan, in simple words. Then build.
- Keep the UI exactly as it is (locked design, composer card untouched). Web is the reference, Android fully native, never WebView.
- No silent fallback to another model. Clear, honest errors.
- Keys/tokens masked everywhere, never in logs or chat.
- After every change, run full regression: everything that passed before must still pass. A fix that breaks something working is not done.
- Do not call anything working or perfect from tests alone. I will confirm on my phone/browser.
- Where you need a decision from me, ask one clear question with your recommendation. Everywhere else, decide yourself and keep moving.

The interface I want:

Clean, compact, phone-first, tactile — like a well-made hardware control, not a cluttered dashboard. One consistent card system everywhere (Monitor, VM, Employees), constant sizes, smallest alignment/spacing/touch details checked. Chat is the centre: composer card exactly as designed (never touch it), model picker above it, swipe opens the left pane, no hamburger, no bottom floating nav. Output appears in one universal card in chat — diagram, chart, table, code, HTML preview, photo, video — full-scale, tight fit, no extra pills or buttons, sharp at any zoom. Monitor is honest and detailed but organised, never scattered. Desktop web gets its own proper layout, not a stretched mobile view. Light, dark and AMOLED all correct. Every button, dropdown and toggle actually works — nothing decorative, nothing half-done. If you change any UI, show me screenshots at phone width first and wait for my yes.

How optimally I want everything to run:

- Least tokens for the same quality. Quality never drops to save tokens — optimisation means removing waste (repeated checks, resent context, wrong model for the job), not cutting corners.
- Right model and effort for each part: cheap/fast Employees for simple work, powerful only where it matters, effort default Low and raised only when the work needs it.
- Parallel wherever work is independent, waves by capacity, nothing waiting that doesn't need to wait.
- Cache hit high every day, short summaries between agents, one final check, machine validation before model checking.
- Small tasks instant, big tasks visibly progressing — I should always see what is happening, who is doing it, and what it is costing, live in Monitor.
- Fast bridge between phone/browser and backend: persistent stream, heartbeat, resume exactly where it left off, no polling delay, no lost events.

The quality bar:

Perfectly up to the mark means: it works on my phone and laptop in real use, not only in tests. No broken buttons, no disappearing chat, no duplicate messages, no raw code where a diagram should be, no silent failures, no "mostly working". If something is partial or untested, say so plainly before I find it myself. I would rather hear one honest limitation than discover ten hidden ones.

Success for me looks like this: I give one big task, the Leader spawns the right Employees in waves, they do about 90% of the work in parallel with mostly cached tokens and one final check, Monitor proves who did what, and I get one clean report with preview. Fast, honest, cheap.

Backend architecture modules (from my core diagram — use these names and this flow; they are optional tools the Leader may choose, never guardrails):

- DAG Dealer & Splitter — DAG means Directed Acyclic Graph. It breaks big work into small tasks with dependencies, so independent tasks run in parallel waves and dependent tasks wait only for what they need.
- Guard & Smart Router — checks cost/safety and routes each task to the right Employee: fast, powerful, or specialist, with the right model and effort.
- Employee Fast / Power / Specialist — the workers. Each has its own key, model, effort, role, persona and context.
- Checker & Merger — verifies Employee results (machine validation first) and merges them into one clean result for the Leader.
- Shared Context & Semantic Cache — shared memory between agents so context is reused, not resent; this is where token cache savings come from.
- Scoped Workspace & Tool Sandbox — each task works in its own project folder with only the tools/access it needs.
- Closed-Loop Monitor & Rebalancer — watches tokens, time, who-did-what and repeated checks live, and rebalances work when one agent is overloaded or stuck.
- Targeted Retry-Fix Loop — when a check fails, only the failed part is retried/fixed, not the whole job.

Flow: You → Main Leader → DAG Dealer & Splitter → Guard & Smart Router → Employees (parallel waves) → Checker & Merger → Main Final → Final Result, with Shared Context & Semantic Cache, Scoped Workspace & Tool Sandbox, Closed-Loop Monitor & Rebalancer and Targeted Retry-Fix Loop supporting every step.

If any module is missing, weak, or only named but not really working in code, make it real — but keep every module optional for the Leader to choose, never a forced pipeline for small tasks.

Adding new architecture modules:

The modules above are the current architecture, not a closed list. If you see a missing piece — something the architecture does not have yet that would make delegation, checking, caching, routing, monitoring or recovery better — propose it and add it as a new module. For every new module, tell me: its name, what it does, where it connects in the flow, and what problem it solves. Keep it an optional tool the Leader may choose, never a guardrail, and never force it on small tasks. Update the architecture diagram/docs when you add one, so the diagram and the code always match.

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
  `create_employee`, `update_employee`, `site_access`. Employees get
  identity/leader/persona/context/access info and `use_chatbot` (bridge
  server when set; honest unavailable otherwise, never fake replies).
- Voice call with Main: top-right talk pill, only call+mute in pill, white
  call button rotated down = disconnect, shrink to bare icon, live typing,
  Hinglish adaptive endpointing, chat usable during call.
- Persistence: localStorage (agents, keys on device only, chats, picker
  models, test results, Monitor stats, current section).

## Android app (`app/`, React + Capacitor)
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
- Agents have no coding workspace/files/terminal yet.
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
provider backoff only for 429/503/network, secrets masked/never logged;
forkable runs, explicit archive, no auto-prune; sync by sequence-ID
export/import with live/stale state. AWS workspace is a separate final
phase: thin contract/seams ready, workspace honestly unavailable until then.

# Multi Agent — Material Design 3 Android App

Build a native Jetpack Compose Android app matching the attached **Multi Agent** screenshots with crisp Material Design 3 polish, supporting the exact obsidian-dark palette plus an optional light mode toggle, local on-device Room persistence, and real HTTP calls to user-entered AI provider and MCP endpoints.

## User Review & Critical Decisions

> [!IMPORTANT]
> The decisions below reflect your Phase 1 answers and sensible defaults for the skipped question. Review before proceeding.

- **Confirmed — Live User-Entered APIs**: All chat completions, model listing (`/models`), health pings, batch model benchmarks, and MCP connections use real HTTP requests against the Base URLs, API keys, and tokens you enter. No fake AI replies or fabricated call metrics are generated.
- **Confirmed — Local On-Device Storage**: Chats, messages, agent profiles, model test results, MCP server configs, call telemetry logs, and theme preferences are stored locally via Room and DataStore Preferences—no sign-in or cloud database required.
- **Confirmed — Exact Dark Palette + Optional Light Mode**: The app launches in the exact obsidian-black dark theme from your screenshots with pure white primary pill buttons and subtle zinc borders, plus a Dark / Light theme switch inside the navigation drawer settings.
- **Recommended Default (Q4 skipped) — Call Button & Guide Screen**: Tapping the top-right phone button opens an in-app Voice Session bottom sheet backed by Android's built-in speech recognizer and text-to-speech (with proper runtime microphone permission handling), and the **Guide** drawer destination provides concise in-app setup instructions for providers, delegation, MCP servers, and monitoring.

## 1. Overview & Core Concept

- **What It Does**: A mobile orchestration console for managing a **Main Agent (Leader)** and **Employee** agents, chatting directly or via leader-to-employee delegation, benchmarking every model behind each provider endpoint, connecting remote MCP tool servers, and inspecting real-time latency, token usage, and success metrics.
- **Target Audience**: Developers, AI engineers, and power users testing multi-provider LLM endpoints and MCP workflows from Android.
- **Key Value**: One unified, fast, local-first Android workspace that turns raw API endpoints and MCP configs into an interactive, observable agent team.

## 2. User Experience & Visual Design

### Key User Flows

1. **First Launch & Initial Agent Setup**: Opens directly on the **Chat** screen with the navigation drawer accessible from the top-left menu button. Four default agent slots (*Main Agent*, *Agent 1*, *Employee 2*, *Agent 3*) appear in **Employees** in an honest unconfigured state (`0` calls, `0` tokens, *Not configured*) with direct **Settings** actions to paste a real Base URL and API key.
2. **Agent Settings & Batch Model Discovery**: Tapping an agent's gear icon opens **Agent Settings**, where picking a provider auto-fills the Base URL (or supports any custom OpenAI-compatible URL with the amber guidance banner). Users can refresh live models, run a concurrent ping benchmark (up to 6 models in flight with timeout cancellation), inspect **Best overall** and **Fastest reply** highlights, search/filter by status or capability, expand grouped categories (*Fast everyday*, *Light & cheap*, *Best overall*), select a model manually or by tap, choose thinking effort, and save locally.
3. **Chat & Leader Delegation**: Users pick or create a thread from the drawer (**+ New chat**), attach images/documents via Android's zero-permission Photo Picker and Document Picker, type or dictate a message, and send to the active agent (or switch directly to any Employee via the **Open** button or bottom tray). When chatting with the Main Agent and employees are configured, the leader can delegate sub-tasks via tool-calling to employee endpoints and surface the consolidated reply with model attribution.
4. **Employees & Health Verification**: Shows the **Main Agent** card and employee cards with status dots, model badges, optional chatbot bridge URLs, last ping result/latency, and working **Test** (single or test-all), **Open**, **Chatbot link**, and **Settings** actions—plus adding or deleting custom employees.
5. **Monitor Telemetry**: Aggregates real logged HTTP calls from Room into the **Delegation Status** card, the 2x2 KPI grid (*Agents Ready*, *API Calls*, *Tokens Burned*, *Tasks by Main*), the 4-stage pipeline (`You ask → Main → Employees → Result`), and per-agent breakdown cards with animated horizontal progress bars (Efficiency, Tokens, Model tests, Chatbot link, Work split) and a 2-column monospace stat grid.
6. **MCP Connectors**: Displays preset chips (*Code · GitHub*, *Browser*, *Database*, *Files*, *Search*, *Custom HTTP/SSE*) that pre-fill the add-server form, the **Study Lab Board** connector card, an **Import JSON config** parser for `mcpServers` payloads, and a full **Add MCP server** form supporting Streamable HTTP, SSE, and Stdio-via-bridge entries with live HTTP initialize/list-tools testing and masked tokens.
7. **Navigation Drawer & Theme Toggle**: Mirrors the exact drawer layout with *Multi Agent / PROTOTYPE* header, **Chat**, **Employees**, **Monitor**, **MCP**, and **Guide** routes, **CHATS** history with **+ New chat** and thread switching/deletion, and **SETTINGS** with the Dark/Light theme toggle and **Clear saved data** confirmation dialog.

### Visual Identity & Theme

- **Aesthetic Direction**: Utilitarian precision dark studio—stark obsidian canvas, razor-thin tonal borders, pill-shaped primary actions, and technical monospace readouts paired cleanly with geometric sans typography.
- **Color Palette & Mood**:
  - *Dark Theme (Default — matching screenshots)*: True obsidian background (`#000000`), elevated surface cards (`#0E0E10`), composer/input fill (`#141417`), crisp hairline borders (`#222226` / `#2A2A30`), pure white primary buttons/user bubbles (`#FFFFFF` with `#000000` ink), muted zinc secondary text (`#8E8E93` / `#A1A1AA`), and functional semantic accents: emerald green (`#22C55E`) for ready/passed/efficiency, amber (`#F59E0B`) for selected/warning/model-test bars, soft violet (`#A78BFA`) for token usage bars, and coral red (`#EF4444`) for failed/unverified dots.
  - *Light Theme (Optional Toggle)*: Clean M3 high-contrast light mode—pure/off-white background (`#FAFAFB`), crisp white cards (`#FFFFFF`), soft slate borders (`#E4E4E7`), obsidian primary buttons/user bubbles (`#111114` with `#FFFFFF` ink), while preserving the exact same semantic status accents for visual continuity.
- **Typography & Hierarchy**: Bundle **Inter** (clean geometric UI & prose) and **JetBrains Mono** (model IDs, latency chips, token KPIs, JSON config, and pipeline metrics) locally in app font resources, using accessible `sp` scaling and tight uppercase tracking for section headers (`CHATS`, `SETTINGS`, KPI labels).
- **Component Styling & Layout**: Full Material Design 3 scaffolding with edge-to-edge system bar insets, 48dp minimum touch targets on every icon button/chip/action, circular top action buttons (menu/back + call), 20dp–24dp rounded cards with subtle hairline strokes, `ModalNavigationDrawer` (switching to a permanent rail/adaptive max-width layout on expanded screens/tablets), and `ModalBottomSheet` for voice session, chatbot bridge editing, and confirmation flows.
- **Interactive Feedback & Motion**: Material ripples on all tap targets, smooth spring-based expand/collapse for model category groups, animated progress bar fills in **Monitor**, pulsing connection dot during live HTTP requests, inline loading spinners inside Test buttons, snackbars for save/copy/import feedback, and actionable empty states when no chats, MCP servers, or API keys exist yet.

## 3. Key Product Decisions & Trade-Offs

- **Direct Real HTTP Engine (OkHttp + Coroutines + Moshi)**
  - *Chosen Approach*: Use a clean provider adapter supporting OpenAI-compatible (`/models`, `/chat/completions`), Anthropic Messages, and Gemini REST endpoints using the user's configured Base URL and API key, plus MCP JSON-RPC over HTTP/SSE.
  - *Why*: Matches your requirement to talk directly to real user-entered endpoints with accurate latency timing, HTTP status codes (404/429/503/timeout), and token usage counts reported by each server.
  - *Alternatives Considered*: Hardcoded mock replies or a locked cloud backend were skipped because they conflict with your explicit choice.
- **Bounded Concurrent Model Testing**
  - *Chosen Approach*: Dispatch batch model pings via Kotlin Coroutines with a `Semaphore(6)` cap, per-request timeout, and cancellation support.
  - *Why*: Mirrors the screenshot's *"pings every model, 6 at a time"* workflow without exhausting mobile sockets or freezing the UI.
- **Local Room Database + DataStore Preferences**
  - *Chosen Approach*: Store all structured entities (agents, chats, messages, model tests, MCP servers, call logs) in Room with reactive `Flow` streams, and persist the Dark/Light theme flag plus last-selected chat/agent ID in DataStore.
  - *Why*: Offline-ready, instant startup, survives app restarts, and keeps all user keys/history strictly on device.

## 4. Technical Architecture & Data Strategy

### Architecture & Component Diagram

```text
┌──────────────────────────────────────────────────────────────────────┐
│                         Jetpack Compose UI                           │
│  ┌────────────────────────────────────────────────────────────────┐  │
│  │ ModalNavigationDrawer / Adaptive Rail + Theme Toggle (D/L)     │  │
│  │  • ChatScreen          • EmployeesScreen     • MonitorScreen   │  │
│  │  • McpScreen           • AgentSettingsScreen • GuideScreen     │  │
│  │  • VoiceSessionSheet   • ChatbotLinkDialog   • ConfirmDialogs  │  │
│  └──────────────────────────────┬─────────────────────────────────┘  │
└─────────────────────────────────┼────────────────────────────────────┘
                                  │ StateFlow & Events
┌─────────────────────────────────▼────────────────────────────────────┐
│                    ViewModels (Unidirectional State)                 │
│   MainAppViewModel · ChatViewModel · AgentsViewModel · MonitorVM     │
│   McpViewModel · AgentSettingsViewModel (cancelable ping jobs)       │
└─────────────────────────────────┬────────────────────────────────────┘
                                  │ Suspend calls & Flows
┌─────────────────────────────────▼────────────────────────────────────┐
│                       Repository & Domain Layer                      │
│  ┌──────────────────────┐  ┌──────────────────────────────────────┐  │
│  │   Local Repository   │  │      Live HTTP / MCP Service         │  │
│  │ Room DAOs + Flow +   │  │  OkHttpClient (timeouts, no key log) │  │
│  │ DataStore Theme Pref │  │  • OpenAI / Custom /models & /chat   │  │
│  │                      │  │  • Anthropic & Gemini REST adapters  │  │
│  │                      │  │  • Bounded batch model ping runner   │  │
│  │                      │  │  • MCP HTTP/SSE initialize & tools   │  │
│  └──────────┬───────────┘  └──────────────────┬───────────────────┘  │
└─────────────┼─────────────────────────────────┼──────────────────────┘
              ▼                                 ▼
   Local SQLite (Room DB)             User-Entered External Endpoints
   + DataStore Preferences            (AI Providers & Remote MCP Hosts)
```

### Data Model & State

- **AgentProfile**: `id`, `name`, `role` (`Leader` / `Employee`), `iconType`, `provider`, `baseUrl`, `apiKey` (masked in UI), `selectedModel`, `thinkingEffort`, `chatbotLink`, `chatbotVerified`, `isConfigured`, `lastPingPassed`, `lastPingLatencyMs`, `lastActiveAt`, `isDefault`.
- **ModelEntry**: `agentId`, `modelId`, `category` (*Fast everyday*, *Light & cheap*, *Best overall*, *Other*), `description`, `supportsVision`, `testStatus` (`UNTESTED`, `WORKING`, `FAILED`, `TIMEOUT`), `latencyMs`, `errorCode`, `lastTestedAt`.
- **ChatThread & ChatMessage**: Thread metadata (`id`, `title`, `targetAgentId`, `createdAt`, `updatedAt`) and ordered messages (`id`, `threadId`, `senderType`, `agentId`, `modelId`, `content`, `attachmentName`, `attachmentMimeType`, `delegationSummary`, `promptTokens`, `completionTokens`, `latencyMs`, `createdAt`).
- **TelemetryEvent**: Real call log (`id`, `agentId`, `modelId`, `callType`, `success`, `statusCode`, `latencyMs`, `promptTokens`, `completionTokens`, `wasDelegated`, `viaChatbot`, `timestamp`) powering every metric and bar on **Monitor**.
- **McpServerConfig**: `id`, `name`, `transport` (`STREAMABLE_HTTP`, `SSE`, `STDIO_BRIDGE`), `serverUrl`, `stdioCommand`, `bridgeUrl`, `protocolVersion`, `bearerToken` (masked in UI), `headersJson`, `isEnabled`, `connectionStatus`, `discoveredToolsCount`, `lastError`, `lastCheckedAt`.
- **AppPreferences (DataStore)**: `themeMode` (`DARK` default, `LIGHT`), `activeThreadId`, `activeAgentId`.

### Interactive Component & State Mapping

- **Drawer & Navigation**: Navigation Compose routes between *Chat*, *Employees*, *Monitor*, *MCP*, *Guide*, and *AgentSettings(agentId)* with predictive/system back handling. Selecting **Clear saved data** opens a destructive confirmation dialog that wipes Room tables and re-seeds the 4 blank agent slots cleanly.
- **Agent Settings**: Editing Provider auto-fills Base URL and flags unrecognized provider names with the amber OpenAI-compatible notice. Refresh fetches live `/models` into Room. The circular Play button toggles a cancelable coroutine batch pinger (6 concurrent requests max) that streams live status updates, elapsed timer, counts, and highlights straight into UI. Saving commits validated values to Room.
- **Chat Composer**: Attachment button launches zero-permission Photo Picker / Document Picker and displays an attachment chip above the input; mic button requests `RECORD_AUDIO` gracefully or opens system speech recognition; Send validates non-empty input, appends the user message immediately, executes the real HTTP request (with leader-to-employee delegation when enabled and configured), logs a `TelemetryEvent`, and persists the response or clear inline error card.
- **MCP Management**: Preset chips populate form fields without overwriting user-entered URLs silently; JSON import parses and validates `mcpServers` entries with clear error feedback for malformed JSON; Test executes a real MCP `initialize` / `tools/list` request and updates status dot and tool count.

### Privacy & Security Safeguards

- **On-Device Credential Care**: User-entered API keys, Bearer/OAuth tokens, and custom headers are masked in all inputs/cards, never written to Android logs, and never hardcoded in source files or build config. Cloud auto-backup is disabled for the local database and preferences so entered keys stay strictly on the user's device.
- **Safe URL & Request Handling**: Validate user-entered endpoint URLs to accept only valid `http://` or `https://` schemes, display a clear warning if a non-HTTPS remote URL is entered, and enforce finite connect/read timeouts with strict response-size bounds.
- **Injection-Safe Storage & Rendering**: All Room operations use compile-time parameterized queries, incoming JSON payloads are parsed with strict Moshi/org.json models, and chat messages render natively via safe Jetpack Compose `AnnotatedString` styling rather than raw HTML/WebView injection.

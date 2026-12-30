# Multi Agent chat sync (Cloudflare Worker + D1)

Full chats — messages, agent activity trace, artifact metadata — saved on
Cloudflare, so they survive browser/device changes. Not on the VM.
Provider API keys are never synced (client never sends them; the Worker
also scrubs key-like fields server-side).

Why D1 over KV: chats need ordered messages, per-chat replace, tombstones
and since-based pull — relational rows fit; KV would mean whole-blob
rewrites and merge conflicts.

## Deploy (one time, needs your Cloudflare account)

```bash
cd cloudflare-chat
npx wrangler login
npx wrangler d1 create multi-agent-chats
# paste the printed database_id into wrangler.toml
npx wrangler d1 execute multi-agent-chats --remote --file=schema.sql
npx wrangler deploy
```

Wrangler prints the Worker URL, e.g.
`https://multi-agent-chat-sync.<your-subdomain>.workers.dev`.

## Connect the web app

Leader Settings → Workspace card → **Chat sync (Cloudflare)**:
paste the Worker URL, tap **Generate token** (or paste the same token on
every device), Save. Local save stays instant; sync runs in background.
Same token on another device/browser = same chats there.

Auth note: the token is generated on your device and only its SHA-256
hash is stored in D1. Anyone with the token can read/write those chats —
treat it like a password, never share it in chat/screenshots.

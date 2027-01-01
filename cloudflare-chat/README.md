# Multi Agent chat sync (Cloudflare Worker + D1)

Full chats — messages and the agent activity trace — saved on Cloudflare,
so they survive browser/device changes. Not on the VM. (The Worker also
has an artifact-metadata table; the web client does not send artifacts
yet.) Provider API keys are never synced: the client never sends them and
masks key-like text inside messages before upload; the Worker also drops
key-named fields and masks key-shaped values server-side.

Each device numbers new chats from its own random id block, so two
devices on the same token never overwrite each other's new chats. Chats
created before this change (ids 1, 2, 3…) can still collide if two devices
had chats with the same number: sync one device first, or clear the other
device's local chats before connecting it.

Pull uses the server's own timestamp (`synced_at`) as the cursor, so edits
made offline or on a device with a wrong clock still reach the others.
The Worker adds that column itself on databases created before it.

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

/* Multi Agent chat sync — Cloudflare Worker + D1.
   Full chats (messages + activity trace + artifact metadata) sync here,
   NOT on the VM and not only on one device. Provider API keys are never
   accepted: payloads are scrubbed of key-like fields server-side too.
   Auth: per-device Bearer token generated on the device; only its
   SHA-256 hash is stored. First use registers the token (use the same
   token on your other devices to see the same chats). */
const CORS_ORIGINS = [
  'https://multi-agent-prototype.vercel.app',
  'http://localhost:8787', 'http://127.0.0.1:8787',
];
function cors(req) {
  const origin = req.headers.get('Origin') || '';
  const allow = CORS_ORIGINS.includes(origin) ? origin
    : /^https:\/\/multi-agent-prototype-[a-z0-9-]+\.vercel\.app$/.test(origin)
      ? origin : CORS_ORIGINS[0];
  return {
    'Access-Control-Allow-Origin': allow,
    'Access-Control-Allow-Methods': 'GET,POST,OPTIONS',
    'Access-Control-Allow-Headers': 'Authorization,Content-Type',
    'Access-Control-Max-Age': '86400',
  };
}
function json(req, status, body) {
  return new Response(JSON.stringify(body), {
    status, headers: { 'Content-Type': 'application/json', ...cors(req) } });
}
async function sha256Hex(text) {
  const buf = await crypto.subtle.digest('SHA-256',
    new TextEncoder().encode(text));
  return [...new Uint8Array(buf)].map((b) =>
    b.toString(16).padStart(2, '0')).join('');
}
const KEY_FIELD = /^(api_?key|apikey|token|password|secret|authorization|[a-z_]*(token|secret|password|api_?key))$/i;
/* key-shaped values inside text (a key pasted into a chat) are masked too */
const KEY_VALUE = /\b(sk-[A-Za-z0-9_-]{16,}|AIza[A-Za-z0-9_-]{20,}|ghp_[A-Za-z0-9]{20,}|github_pat_[A-Za-z0-9_]{20,}|xox[baprs]-[A-Za-z0-9-]{10,}|AKIA[A-Z0-9]{16})\b/g;
function scrub(value) {
  if (typeof value === 'string') return value.replace(KEY_VALUE, '***');
  if (Array.isArray(value)) return value.map(scrub);
  if (value && typeof value === 'object') {
    const out = {};
    for (const [k, v] of Object.entries(value)) {
      if (KEY_FIELD.test(k)) continue;
      out[k] = scrub(v);
    }
    return out;
  }
  return value;
}
/* Pull cursor uses the SERVER time a row last changed (synced_at), not the
   client's edit time: a device that edited offline, or has a skewed clock,
   would otherwise push rows older than another device's cursor and they
   would never be pulled. Added in place on existing databases. */
let schemaReady = false;
async function ensureSchema(env) {
  if (schemaReady) return;
  try {
    await env.DB.prepare('ALTER TABLE chats ADD COLUMN synced_at INTEGER NOT NULL DEFAULT 0').run();
  } catch (_) { /* column already exists */ }
  schemaReady = true;
}
async function deviceId(req, env) {
  const auth = req.headers.get('Authorization') || '';
  const token = auth.startsWith('Bearer ') ? auth.slice(7).trim() : '';
  if (token.length < 24) return null;
  const hash = await sha256Hex(token);
  await env.DB.prepare(
    'INSERT OR IGNORE INTO devices (token_hash, created_at) VALUES (?, ?)')
    .bind(hash, Date.now()).run();
  return hash;
}
export default {
  async fetch(req, env) {
    const url = new URL(req.url);
    if (req.method === 'OPTIONS') {
      return new Response(null, { status: 204, headers: cors(req) });
    }
    if (url.pathname === '/health') return json(req, 200, { ok: true });
    const device = await deviceId(req, env);
    if (!device) return json(req, 401, { ok: false, error: 'bearer token required (min 24 chars)' });
    await ensureSchema(env);

    if (req.method === 'POST' && url.pathname === '/sync/push') {
      let body;
      try { body = scrub(await req.json()); } catch (_) {
        return json(req, 400, { ok: false, error: 'invalid JSON' });
      }
      if (!body || typeof body !== 'object' || Array.isArray(body)) {
        return json(req, 400, { ok: false, error: 'body must be a JSON object' });
      }
      const chats = (Array.isArray(body.chats) ? body.chats.slice(0, 200) : [])
        .filter((c) => c && typeof c === 'object' && c.id != null && c.id !== '');
      const deleted = Array.isArray(body.deleted) ? body.deleted.slice(0, 200) : [];
      const artifacts = (Array.isArray(body.artifacts) ? body.artifacts.slice(0, 500) : [])
        .filter((a) => a && typeof a === 'object' && a.id != null && a.id !== '');
      const now = Date.now();
      for (const c of chats) {
        const chatId = String(c.id);
        const updated = Number(c.updated) || now;
        const up = await env.DB.prepare(
          `INSERT INTO chats (device, chat_id, agent_id, title, created_at, updated_at, deleted, synced_at)
           VALUES (?, ?, ?, ?, ?, ?, 0, ?)
           ON CONFLICT(device, chat_id) DO UPDATE SET
             agent_id=excluded.agent_id, title=excluded.title,
             updated_at=excluded.updated_at, deleted=0, synced_at=excluded.synced_at
           WHERE excluded.updated_at >= chats.updated_at`)
          .bind(device, chatId, Number(c.agentId) || 1,
            String(c.title || '').slice(0, 200),
            Number(c.created) || now, updated, now).run();
        /* stale copy (older than what is stored, e.g. a chat deleted or
           edited on another device): keep the stored messages untouched */
        if (up && up.meta && up.meta.changes === 0) continue;
        const msgs = Array.isArray(c.messages) ? c.messages.slice(0, 2000) : [];
        await env.DB.prepare('DELETE FROM messages WHERE device=? AND chat_id=?')
          .bind(device, chatId).run();
        for (let i = 0; i < msgs.length; i++) {
          const m = msgs[i];
          if (!m || (m.role !== 'user' && m.role !== 'assistant')) continue;
          await env.DB.prepare(
            'INSERT INTO messages (device, chat_id, seq, role, content, model) VALUES (?, ?, ?, ?, ?, ?)')
            .bind(device, chatId, i, m.role,
              String(m.content || '').slice(0, 200000),
              String(m.model || '').slice(0, 120)).run();
        }
        const acts = Array.isArray(c.activities) ? c.activities.slice(-200) : [];
        await env.DB.prepare('DELETE FROM activity WHERE device=? AND chat_id=?')
          .bind(device, chatId).run();
        for (let i = 0; i < acts.length; i++) {
          const a = acts[i];
          await env.DB.prepare(
            'INSERT INTO activity (device, chat_id, idx, actor, label, done, at, at_msg) VALUES (?, ?, ?, ?, ?, ?, ?, ?)')
            .bind(device, chatId, i, String(a.actor || '').slice(0, 80),
              String(a.label || '').slice(0, 300), a.done ? 1 : 0,
              Number(a.at) || 0, Number(a.atMsg) || 0).run();
        }
      }
      for (const id of deleted) {
        await env.DB.prepare(
          `INSERT INTO chats (device, chat_id, agent_id, title, created_at, updated_at, deleted, synced_at)
           VALUES (?, ?, 1, '', ?, ?, 1, ?)
           ON CONFLICT(device, chat_id) DO UPDATE SET deleted=1,
             updated_at=excluded.updated_at, synced_at=excluded.synced_at`)
          .bind(device, String(id), now, now, now).run();
        await env.DB.prepare('DELETE FROM messages WHERE device=? AND chat_id=?')
          .bind(device, String(id)).run();
        await env.DB.prepare('DELETE FROM activity WHERE device=? AND chat_id=?')
          .bind(device, String(id)).run();
      }
      for (const a of artifacts) {
        await env.DB.prepare(
          `INSERT INTO artifacts (device, art_id, chat_id, kind, title, created_at)
           VALUES (?, ?, ?, ?, ?, ?)
           ON CONFLICT(device, art_id) DO UPDATE SET kind=excluded.kind, title=excluded.title`)
          .bind(device, String(a.id), String(a.chatId || ''),
            String(a.kind || '').slice(0, 40),
            String(a.title || '').slice(0, 200), Number(a.at) || now).run();
      }
      return json(req, 200, { ok: true, pushed: chats.length,
        deleted: deleted.length, artifacts: artifacts.length, at: now });
    }

    if (req.method === 'GET' && url.pathname === '/sync/pull') {
      const since = Math.max(0, Number(url.searchParams.get('since')) || 0);
      const chatRows = (await env.DB.prepare(
        'SELECT * FROM chats WHERE device=? AND synced_at>=? ORDER BY updated_at')
        .bind(device, since).all()).results || [];
      const chats = [];
      for (const c of chatRows) {
        if (c.deleted) {
          chats.push({ id: isNaN(Number(c.chat_id)) ? c.chat_id : Number(c.chat_id),
            deleted: true, updated: c.updated_at });
          continue;
        }
        const msgs = (await env.DB.prepare(
          'SELECT seq, role, content, model FROM messages WHERE device=? AND chat_id=? ORDER BY seq')
          .bind(device, c.chat_id).all()).results || [];
        const acts = (await env.DB.prepare(
          'SELECT actor, label, done, at, at_msg FROM activity WHERE device=? AND chat_id=? ORDER BY idx')
          .bind(device, c.chat_id).all()).results || [];
        chats.push({
          id: isNaN(Number(c.chat_id)) ? c.chat_id : Number(c.chat_id),
          agentId: c.agent_id, title: c.title,
          created: c.created_at, updated: c.updated_at,
          messages: msgs.map((m) => ({ role: m.role, content: m.content, model: m.model })),
          activities: acts.map((a) => ({ actor: a.actor, label: a.label,
            done: !!a.done, at: a.at, atMsg: a.at_msg })),
        });
      }
      const artRows = (await env.DB.prepare(
        'SELECT * FROM artifacts WHERE device=?').bind(device).all()).results || [];
      return json(req, 200, { ok: true, chats,
        artifacts: artRows.map((a) => ({ id: a.art_id, chatId: a.chat_id,
          kind: a.kind, title: a.title, at: a.created_at })),
        at: Date.now() });
    }
    return json(req, 404, { ok: false, error: 'not found' });
  },
};

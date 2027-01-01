// Cloudflare chat-sync Worker tests with an in-memory D1 shim.
// Run: node tests/cloudflare-chat.test.mjs
import worker from '../cloudflare-chat/worker.js';
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
const here = path.dirname(fileURLToPath(import.meta.url));
let pass = 0, fail = 0;
const check = (n, c, d = '') => { if (c) { pass++; console.log('PASS ' + n); }
  else { fail++; console.log('FAIL ' + n + (d ? ' — ' + d : '')); } };

/* Minimal D1 shim for the exact statements worker.js uses */
function mockD1() {
  let altered = false;
  const devices = new Map(), chats = new Map(), messages = [], activity = [], artifacts = new Map();
  const key = (d, c) => d + '|' + c;
  function stmt(sql) {
    return { args: [], bind(...a) { this.args = a; return this; },
      async run() {
        const a = this.args;
        if (sql.startsWith('INSERT OR IGNORE INTO devices')) devices.set(a[0], a[1]);
        else if (sql.startsWith('ALTER TABLE chats ADD COLUMN synced_at')) {
          if (altered) throw new Error('duplicate column name: synced_at');
          altered = true;
        } else if (sql.includes('INSERT INTO chats') && sql.includes('VALUES (?, ?, ?, ?, ?, ?, 0, ?)')) {
          const k = key(a[0], a[1]), old = chats.get(k);
          if (old && a[5] < old.updated_at) return { success: true, meta: { changes: 0 } };
          chats.set(k, { device: a[0], chat_id: a[1],
            agent_id: a[2], title: a[3], created_at: a[4], updated_at: a[5], deleted: 0, synced_at: a[6] });
        } else if (sql.includes('INSERT INTO chats')) {
          const k = key(a[0], a[1]), old = chats.get(k) || { device: a[0], chat_id: a[1], agent_id: 1, title: '', created_at: a[2] };
          chats.set(k, { ...old, updated_at: a[3], deleted: 1, synced_at: a[4] });
        } else if (sql.startsWith('DELETE FROM messages')) {
          for (let i = messages.length - 1; i >= 0; i--)
            if (messages[i].device === a[0] && messages[i].chat_id === a[1]) messages.splice(i, 1);
        } else if (sql.startsWith('DELETE FROM activity')) {
          for (let i = activity.length - 1; i >= 0; i--)
            if (activity[i].device === a[0] && activity[i].chat_id === a[1]) activity.splice(i, 1);
        } else if (sql.startsWith('INSERT INTO messages')) {
          messages.push({ device: a[0], chat_id: a[1], seq: a[2], role: a[3], content: a[4], model: a[5] });
        } else if (sql.startsWith('INSERT INTO activity')) {
          activity.push({ device: a[0], chat_id: a[1], idx: a[2], actor: a[3], label: a[4], done: a[5], at: a[6], at_msg: a[7] });
        } else if (sql.startsWith('INSERT INTO artifacts')) {
          artifacts.set(key(a[0], a[1]), { device: a[0], art_id: a[1], chat_id: a[2], kind: a[3], title: a[4], created_at: a[5] });
        } else throw new Error('unhandled SQL: ' + sql.slice(0, 80));
        return { success: true, meta: { changes: 1 } };
      },
      async all() {
        const a = this.args;
        if (sql.includes('FROM chats')) return { results: [...chats.values()]
          .filter((c) => c.device === a[0] && (c.synced_at || 0) >= a[1])
          .sort((x, y) => x.updated_at - y.updated_at) };
        if (sql.includes('FROM messages')) return { results: messages
          .filter((m) => m.device === a[0] && m.chat_id === a[1]).sort((x, y) => x.seq - y.seq) };
        if (sql.includes('FROM activity')) return { results: activity
          .filter((m) => m.device === a[0] && m.chat_id === a[1]).sort((x, y) => x.idx - y.idx) };
        if (sql.includes('FROM artifacts')) return { results: [...artifacts.values()]
          .filter((m) => m.device === a[0]) };
        throw new Error('unhandled SQL: ' + sql.slice(0, 80));
      } };
  }
  return { prepare: stmt, _state: { devices, chats, messages, activity, artifacts } };
}
const env = { DB: mockD1() };
const TOKEN = 'device-token-0123456789abcdef0123456789';
const req = (method, p, body, token = TOKEN) => new Request('https://sync.example' + p, {
  method, headers: { Origin: 'https://multi-agent-prototype.vercel.app',
    ...(token ? { Authorization: 'Bearer ' + token } : {}),
    'Content-Type': 'application/json' },
  body: body ? JSON.stringify(body) : undefined });

let r = await worker.fetch(req('GET', '/health', null, null), env);
check('health public', r.status === 200);
r = await worker.fetch(req('GET', '/sync/pull', null, null), env);
check('auth required', r.status === 401);
r = await worker.fetch(new Request('https://sync.example/sync/push', { method: 'OPTIONS',
  headers: { Origin: 'https://multi-agent-prototype.vercel.app' } }), env);
check('CORS preflight Vercel origin',
  r.headers.get('access-control-allow-origin') === 'https://multi-agent-prototype.vercel.app');

const SECRET = 'sk-proj-SHOULD-NEVER-SYNC-0123456789';
r = await worker.fetch(req('POST', '/sync/push', {
  chats: [{ id: 7, agentId: 1, title: 'DemoSite', created: 1, updated: 100,
    apiKey: SECRET,
    messages: [{ role: 'user', content: 'hi' },
      { role: 'assistant', content: 'hello', model: 'm1', apiKey: SECRET }],
    activities: [{ actor: 'Demo-Menu', label: 'workspace_files', done: true, at: 5, atMsg: 2 }] }],
  artifacts: [{ id: 'art-1', chatId: 7, kind: 'html', title: 'index.html', at: 9 }],
}), env);
check('push ok', r.status === 200, await r.clone().text());
const stateJson = JSON.stringify([...env.DB._state.chats.values()])
  + JSON.stringify(env.DB._state.messages);
check('provider key never stored', !stateJson.includes(SECRET));
check('token stored hashed only',
  ![...env.DB._state.devices.keys()].includes(TOKEN)
  && [...env.DB._state.devices.keys()][0].length === 64);

r = await worker.fetch(req('GET', '/sync/pull?since=0'), env);
let j = await r.json();
check('pull returns chat+messages+activity+artifact',
  j.chats.length === 1 && j.chats[0].messages.length === 2
  && j.chats[0].activities[0].actor === 'Demo-Menu'
  && j.artifacts[0].title === 'index.html', JSON.stringify(j).slice(0, 300));
r = await worker.fetch(req('GET', '/sync/pull?since=9999999999999'), env);
j = await r.json();
check('pull since filters', j.chats.length === 0);
/* other device token sees nothing */
r = await worker.fetch(req('GET', '/sync/pull?since=0', null,
  'other-token-0123456789abcdef0123456789'), env);
j = await r.json();
check('device isolation', j.chats.length === 0);
/* tombstone */
r = await worker.fetch(req('POST', '/sync/push', { chats: [], deleted: [7] }), env);
check('delete push ok', r.status === 200);
r = await worker.fetch(req('GET', '/sync/pull?since=0'), env);
j = await r.json();
check('tombstone pulled, messages gone',
  j.chats.length === 1 && j.chats[0].deleted === true
  && env.DB._state.messages.length === 0);
/* stale push (older updated time, e.g. a device that was offline) must not
   overwrite the newer stored messages */
r = await worker.fetch(req('POST', '/sync/push', { chats: [{ id: 8, agentId: 1,
  title: 'New', created: 1, updated: 500,
  messages: [{ role: 'user', content: 'newest' }] }] }), env);
r = await worker.fetch(req('POST', '/sync/push', { chats: [{ id: 8, agentId: 1,
  title: 'Old', created: 1, updated: 200,
  messages: [{ role: 'user', content: 'stale' }] }] }), env);
check('stale push keeps newer messages', r.status === 200
  && env.DB._state.messages.filter((m) => m.chat_id === '8').map((m) => m.content).join() === 'newest',
  JSON.stringify(env.DB._state.messages));
/* pull cursor is server time: a chat edited offline long ago (old updated
   time) but pushed now is still pulled by a device whose cursor is newer */
const cursor = Date.now() - 1000;
r = await worker.fetch(req('POST', '/sync/push', { chats: [{ id: 9, agentId: 1,
  title: 'Offline edit', created: 1, updated: 50,
  messages: [{ role: 'user', content: 'made offline' }] }] }), env);
r = await worker.fetch(req('GET', '/sync/pull?since=' + cursor), env);
j = await r.json();
check('offline edit pulled past newer cursor', j.chats.some((c) => c.id === 9), JSON.stringify(j).slice(0, 300));
r = await worker.fetch(new Request('https://sync.example/sync/push', { method: 'POST',
  headers: { Authorization: 'Bearer ' + TOKEN, 'Content-Type': 'application/json' }, body: 'null' }), env);
check('null body is 400 not 500', r.status === 400);
r = await worker.fetch(req('POST', '/sync/push', { chats: [null, { id: 10, updated: 1 }] }), env);
check('null chat entry skipped', r.status === 200);
/* web client wiring */
const html = fs.readFileSync(path.join(here, '..', 'index.html'), 'utf8');
for (const s of ['Chat sync (Cloudflare)', 'csUrl', 'csGen', '/sync/push',
  '/sync/pull', 'multi-agent-chat-sync', '__chatSync'])
  check('web wired: ' + s, html.includes(s));
check('client payload has no agents/keys',
  !/payload=\{chats:chatThreads\.map[\s\S]{0,400}apiKey/.test(html));
console.log(fail ? fail + ' FAIL' : 'ALL PASS');
console.log(pass + ' PASS, ' + fail + ' FAIL');
process.exit(fail ? 1 : 0);

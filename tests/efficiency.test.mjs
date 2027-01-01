// Efficiency tests (backend runner): delegation routing, short Employee replies,
// read dedupe, machine validation, context compaction, cached-token accounting,
// Anthropic cache markers, stable prompt prefix.
// Run: node tests/efficiency.test.mjs
import { spawn } from 'node:child_process';
import http from 'node:http';
import fs from 'node:fs';
import os from 'node:os';
import path from 'node:path';
import net from 'node:net';
import { fileURLToPath } from 'node:url';

const here = path.dirname(fileURLToPath(import.meta.url));
const serverJs = path.join(here, '..', 'workspace-server', 'server.js');
const TOKEN = 'test-token-' + Math.random().toString(36).slice(2);
const root = fs.mkdtempSync(path.join(os.tmpdir(), 'ma-eff-'));
let pass = 0, fail = 0;
function check(name, cond, detail = '') {
  if (cond) { pass++; console.log(`PASS ${name}`); }
  else { fail++; console.log(`FAIL ${name}${detail ? ' — ' + detail : ''}`); }
}
const freePort = () => new Promise((resolve) => {
  const s = net.createServer();
  s.listen(0, '127.0.0.1', () => { const p = s.address().port; s.close(() => resolve(p)); });
});
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));

/* ---- scripted mock provider (OpenAI-style + Anthropic /messages) ---- */
const seen = { systems: [], anthropic: [] };
const toolMsgs = (msgs) => msgs.filter((m) => m.role === 'tool');
const lastTool = (msgs) => { const t = toolMsgs(msgs); return t.length ? t[t.length - 1].content : ''; };
const call = (id, name, args) => ({ role: 'assistant', content: null,
  tool_calls: [{ id, type: 'function', function: { name, arguments: JSON.stringify(args) } }] });
const scripts = {
  'eff-leader'(msgs) {
    const n = toolMsgs(msgs).length;
    if (n === 0) return call('p1', 'run_pipeline', { cards: ['A', 'B', 'C'].map((x) => (
      { id: x, title: 'card ' + x, task: 'CARD-' + x, role: 'Builder', model: 'eff-emp' })) });
    if (n === 1) return call('r1', 'read_result', { id: 'res-1', length: 60 });
    if (n === 2) return call('s1', 'run_status', {});
    return { role: 'assistant', content: 'leader done' };
  },
  'eff-emp'(msgs) {
    const first = (msgs.find((m) => m.role === 'user') || {}).content || '';
    const x = first.replace('CARD-', '');
    const n = toolMsgs(msgs).length;
    if (n === 0) return call('w' + x, 'workspace_files',
      { action: 'write', projectId: 'eff', path: x + '.txt', content: 'data ' + x });
    if (n === 1) return call('v' + x, 'validate_project', { projectId: 'eff', paths: [x + '.txt'] });
    return { role: 'assistant', content: ('detail ' + x + ' ').repeat(1000) };
  },
  'eff-files'(msgs) {
    const n = toolMsgs(msgs).length;
    const F = { projectId: 'effr', path: 'a.txt' };
    if (n === 0) return call('f0', 'workspace_files', { action: 'write', ...F, content: 'hello' });
    if (n === 1) return call('f1', 'workspace_files', { action: 'read', ...F });
    if (n === 2) return call('f2', 'workspace_files', { action: 'read', ...F, force: true });
    if (n === 3) return call('f3', 'workspace_exec', { projectId: 'effr', command: 'echo changed > a.txt' });
    if (n === 4) return call('f4', 'workspace_files', { action: 'read', ...F });
    return { role: 'assistant', content: 'files done' };
  },
  'eff-validate'(msgs) {
    const n = toolMsgs(msgs).length;
    if (n === 0) return call('v0', 'validate_project', { projectId: 'effv' });
    return { role: 'assistant', content: 'validated' };
  },
  'eff-long'(msgs) {
    const n = toolMsgs(msgs).length;
    if (n < 22) return call('l' + n, 'workspace_exec',
      { projectId: 'effl', command: `head -c 9000 /dev/zero | tr '\\0' 'a'; echo ${n}` });
    return { role: 'assistant', content: 'long done' };
  },
  'eff-cache'() { return { role: 'assistant', content: 'cache ok' }; },
  'eff-checker'(msgs) {
    const n = toolMsgs(msgs).length;
    if (n === 0) return call('c0', 'run_pipeline', { cards: [
      { id: 'A', title: 'build data', task: 'CARD-CHECK', agent: 'Coder', model: 'eff-coder',
        projectId: 'effc', check: true },
      { id: 'B', title: 'use data', task: 'CARD-DEP', agent: 'Coder', dependsOn: ['A'] },
      { id: 'C', title: 'unchecked', task: 'CARD-PLAIN', agent: 'Coder' }] });
    return { role: 'assistant', content: 'checker done' };
  },
  'eff-coder'(msgs) {
    const first = (msgs.find((m) => m.role === 'user') || {}).content || '';
    const n = toolMsgs(msgs).length;
    const W = (id, f, content) => call(id, 'workspace_files', { action: 'write', projectId: 'effc', path: f, content });
    if (first.includes('machine check of the project found')) {
      if (n === 0) return W('x0', 'bad.json', '{"fixed":true}');
      if (n === 1) return W('x1', 'fixtask.txt', first);
      return { role: 'assistant', content: 'fixed bad.json' };
    }
    if (first.includes('CARD-CHECK')) {
      if (n === 0) return W('a0', 'good.json', '{"a":1}');
      if (n === 1) return W('a1', 'bad.json', '{"a":');
      return { role: 'assistant', content: 'wrote data files' };
    }
    if (first.includes('CARD-DEP')) {
      if (n === 0) return W('b0', 'saw.txt', first);
      return { role: 'assistant', content: 'used data' };
    }
    if (n === 0) return W('p0', 'plain.json', '{"broken":');
    return { role: 'assistant', content: 'plain done' };
  },
};
const provider = http.createServer((req, res) => {
  let raw = '';
  req.on('data', (c) => raw += c);
  req.on('end', () => {
    const body = JSON.parse(raw || '{}');
    if (req.url.endsWith('/messages')) { // Anthropic wire format
      seen.anthropic.push(body);
      res.writeHead(200, { 'Content-Type': 'application/json' });
      return res.end(JSON.stringify({ content: [{ type: 'text', text: 'anthropic ok' }],
        usage: { input_tokens: 50, cache_read_input_tokens: 900,
          cache_creation_input_tokens: 50, output_tokens: 10 } }));
    }
    const msgs = body.messages || [];
    if (msgs[0] && msgs[0].role === 'system') seen.systems.push({ model: body.model, text: msgs[0].content });
    const script = scripts[body.model] || (() => ({ role: 'assistant', content: 'ok' }));
    res.writeHead(200, { 'Content-Type': 'application/json' });
    res.end(JSON.stringify({ choices: [{ message: script(msgs.slice(1)) }],
      usage: { prompt_tokens: 1000, completion_tokens: 20,
        prompt_tokens_details: { cached_tokens: 800 } } }));
  });
});
const providerPort = await freePort();
await new Promise((r) => provider.listen(providerPort, '127.0.0.1', r));

const port = await freePort();
const base = `http://127.0.0.1:${port}`;
const child = spawn(process.execPath, [serverJs], {
  env: { ...process.env, WORKSPACE_TOKEN: TOKEN, WORKSPACE_PORT: String(port),
    WORKSPACE_HOST: '127.0.0.1', WORKSPACE_ROOT: root, WORKSPACE_PORT_BASE: '18700',
    WORKSPACE_DOCKER: 'off' },
  stdio: ['ignore', 'pipe', 'pipe'],
});
let serverLog = '';
child.stdout.on('data', (d) => serverLog += d);
child.stderr.on('data', (d) => serverLog += d);
async function req(method, p, body) {
  const res = await fetch(base + p, { method,
    headers: { Authorization: `Bearer ${TOKEN}`,
      ...(body !== undefined ? { 'Content-Type': 'application/json' } : {}) },
    body: body !== undefined ? JSON.stringify(body) : undefined });
  const text = await res.text();
  let json = null; try { json = JSON.parse(text); } catch (_) {}
  return { status: res.status, json, text };
}
const agent = (model, extra = {}) => ({ id: 1, name: 'Main Agent', leader: true, provider: 'Custom',
  baseUrl: `http://127.0.0.1:${providerPort}/v1`, apiKey: 'sk-test-key-0123456789',
  kind: 'openai', model, effort: 'Low', ...extra });
async function runAndWait(userText, agents, limit = 200) {
  const r = await req('POST', '/runs', { userText, agentId: 1, agents });
  if (r.status !== 201) throw new Error('run rejected: ' + r.text.slice(0, 200));
  const id = r.json.run.id;
  let run = null;
  for (let i = 0; i < limit; i++) {
    await sleep(150);
    run = (await req('GET', `/runs/${id}?since=0`)).json.run;
    if (['done', 'failed', 'cancelled'].includes(run.status)) break;
  }
  const saved = JSON.parse(fs.readFileSync(path.join(root, '.vm-log', 'runs', id + '.json'), 'utf8'));
  return { id, run, saved };
}
const toolResult = (saved, id) => {
  const m = saved.messages.find((x) => x.role === 'tool' && x.tool_call_id === id);
  return m ? m.content : '';
};

try {
  for (let i = 0; i < 50; i++) {
    try { const r = await fetch(base + '/health'); if (r.ok) break; } catch (_) {}
    await sleep(200);
  }

  /* 1. delegation: unassigned pipeline cards go to Employees, not the Leader */
  await req('POST', '/projects', { id: 'eff' });
  let { run, saved } = await runAndWait('Build three parts', [agent('eff-leader')]);
  check('delegation run finished', run.status === 'done', run.status + ' ' + (run.error || ''));
  const emps = run.agents.filter((a) => !a.leader);
  const slots = Math.max(1, Math.min(8, os.cpus().length || 4));
  check('employees created for the cards (by capacity)', emps.length === Math.min(3, slots),
    emps.length + ' employees, slots ' + slots);
  check('employees carry the role/model the card named', emps.every((e) => e.role === 'Builder' && e.model === 'eff-emp'));
  check('every card produced its file', ['A', 'B', 'C'].every((x) =>
    fs.existsSync(path.join(root, 'eff', x + '.txt'))));
  const st = JSON.parse(toolResult(saved, 's1'));
  check('run_status: employees did most tool calls', st.whoDidWhat.employeeToolCallsPct >= 60,
    JSON.stringify(st.whoDidWhat));
  check('run_status: leader made only planning calls', st.agents.find((a) => a.leader).toolCalls <= 3);
  check('run_status reports cached vs uncached tokens', st.agents.some((a) =>
    a.tokensCached > 0 && a.tokensUncached > 0 && a.tokensCached + a.tokensUncached === a.tokensIn), JSON.stringify(st.agents[0]));
  check('run_status reports capacity', st.capacity && st.capacity.parallelSlots === slots);

  /* 2. short Employee replies: long text stored, summary returned */
  const pipe = toolResult(saved, 'p1');
  check('Leader got short summaries, not 3 x 6000 chars', pipe.length < 3 * 2600 + 600, 'len ' + pipe.length);
  check('summary points to read_result', /read_result \{id:"res-\d"\}/.test(pipe));
  check('full replies are stored on the run', Object.keys(saved.results || {}).length === 3
    && Object.values(saved.results).every((r) => r.chars >= 6000));
  const rr = toolResult(saved, 'r1');
  check('read_result opens a slice of the stored reply', /^detail [ABC] detail/.test(rr) && /more chars/.test(rr), rr.slice(0, 120));

  /* 3. read dedupe: unchanged file is not resent; changed file is */
  await req('POST', '/projects', { id: 'effr' });
  ({ run, saved } = await runAndWait('file dance', [agent('eff-files')]));
  check('file run finished', run.status === 'done', run.status + ' ' + (run.error || ''));
  const unchanged = JSON.parse(toolResult(saved, 'f1'));
  check('re-read of an unchanged file returns a short note', unchanged.unchanged === true && !('content' in unchanged)
    && /you wrote it/.test(unchanged.note));
  check('force:true still returns the content', JSON.parse(toolResult(saved, 'f2')).content === 'hello');
  const changed = JSON.parse(toolResult(saved, 'f4'));
  check('a changed file is sent in full', changed.content === 'changed\n' && !changed.unchanged);
  check('avoided reads are counted on the run', saved.stats && saved.stats.readsAvoided === 1, JSON.stringify(saved.stats));

  /* 4. machine validation: failures named, nothing executed */
  const V = path.join(root, 'effv');
  fs.mkdirSync(V, { recursive: true });
  await req('POST', '/projects', { id: 'effv' });
  const w = (f, c) => fs.writeFileSync(path.join(V, f), c);
  w('good.js', 'const a = 1;\nconsole.log(a);\n');
  w('bad.js', 'const = ;\n');
  w('evil.js', "require('fs').writeFileSync(require('path').join(__dirname,'PWNED'),'x');\n");
  w('good.json', '{"a":1}');
  w('bad.json', '{"a":');
  w('good.html', '<!doctype html><html><head><title>t</title><style>a{color:red}</style></head><body><p>x<p>y<ul><li>1<li>2</ul><script>var a=1;</script></body></html>');
  w('bad.html', '<html><body><div><span>oops</div></body></html>');
  w('badscript.html', '<html><body><script>var = ;</script></body></html>');
  w('bad.css', 'a { color: red;');
  w('good.css', 'a { color: red; } /* } */');
  w('notes.md', '# hello');
  ({ run, saved } = await runAndWait('validate', [agent('eff-validate')]));
  const v = JSON.parse(toolResult(saved, 'v0'));
  const failedNames = (v.failed || []).map((f) => f.path).sort();
  check('validate_project names exactly the broken files',
    JSON.stringify(failedNames) === JSON.stringify(['bad.css', 'bad.html', 'bad.js', 'bad.json', 'badscript.html']),
    JSON.stringify(failedNames));
  check('validate_project: good files pass', !failedNames.includes('good.js') && !failedNames.includes('good.html')
    && !failedNames.includes('good.css') && !failedNames.includes('good.json') && !failedNames.includes('evil.js'));
  check('validate_project executes nothing', !fs.existsSync(path.join(V, 'PWNED')));
  check('validate_project gives a digest with shas', v.digest.some((d) => d.path === 'good.js' && /^[0-9a-f]{10}$/.test(d.sha))
    && v.digest.some((d) => d.path === 'notes.md'));
  check('validate_project ok=false when something fails', v.ok === false && v.checked >= 9);

  /* 5. context compaction keeps the prefix stable and re-reads possible */
  await req('POST', '/projects', { id: 'effl' });
  ({ run, saved } = await runAndWait('long work', [agent('eff-long')], 300));
  check('long run finished', run.status === 'done', run.status + ' ' + (run.error || ''));
  check('old tool results were compacted in a batch', run.events.some((e) => e.type === 'context_compacted'));
  const results = saved.messages.filter((m) => m.role === 'tool');
  const compacted = results.filter((m) => m.content.includes('…[compacted: '));
  check('compacted results keep head and tail', compacted.length > 0 && compacted.every((m) => m.content.length < 1200));
  check('the newest 12 results stay verbatim', results.slice(-12).every((m) => !m.content.includes('…[compacted: ')));
  check('compaction is batched, not every round',
    run.events.filter((e) => e.type === 'context_compacted').length <= 3,
    String(run.events.filter((e) => e.type === 'context_compacted').length));

  /* 6. cached-token accounting + event data */
  const calls = run.events.filter((e) => e.type === 'model_call' && e.data && e.data.status === 'ok');
  check('model_call events carry tokCached', calls.length > 0 && calls.every((e) => e.data.tokCached === 800 && e.data.tokIn === 1000));
  check('run usage keeps cached tokens', run.usage['Main Agent'] && run.usage['Main Agent'].tokCached === 800 * calls.length);

  /* 7. Anthropic: cache markers + full-prompt token accounting */
  ({ run, saved } = await runAndWait('hello', [agent('claude-test', { kind: 'anthropic',
    baseUrl: `http://127.0.0.1:${providerPort}/v1`, provider: 'Anthropic Claude' })]));
  const ab = seen.anthropic[0] || {};
  check('Anthropic system prompt carries a cache marker',
    Array.isArray(ab.system) && ab.system[0].cache_control && ab.system[0].cache_control.type === 'ephemeral');
  const lastMsg = ab.messages && ab.messages[ab.messages.length - 1];
  check('Anthropic newest message carries a cache marker',
    lastMsg && Array.isArray(lastMsg.content) && lastMsg.content.some((b) => b.cache_control));
  check('Anthropic last tool definition carries a cache marker',
    Array.isArray(ab.tools) && ab.tools.length > 3 && !!ab.tools[ab.tools.length - 1].cache_control
    && !ab.tools[0].cache_control);
  check('Anthropic usage: tokIn is the full prompt (input + cache read + write)',
    run.usage['Main Agent'] && run.usage['Main Agent'].tokIn === 1000 && run.usage['Main Agent'].tokCached === 900,
    JSON.stringify(run.usage));
  check('stored history never holds cache markers', !JSON.stringify(saved.messages).includes('cache_control'));

  /* 7b. optional machine check + targeted fix; dependency summaries */
  await req('POST', '/projects', { id: 'effc' });
  ({ run, saved } = await runAndWait('checked pipeline', [agent('eff-checker')], 300));
  check('checked pipeline finished', run.status === 'done', run.status + ' ' + (run.error || ''));
  const C = path.join(root, 'effc');
  check('the failing file was fixed by the same employee',
    JSON.parse(fs.readFileSync(path.join(C, 'bad.json'), 'utf8')).fixed === true);
  const fixTask = fs.readFileSync(path.join(C, 'fixtask.txt'), 'utf8');
  check('only the failing file went back, not the good one',
    fixTask.includes('bad.json') && !fixTask.includes('good.json'), fixTask.slice(0, 200));
  const checks = run.events.filter((e) => e.type === 'pipeline_check');
  check('check and fix are logged for the Monitor', checks.length === 2
    && /1 file\(s\) failed/.test(checks[0].detail) && /passed after 1 targeted fix/.test(checks[1].detail),
    JSON.stringify(checks.map((e) => e.detail)));
  const pr = toolResult(saved, 'c0');
  check('the Leader only sees the verdict, not the files', /machine check passed after 1 targeted fix round/.test(pr));
  check('a card without check:true is never validated (no fix, no model re-read)',
    fs.readFileSync(path.join(C, 'plain.json'), 'utf8') === '{"broken":' && !/plain[^\n]*machine check/i.test(pr.split('## C')[1] || ''));
  const saw = fs.readFileSync(path.join(C, 'saw.txt'), 'utf8');
  check('a dependent card receives its dependency\'s short result',
    saw.includes('Results of the cards this one builds on') && saw.includes('A (build data)') && saw.includes('wrote data files'), saw.slice(0, 200));

  /* 8. stable prefix: only the tail of the system prompt differs between runs */
  const sysA = seen.systems.find((s) => s.model === 'eff-cache');
  await runAndWait('first', [agent('eff-cache')]);
  await runAndWait('second', [agent('eff-cache'), { id: 2, name: 'Zed', leader: false, provider: 'Custom',
    baseUrl: `http://127.0.0.1:${providerPort}/v1`, apiKey: 'sk-test-key-0123456789',
    kind: 'openai', model: 'eff-cache', effort: 'Low' }]);
  const sys = seen.systems.filter((s) => s.model === 'eff-cache').map((s) => s.text);
  const cut = sys[0].indexOf('Current team');
  check('system prompt has a stable part before the run-specific part', cut > 500 && sys[1].indexOf('Current team') === cut);
  check('stable part is byte-identical across runs with different teams', sys[0].slice(0, cut) === sys[1].slice(0, cut));
  check('facts about cost/capacity are given as information',
    /stays in your context and is sent again on every later round/.test(sys[0]) && /run_status/.test(sys[0]));
  check('no keys in the prompt', !sys.join('\n').includes('sk-test-key'));
  check('no keys in the run log', !serverLog.includes('sk-test-key'));
} finally {
  child.kill('SIGTERM');
  provider.close();
}
console.log(fail ? fail + ' FAIL' : 'ALL PASS');
console.log(pass + ' PASS, ' + fail + ' FAIL');
process.exit(fail ? 1 : 0);

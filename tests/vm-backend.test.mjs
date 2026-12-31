// VM section + backend runner tests: mock provider, run executes on the
// workspace server with NO client polling ("browser closed"), reconnect
// gets events+result, keys never in logs/export, pause/cancel, metrics,
// full-log download, export/import, web wiring + checkpoint static checks.
// Run: node tests/vm-backend.test.mjs
import { spawn } from 'node:child_process';
import http from 'node:http';
import fs from 'node:fs';
import os from 'node:os';
import path from 'node:path';
import net from 'node:net';
import { fileURLToPath } from 'node:url';

const here = path.dirname(fileURLToPath(import.meta.url));
const serverJs = path.join(here, '..', 'workspace-server', 'server.js');
const html = fs.readFileSync(path.join(here, '..', 'index.html'), 'utf8');
const TOKEN = 'test-token-' + Math.random().toString(36).slice(2);
const SECRET = 'sk-secret-provider-key-1234567890';
const root = fs.mkdtempSync(path.join(os.tmpdir(), 'ma-vm-backend-'));
let pass = 0, fail = 0;
function check(name, cond, detail = '') {
  if (cond) { pass++; console.log(`PASS ${name}`); }
  else { fail++; console.log(`FAIL ${name}${detail ? ' — ' + detail : ''}`); }
}
const freePort = () => new Promise((resolve) => {
  const s = net.createServer();
  s.listen(0, '127.0.0.1', () => { const p = s.address().port; s.close(() => resolve(p)); });
});

/* mock OpenAI-compatible provider */
let slowMode = false;
let flakyCalls = 0;
const effortBodies = {}; let stepDownCalls = 0;
const provider = http.createServer((req, res) => {
  let raw = '';
  req.on('data', (c) => raw += c);
  req.on('end', () => {
    const body = JSON.parse(raw || '{}');
    const msgs = body.messages || [];
    const toolResults = msgs.filter((m) => m.role === 'tool').length;
    const reply = (message) => {
      res.writeHead(200, { 'Content-Type': 'application/json' });
      res.end(JSON.stringify({ choices: [{ message }],
        usage: { prompt_tokens: 10, completion_tokens: 5 } }));
    };
    const tool = (id, name, args) => reply({ role: 'assistant', content: null,
      tool_calls: [{ id, type: 'function',
        function: { name, arguments: JSON.stringify(args) } }] });
    const respond = () => {
      if (String(body.model || '').startsWith('effort-')) {
        effortBodies[body.model] = body;
        if (req.url.endsWith('/responses')) {
          res.writeHead(200, { 'Content-Type': 'application/json' });
          return res.end(JSON.stringify({ output_text: 'ok', output: [], usage: {} }));
        }
        if (req.url.endsWith('/messages')) {
          res.writeHead(200, { 'Content-Type': 'application/json' });
          return res.end(JSON.stringify({ content: [{ type: 'text', text: 'ok' }], usage: {} }));
        }
        return reply({ role: 'assistant', content: 'ok' });
      }
      if (body.model === 'stepdown-model') {
        stepDownCalls++;
        effortBodies['stepdown-' + stepDownCalls] = body;
        if (body.reasoning_effort === 'high') {
          res.writeHead(400, { 'Content-Type': 'application/json' });
          return res.end(JSON.stringify({ error: { message: 'reasoning_effort high not supported' } }));
        }
        return reply({ role: 'assistant', content: 'ok after step-down' });
      }
      if (body.model === 'meta-leader') {
        const outs = (body.input || []).filter((m) => m.type === 'function_call_output').length;
        const fc = (id, name, args) => {
          res.writeHead(200, { 'Content-Type': 'application/json' });
          return res.end(JSON.stringify({ output: [{ type: 'function_call',
            call_id: id, name, arguments: JSON.stringify(args) }], usage: {} }));
        };
        if (outs === 0) return fc('m1', 'create_employee',
          { name: 'Alpha', role: 'Builder', model: 'emp-model', effort: 'Low' });
        if (outs === 1) return fc('m2', 'create_employee',
          { name: 'Beta', role: 'Checker', model: 'emp-model', effort: 'Medium' });
        if (outs === 2) return fc('m3', 'give_task_to_agent',
          { agent: 'Alpha', task: 'Say alpha done' });
        if (outs === 3) return fc('m4', 'give_task_to_agent',
          { agent: 'Beta', task: 'Say beta done' });
        res.writeHead(200, { 'Content-Type': 'application/json' });
        return res.end(JSON.stringify({ output_text: 'Both employees done.', output: [], usage: {} }));
      }
      if (body.model === 'flaky-model') {
        flakyCalls++;
        if (flakyCalls <= 2) {
          res.writeHead(503, { 'Content-Type': 'application/json', 'Retry-After': '1' });
          return res.end(JSON.stringify({ error: { message: 'temporarily overloaded' } }));
        }
        return reply({ role: 'assistant', content: 'Hi after retry.' });
      }
      if (body.model === 'down-model') {
        res.writeHead(503, { 'Content-Type': 'application/json', 'Retry-After': '1' });
        return res.end(JSON.stringify({ error: { message: 'temporarily overloaded' } }));
      }
      if (body.model === 'main-model') {
        if (toolResults === 0) return tool('c1', 'create_employee',
          { name: 'Coder', role: 'Builder', model: 'emp-model', effort: 'Low' });
        if (toolResults === 1) return tool('c2', 'give_task_to_agent',
          { agent: 'Coder', task: 'Create project demo-site and write index.html' });
        return reply({ role: 'assistant', content: 'DemoSite site done by Coder.' });
      }
      // employee model
      if (toolResults === 0) return tool('e1', 'workspace_project',
        { action: 'create', projectId: 'demo-site', name: 'DemoSite' });
      if (toolResults === 1) return tool('e2', 'workspace_files',
        { action: 'write', projectId: 'demo-site', path: 'index.html',
          content: '<h1>DemoSite</h1>' });
      if (toolResults === 2) return tool('e3', 'blackboard_post',
        { topic: 'demo-site', text: 'index.html written' });
      return reply({ role: 'assistant', content: 'Wrote demo-site/index.html' });
    };
    if (slowMode) setTimeout(respond, 2500); else respond();
  });
});
const providerPort = await freePort();
await new Promise((r) => provider.listen(providerPort, '127.0.0.1', r));

const port = await freePort();
const base = `http://127.0.0.1:${port}`;
const child = spawn(process.execPath, [serverJs], {
  env: { ...process.env, WORKSPACE_TOKEN: TOKEN, WORKSPACE_PORT: String(port),
    WORKSPACE_HOST: '127.0.0.1', WORKSPACE_ROOT: root,
    WORKSPACE_PORT_BASE: '18300', WORKSPACE_DOCKER: 'off',
    WORKSPACE_METRICS_INTERVAL_MS: '1000' },
  stdio: ['ignore', 'pipe', 'pipe'],
});
let serverLog = '';
child.stdout.on('data', (d) => serverLog += d);
child.stderr.on('data', (d) => serverLog += d);
async function req(method, p, body, token = TOKEN) {
  const res = await fetch(base + p, { method,
    headers: { ...(token ? { Authorization: `Bearer ${token}` } : {}),
      ...(body !== undefined ? { 'Content-Type': 'application/json' } : {}) },
    body: body !== undefined ? JSON.stringify(body) : undefined });
  const text = await res.text();
  let json = null; try { json = JSON.parse(text); } catch (_) {}
  return { status: res.status, json, text, headers: res.headers };
}
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));

try {
  for (let i = 0; i < 50; i++) {
    try { const r = await fetch(base + '/health'); if (r.ok) break; } catch (_) {}
    await sleep(200);
  }
  /* metrics + log */
  let r = await req('GET', '/metrics?history=10');
  check('metrics ok with cpu/ram/disk', r.status === 200 && r.json.ok
    && typeof r.json.metrics.cpu.cores === 'number'
    && r.json.metrics.memory.totalBytes > 0
    && r.json.metrics.disk.workspace.totalBytes > 0);
  check('metrics per-core + load + top processes',
    Array.isArray(r.json.metrics.cpu.perCorePct)
    && Array.isArray(r.json.metrics.cpu.loadavg)
    && Array.isArray(r.json.metrics.topProcesses));
  r = await req('GET', '/metrics', undefined, null);
  check('metrics requires auth', r.status === 401);
  await sleep(2200);
  r = await req('GET', '/logs/download');
  check('full log download attachment', r.status === 200
    && /attachment; filename="vm-full-log.txt"/.test(r.headers.get('content-disposition') || '')
    && r.text.includes('Multi Agent VM full log')
    && r.text.includes('METRICS HISTORY'));
  check('metrics history stored on VM', fs.existsSync(path.join(root, '.vm-log', 'metrics.jsonl')));
  r = await req('GET', '/logs/summary');
  check('log summary avg/peak + work speed', r.json.ok
    && 'avgPct' in r.json.summary.cpu && 'eventsPerMinuteLastHour' in r.json.summary.events);

  /* backend run: submit, then NO polling (browser closed) */
  const agents = [{ id: 1, name: 'Main Agent', leader: true, provider: 'OpenRouter',
    baseUrl: `http://127.0.0.1:${providerPort}/v1`, apiKey: SECRET,
    kind: 'openai', model: 'main-model', effort: 'Low' }];
  r = await req('POST', '/runs', { userText: 'Build DemoSite site', agentId: 1,
    system: 'You are the main agent.', history: [], agents });
  check('run accepted 201', r.status === 201 && r.json.run.id, JSON.stringify(r.json).slice(0, 200));
  const runId = r.json.run.id;
  check('run response masks key', !JSON.stringify(r.json).includes(SECRET));
  await sleep(4000); // browser closed: zero polling
  r = await req('GET', `/runs/${runId}?since=0`);
  const run = r.json.run;
  check('run finished with browser closed', run.status === 'done', run.status + ' ' + (run.error || ''));
  check('final result delivered on reconnect', /DemoSite site done/.test(run.result || ''));
  check('employee created server-side', run.agents.some((a) => a.name === 'Coder'));
  check('delegation + tool events persisted',
    run.events.some((e) => e.type === 'delegation')
    && run.events.some((e) => e.type === 'tool_call')
    && run.events.some((e) => e.type === 'run_finished'));
  check('blackboard used', run.blackboard.some((p) => /index.html written/.test(p.text)));
  check('workspace file written by employee',
    fs.readFileSync(path.join(root, 'demo-site', 'index.html'), 'utf8').includes('DemoSite'));
  check('usage counted', run.usage['Main Agent'] && run.usage['Main Agent'].calls >= 3);
  const runFile = fs.readFileSync(path.join(root, '.vm-log', 'runs', runId + '.json'), 'utf8');
  check('key encrypted at rest (not in run file)', !runFile.includes(SECRET)
    && runFile.includes('apiKeyEnc'));
  check('key not in server log', !serverLog.includes(SECRET));
  r = await req('GET', '/logs/download');
  check('key not in downloaded full log', !r.text.includes(SECRET));
  r = await req('GET', '/export');
  check('export has runs, no raw keys', r.json.format === 'multi-agent-backend-export-v1'
    && r.json.runs.length >= 1 && !r.text.includes(SECRET));
  const bundle = r.json;
  r = await req('GET', '/runs/active');
  check('active list empty after finish', r.json.active.length === 0
    && r.json.recent.length >= 1);

  /* pause + cancel */
  slowMode = true;
  r = await req('POST', '/runs', { userText: 'Slow work', agentId: 1,
    system: 'You are the main agent.', history: [], agents });
  const slowId = r.json.run.id;
  await sleep(300);
  r = await req('POST', `/runs/${slowId}/control`, { action: 'pause' });
  check('pause accepted', r.json.ok && r.json.run.paused === true);
  r = await req('POST', `/runs/${slowId}/control`, { action: 'steer', text: 'be quick' });
  check('steer accepted', r.json.ok);
  r = await req('POST', `/runs/${slowId}/control`, { action: 'cancel' });
  check('cancel accepted', r.json.ok);
  await sleep(3500);
  r = await req('GET', `/runs/${slowId}?since=0`);
  check('cancelled run stops', ['cancelled', 'done'].includes(r.json.run.status),
    r.json.run.status);
  slowMode = false;

  /* provider 503: bounded auto-retry, then plain error (tracker 93) */
  const flakyAgents = [{ id: 1, name: 'Main Agent', leader: true, provider: 'OpenRouter',
    baseUrl: `http://127.0.0.1:${providerPort}/v1`, apiKey: SECRET,
    kind: 'openai', model: 'flaky-model', effort: 'Low' }];
  r = await req('POST', '/runs', { userText: 'hi', agentId: 1,
    system: 'You are the main agent.', history: [], agents: flakyAgents });
  const flakyId = r.json.run.id;
  for (let i = 0; i < 30; i++) { await sleep(500);
    r = await req('GET', `/runs/${flakyId}?since=0`);
    if (['done', 'failed'].includes(r.json.run.status)) break; }
  check('503 auto-retried then done', r.json.run.status === 'done'
    && /Hi after retry/.test(r.json.run.result || '') && flakyCalls === 3,
    r.json.run.status + ' calls=' + flakyCalls);
  const downAgents = [{ ...flakyAgents[0], model: 'down-model' }];
  r = await req('POST', '/runs', { userText: 'hi', agentId: 1,
    system: 'You are the main agent.', history: [], agents: downAgents });
  const downId = r.json.run.id;
  for (let i = 0; i < 30; i++) { await sleep(500);
    r = await req('GET', `/runs/${downId}?since=0`);
    if (['done', 'failed'].includes(r.json.run.status)) break; }
  check('503 final error plain overloaded', r.json.run.status === 'failed'
    && /provider overloaded/.test(r.json.run.error || '')
    && !/download|full log/i.test(r.json.run.error || ''),
    r.json.run.error || '');

  r = await req('GET', '/metrics');
  check('gpu honest state', r.json.metrics.gpu
    && typeof r.json.metrics.gpu.available === 'boolean');
  check('network rates present', 'rxBps' in r.json.metrics.network);
  r = await req('POST', '/speedtest/disk', {});
  check('disk speed test result + cleanup', r.json.ok && r.json.writeMBps > 0
    && !fs.existsSync(path.join(root, '.vm-log', '.disk-speedtest.tmp')));
  r = await req('POST', '/stats/reset', {});
  check('stats reset window', r.json.ok && !!r.json.statsResetAt);
  r = await req('GET', '/logs/summary');
  check('summary counts only after reset', r.json.summary.statsResetAt
    && r.json.summary.events.total <= 1);
  /* import into fresh state shape */
  r = await req('POST', '/import', bundle);
  check('import accepted (existing skipped)', r.json.ok && r.json.imported === 0);

  /* effort payloads per provider format, mock-captured (no real spend) */
  const effortCases = [
    ['Meta', 'responses', false, 'effort-meta'],
    ['OpenAI', 'openai', false, 'effort-openai'],
    ['OpenRouter', 'openai', false, 'effort-openrouter'],
    ['Google Gemini', 'openai', true, 'effort-gemini'],
    ['Anthropic', 'anthropic', false, 'effort-anthropic'],
    ['Groq', 'openai', false, 'effort-groq'],
  ];
  for (const [provider, kind, gemini, model] of effortCases) {
    for (const effort of ['Low', 'Medium', 'High', 'Max']) {
      const a = [{ id: 1, name: 'Main Agent', leader: true, provider,
        baseUrl: `http://127.0.0.1:${providerPort}/v1`, apiKey: SECRET,
        kind, gemini, model: model + '-' + effort.toLowerCase(), effort }];
      r = await req('POST', '/runs', { userText: 'hi', agentId: 1,
        system: 'sys', history: [], agents: a });
      const id = r.json.run.id;
      for (let i = 0; i < 20; i++) { await sleep(250);
        r = await req('GET', `/runs/${id}?since=0`);
        if (['done', 'failed'].includes(r.json.run.status)) break; }
    }
  }
  const eb = (m) => effortBodies[m] || {};
  check('effort Meta responses reasoning.effort L/M/H/Max',
    ['low', 'medium', 'high', 'max'].every((e) =>
      eb('effort-meta-' + e).reasoning && eb('effort-meta-' + e).reasoning.effort === e),
    JSON.stringify(['low','medium','high','max'].map((e) => eb('effort-meta-' + e).reasoning)));
  check('effort OpenAI reasoning_effort L/M/H/Max->high',
    eb('effort-openai-low').reasoning_effort === 'low'
    && eb('effort-openai-medium').reasoning_effort === 'medium'
    && eb('effort-openai-high').reasoning_effort === 'high'
    && eb('effort-openai-max').reasoning_effort === 'high');
  check('effort OpenRouter reasoning_effort L/M/H/Max->high',
    eb('effort-openrouter-low').reasoning_effort === 'low'
    && eb('effort-openrouter-max').reasoning_effort === 'high');
  check('effort Gemini reasoning_effort L/M/H/Max->high',
    eb('effort-gemini-low').reasoning_effort === 'low'
    && eb('effort-gemini-medium').reasoning_effort === 'medium'
    && eb('effort-gemini-high').reasoning_effort === 'high'
    && eb('effort-gemini-max').reasoning_effort === 'high');
  check('effort Anthropic thinking budget 1024/4096/8192/16384',
    eb('effort-anthropic-low').thinking.budget_tokens === 1024
    && eb('effort-anthropic-medium').thinking.budget_tokens === 4096
    && eb('effort-anthropic-high').thinking.budget_tokens === 8192
    && eb('effort-anthropic-max').thinking.budget_tokens === 16384);
  check('effort other OpenAI-compatible: no fake field',
    !('reasoning_effort' in eb('effort-groq-high')));
  const sdAgents = [{ id: 1, name: 'Main Agent', leader: true, provider: 'OpenAI',
    baseUrl: `http://127.0.0.1:${providerPort}/v1`, apiKey: SECRET,
    kind: 'openai', model: 'stepdown-model', effort: 'High' }];
  r = await req('POST', '/runs', { userText: 'hi', agentId: 1,
    system: 'sys', history: [], agents: sdAgents });
  const sdId = r.json.run.id;
  for (let i = 0; i < 20; i++) { await sleep(250);
    r = await req('GET', `/runs/${sdId}?since=0`);
    if (['done', 'failed'].includes(r.json.run.status)) break; }
  check('effort 400 step-down high->low then done',
    r.json.run.status === 'done' && stepDownCalls === 2
    && effortBodies['stepdown-1'].reasoning_effort === 'high'
    && effortBodies['stepdown-2'].reasoning_effort === 'low',
    r.json.run.status + ' calls=' + stepDownCalls);

  /* Meta-format Leader creates 2 employees + delegates both */
  const metaAgents = [{ id: 1, name: 'Main Agent', leader: true, provider: 'Meta',
    baseUrl: `http://127.0.0.1:${providerPort}/v1`, apiKey: SECRET,
    kind: 'responses', model: 'meta-leader', effort: 'Low' }];
  r = await req('POST', '/runs', { userText: 'Make two employees and delegate',
    agentId: 1, system: 'You are the main agent.', history: [], agents: metaAgents });
  const metaId = r.json.run.id;
  for (let i = 0; i < 40; i++) { await sleep(500);
    r = await req('GET', `/runs/${metaId}?since=0`);
    if (['done', 'failed'].includes(r.json.run.status)) break; }
  check('Meta leader creates 2 employees + delegates',
    r.json.run.status === 'done'
    && r.json.run.agents.some((a) => a.name === 'Alpha')
    && r.json.run.agents.some((a) => a.name === 'Beta')
    && /Both employees done/.test(r.json.run.result || ''),
    r.json.run.status + ' ' + (r.json.run.error || '')
    + ' agents=' + r.json.run.agents.map((a) => a.name).join(','));

  /* web wiring static checks */
  for (const s of ['data-view="vm"', 'id="vm"', 'VM_SECTION',
    "workspaceFetch('GET','/metrics?history=360'",
    "'/logs/download'", 'Download full log',
    'multi-agent-run-checkpoint-v1', 'run_resumed',
    'auto-resumed after page refresh',
    "workspaceFetch('POST','/runs'", "'/runs/active'",
    'Working on VM', 'workspace_metrics','Reset stats','reset-stats',
    'Network speed test','Disk speed test','No GPU detected',
    '/stats/reset','Export backend data'])
    check('web wired: ' + s, html.includes(s));
  check('VM separate from Monitor nav',
    html.indexOf('href="#monitor"') < html.indexOf('href="#vm"')
    && html.indexOf('href="#vm"') < html.indexOf('href="#mcp"'));
  check('no beforeunload block', !/beforeunload/.test(html));
} finally {
  child.kill('SIGTERM');
  provider.close();
}
console.log(fail ? `${fail} FAIL` : 'ALL PASS');
console.log(`${pass} PASS, ${fail} FAIL`);
process.exit(fail ? 1 : 0);

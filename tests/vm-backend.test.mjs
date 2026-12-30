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
      if (body.model === 'main-model') {
        if (toolResults === 0) return tool('c1', 'create_employee',
          { name: 'Coder', role: 'Builder', model: 'emp-model', effort: 'Low' });
        if (toolResults === 1) return tool('c2', 'give_task_to_agent',
          { agent: 'Coder', task: 'Create project kaffa and write index.html' });
        return reply({ role: 'assistant', content: 'Kaffa site done by Coder.' });
      }
      // employee model
      if (toolResults === 0) return tool('e1', 'workspace_project',
        { action: 'create', projectId: 'kaffa', name: 'Kaffa' });
      if (toolResults === 1) return tool('e2', 'workspace_files',
        { action: 'write', projectId: 'kaffa', path: 'index.html',
          content: '<h1>Kaffa</h1>' });
      if (toolResults === 2) return tool('e3', 'blackboard_post',
        { topic: 'kaffa', text: 'index.html written' });
      return reply({ role: 'assistant', content: 'Wrote kaffa/index.html' });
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
  r = await req('POST', '/runs', { userText: 'Build Kaffa site', agentId: 1,
    system: 'You are the main agent.', history: [], agents });
  check('run accepted 201', r.status === 201 && r.json.run.id, JSON.stringify(r.json).slice(0, 200));
  const runId = r.json.run.id;
  check('run response masks key', !JSON.stringify(r.json).includes(SECRET));
  await sleep(4000); // browser closed: zero polling
  r = await req('GET', `/runs/${runId}?since=0`);
  const run = r.json.run;
  check('run finished with browser closed', run.status === 'done', run.status + ' ' + (run.error || ''));
  check('final result delivered on reconnect', /Kaffa site done/.test(run.result || ''));
  check('employee created server-side', run.agents.some((a) => a.name === 'Coder'));
  check('delegation + tool events persisted',
    run.events.some((e) => e.type === 'delegation')
    && run.events.some((e) => e.type === 'tool_call')
    && run.events.some((e) => e.type === 'run_finished'));
  check('blackboard used', run.blackboard.some((p) => /index.html written/.test(p.text)));
  check('workspace file written by employee',
    fs.readFileSync(path.join(root, 'kaffa', 'index.html'), 'utf8').includes('Kaffa'));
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

  /* web wiring static checks */
  for (const s of ['data-view="vm"', 'id="vm"', 'VM_SECTION',
    "workspaceFetch('GET','/metrics?history=360'",
    "'/logs/download'", 'Download full log',
    'multi-agent-run-checkpoint-v1', 'run_resumed',
    'auto-resumed after page refresh',
    "workspaceFetch('POST','/runs'", "'/runs/active'",
    'Running on VM backend', 'workspace_metrics','Reset stats','reset-stats',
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

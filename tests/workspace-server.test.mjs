// Workspace server tests: spawn server.js on a temp root with a token,
// folder mode forced (WORKSPACE_DOCKER=off) so no Docker is needed.
// Run: node tests/workspace-server.test.mjs
import { spawn } from 'node:child_process';
import fs from 'node:fs';
import os from 'node:os';
import path from 'node:path';
import net from 'node:net';
import { fileURLToPath } from 'node:url';

const here = path.dirname(fileURLToPath(import.meta.url));
const serverJs = path.join(here, '..', 'workspace-server', 'server.js');
const TOKEN = 'test-token-' + Math.random().toString(36).slice(2);
const root = fs.mkdtempSync(path.join(os.tmpdir(), 'ma-workspace-test-'));

let pass = 0, fail = 0;
function check(name, cond, detail = '') {
  if (cond) { pass++; console.log(`PASS ${name}`); }
  else { fail++; console.log(`FAIL ${name}${detail ? ' — ' + detail : ''}`); }
}
function freePort() {
  return new Promise((resolve) => {
    const s = net.createServer();
    s.listen(0, '127.0.0.1', () => { const p = s.address().port; s.close(() => resolve(p)); });
  });
}

const port = await freePort();
const base = `http://127.0.0.1:${port}`;
const child = spawn(process.execPath, [serverJs], {
  env: {
    ...process.env,
    WORKSPACE_TOKEN: TOKEN,
    WORKSPACE_PORT: String(port),
    WORKSPACE_HOST: '127.0.0.1',
    WORKSPACE_ROOT: root,
    WORKSPACE_PORT_BASE: '18200',
    WORKSPACE_DOCKER: 'off',
  },
  stdio: ['ignore', 'pipe', 'pipe'],
});
let serverLog = '';
child.stdout.on('data', (d) => { serverLog += d; });
child.stderr.on('data', (d) => { serverLog += d; });

async function req(method, p, body, token = TOKEN) {
  const res = await fetch(base + p, {
    method,
    headers: {
      ...(token ? { Authorization: `Bearer ${token}` } : {}),
      ...(body !== undefined ? { 'Content-Type': 'application/json' } : {}),
    },
    body: body !== undefined ? JSON.stringify(body) : undefined,
  });
  let json = null;
  try { json = await res.json(); } catch (_) {}
  return { status: res.status, json, headers: res.headers };
}

try {
  // Wait for health.
  let up = false;
  for (let i = 0; i < 50 && !up; i++) {
    try { const r = await req('GET', '/health', undefined, null); up = r.status === 200; } catch (_) {}
    if (!up) await new Promise((r) => setTimeout(r, 100));
  }
  check('server starts', up, serverLog);

  const health = await req('GET', '/health', undefined, null);
  check('health public minimal', health.status === 200 && health.json.ok === true &&
    Object.keys(health.json).length === 1, JSON.stringify(health.json));

  const noAuth = await req('GET', '/info', undefined, null);
  check('auth fail 401 (no token)', noAuth.status === 401, `status=${noAuth.status}`);
  const badAuth = await req('GET', '/projects', undefined, 'wrong-token');
  check('auth fail 401 (wrong token)', badAuth.status === 401, `status=${badAuth.status}`);

  const cors = await fetch(base + '/projects', { method: 'OPTIONS' });
  check('CORS preflight', cors.status === 204 &&
    (cors.headers.get('access-control-allow-headers') || '').includes('Authorization'));

  // Real browser preflight from the https website: Authorization header
  // triggers OPTIONS with Origin + Access-Control-Request-* (bug 87).
  const pre = await fetch(base + '/info', {
    method: 'OPTIONS',
    headers: {
      Origin: 'https://multi-agent-prototype.vercel.app',
      'Access-Control-Request-Method': 'GET',
      'Access-Control-Request-Headers': 'authorization',
    },
  });
  check('CORS preflight from Vercel origin allows Authorization',
    pre.status === 204 &&
    pre.headers.get('access-control-allow-origin') === '*' &&
    (pre.headers.get('access-control-allow-headers') || '').toLowerCase().includes('authorization') &&
    (pre.headers.get('access-control-allow-methods') || '').includes('GET'),
    `status=${pre.status} acao=${pre.headers.get('access-control-allow-origin')}`);
  const infoCors = await fetch(base + '/info', {
    headers: { Origin: 'https://multi-agent-prototype.vercel.app' },
  });
  check('actual response carries CORS origin header (401 readable by browser)',
    infoCors.status === 401 &&
    infoCors.headers.get('access-control-allow-origin') === '*');

  // Project created when work is given; no employee folder pre-created.
  const created = await req('POST', '/projects', { id: 'demo', name: 'Demo project' });
  check('create project 201 folder mode', created.status === 201 &&
    created.json.project.id === 'demo' && created.json.project.mode === 'folder' &&
    created.json.project.port === 18200, JSON.stringify(created.json));
  check('project folder exists, no employees dir pre-created',
    fs.existsSync(path.join(root, 'demo')) && !fs.existsSync(path.join(root, 'demo', 'employees')));

  const reopened = await req('POST', '/projects', { id: 'demo', name: 'Demo project' });
  check('re-open existing project 200 same port', reopened.status === 200 &&
    reopened.json.created === false && reopened.json.project.port === 18200);

  const second = await req('POST', '/projects', { name: 'Second Project' });
  check('port allocated unique per project', second.status === 201 &&
    second.json.project.port === 18201 && second.json.project.id === 'second-project',
    JSON.stringify(second.json));
  const registry = JSON.parse(fs.readFileSync(path.join(root, 'registry.json'), 'utf8'));
  check('registry persisted', registry.projects.demo.port === 18200 && registry.nextPort === 18202);

  const badId = await req('POST', '/projects', { id: '../evil', name: 'x' });
  check('invalid project id 400', badId.status === 400, `status=${badId.status}`);

  // Employee subdir inside project, created on demand by first scoped write.
  const write = await req('PUT', '/file', {
    projectId: 'demo', employeeId: 'employee-one', path: 'src/hello.txt', content: 'hello agents\n',
  });
  check('file write (employee subdir on demand)', write.status === 200 &&
    fs.existsSync(path.join(root, 'demo', 'employees', 'employee-one', 'src', 'hello.txt')),
    JSON.stringify(write.json));
  const read = await req('GET', '/file?projectId=demo&employeeId=employee-one&path=src/hello.txt');
  check('file read roundtrip', read.status === 200 && read.json.content === 'hello agents\n');
  const list = await req('GET', '/files?projectId=demo&employeeId=employee-one&path=src');
  check('file list', list.status === 200 && list.json.entries.length === 1 &&
    list.json.entries[0].name === 'hello.txt' && list.json.entries[0].type === 'file',
    JSON.stringify(list.json));

  // Project-root scope still works (shared work, Leader's choice).
  const rootWrite = await req('PUT', '/file', { projectId: 'demo', path: 'README.md', content: '# demo\n' });
  const rootList = await req('GET', '/files?projectId=demo');
  check('project root scope', rootWrite.status === 200 && rootList.status === 200 &&
    rootList.json.entries.some((e) => e.name === 'README.md') &&
    rootList.json.entries.some((e) => e.name === 'employees'));

  // Traversal blocked: out of project, and out of employee subdir into sibling.
  const trav1 = await req('GET', '/file?projectId=demo&path=' + encodeURIComponent('../registry.json'));
  check('traversal blocked (project escape)', trav1.status === 403, `status=${trav1.status}`);
  const trav2 = await req('PUT', '/file', {
    projectId: 'demo', employeeId: 'employee-one', path: '../employee-two/evil.txt', content: 'x',
  });
  check('traversal blocked (employee sibling escape)', trav2.status === 403 &&
    !fs.existsSync(path.join(root, 'demo', 'employees', 'employee-two')),
    `status=${trav2.status}`);
  const trav3 = await req('GET', '/files?projectId=demo&path=' + encodeURIComponent('../../etc'));
  check('traversal blocked (list escape)', trav3.status === 403, `status=${trav3.status}`);

  const missing = await req('POST', '/exec', { projectId: 'nope', command: 'echo hi' });
  check('exec unknown project 404', missing.status === 404, `status=${missing.status}`);

  const echo = await req('POST', '/exec', {
    projectId: 'demo', employeeId: 'employee-one', command: 'echo hello-$PROJECT_ID-$PORT && pwd',
  });
  check('exec echo in employee subdir', echo.status === 200 && echo.json.exitCode === 0 &&
    echo.json.stdout.includes('hello-demo-18200') &&
    echo.json.stdout.includes(path.join('employees', 'employee-one')),
    JSON.stringify(echo.json));

  const timeout = await req('POST', '/exec', { projectId: 'demo', command: 'sleep 5', timeoutMs: 300 });
  check('exec timeout', timeout.status === 200 && timeout.json.timedOut === true &&
    timeout.json.durationMs < 4000, JSON.stringify(timeout.json));

  const big = await req('POST', '/exec', { projectId: 'demo', command: 'head -c 300000 /dev/zero | tr "\\0" a' });
  check('exec output cap + truncated flag', big.status === 200 && big.json.truncated === true &&
    big.json.stdout.length <= 200 * 1024, `len=${big.json.stdout?.length}`);

  // Git: init via exec, then status/commit via /git.
  const init = await req('POST', '/exec', { projectId: 'demo', command: 'git init -q .' });
  check('git init via exec', init.status === 200 && init.json.exitCode === 0, JSON.stringify(init.json));
  const status = await req('POST', '/git', { projectId: 'demo', action: 'status' });
  check('git status', status.status === 200 && status.json.exitCode === 0 &&
    status.json.stdout.includes('README.md'), JSON.stringify(status.json));
  const commit = await req('POST', '/git', { projectId: 'demo', action: 'commit', message: 'first' });
  check('git commit', commit.status === 200 && commit.json.exitCode === 0, JSON.stringify(commit.json));
  const badClone = await req('POST', '/git', { projectId: 'demo', action: 'clone', url: '--upload-pack=touch /tmp/pwn' });
  check('git clone url injection blocked', badClone.status === 400, `status=${badClone.status}`);

  const info = await req('GET', '/info');
  check('info capacity', info.status === 200 && info.json.cpu.cores >= 1 &&
    info.json.memory.totalBytes > 0 && info.json.disk && info.json.disk.totalBytes > 0 &&
    info.json.dockerAvailable === false && info.json.projectCount === 2 &&
    typeof info.json.uptimeSeconds === 'number', JSON.stringify(info.json));

  const eventsRes = await req('GET', '/events?limit=50');
  check('events log', eventsRes.status === 200 &&
    eventsRes.json.events.some((e) => e.type === 'project.created') &&
    fs.existsSync(path.join(root, 'events.log')));

  const del = await req('DELETE', '/projects/second-project');
  const after = await req('GET', '/projects');
  check('delete archives project folder', del.status === 200 && del.json.archivedTo &&
    fs.existsSync(path.join(root, del.json.archivedTo)) &&
    !fs.existsSync(path.join(root, 'second-project')) &&
    after.json.projects.length === 1, JSON.stringify(del.json));
} finally {
  child.kill('SIGTERM');
  await new Promise((r) => setTimeout(r, 200));
  try { child.kill('SIGKILL'); } catch (_) {}
  fs.rmSync(root, { recursive: true, force: true });
}

console.log(`\n${pass} PASS, ${fail} FAIL`);
process.exit(fail ? 1 : 0);

// Regression tests for the bug-fix pass:
//  - backend run: a pipeline "Main" card must not overwrite the run's own
//    checkpointed conversation (even while the card runs); parallel tool
//    calls all get results
//  - GitHub token is never sent to a non-github.com git remote
//  - server exits on SIGTERM
//  - static checks for the web client fixes (index.html)
// Run: node tests/bugfix-regression.test.mjs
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
const GH_TOKEN = 'ghp_regressionTokenNeverLeaves0123';
const root = fs.mkdtempSync(path.join(os.tmpdir(), 'ma-bugfix-'));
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

/* mock OpenAI-compatible provider */
let cardStarted = false, empStarted = false;
const steerSeen = { leader: false, emp: false };
const STEER = '[User steer during run]';
const provider = http.createServer((req, res) => {
  let raw = '';
  req.on('data', (c) => raw += c);
  req.on('end', () => {
    const body = JSON.parse(raw || '{}');
    const msgs = body.messages || [];
    const reply = (message) => {
      res.writeHead(200, { 'Content-Type': 'application/json' });
      res.end(JSON.stringify({ choices: [{ message }], usage: {} }));
    };
    const firstUser = (msgs.find((m) => m.role === 'user') || {}).content || '';
    const hasSteer = msgs.some((m) => typeof m.content === 'string' && m.content.includes(STEER));
    if (body.model === 'emp') {
      if (hasSteer) steerSeen.emp = true;
      /* round 1 slow (steer is posted meanwhile), round 2 would see it if
         the Employee loop took steers */
      if (!msgs.some((m) => m.role === 'tool')) {
        empStarted = true;
        return setTimeout(() => reply({ role: 'assistant', content: null, tool_calls: [
          { id: 'e1', type: 'function', function: { name: 'blackboard_read', arguments: '{}' } }] }), 1200);
      }
      return reply({ role: 'assistant', content: 'emp done' });
    }
    if (body.model === 'steer-leader') {
      if (hasSteer) steerSeen.leader = true;
      if (!msgs.some((m) => m.role === 'tool')) return reply({ role: 'assistant', content: null,
        tool_calls: [{ id: 'g1', type: 'function', function: { name: 'give_task_to_agent',
          arguments: JSON.stringify({ agent: 'Emp', task: 'do it' }) } }] });
      return reply({ role: 'assistant', content: 'leader done' });
    }
    if (firstUser === 'CARD TASK') {
      /* card round 1: a tool call (old code then saved the card's messages
         over the run checkpoint); round 2: slow reply, checkpoint read meanwhile */
      if (!msgs.some((m) => m.role === 'tool')) return reply({ role: 'assistant', content: null,
        tool_calls: [{ id: 'k1', type: 'function', function: { name: 'blackboard_read', arguments: '{}' } }] });
      cardStarted = true;
      return setTimeout(() => reply({ role: 'assistant', content: 'card done' }), 1500);
    }
    const toolMsgs = msgs.filter((m) => m.role === 'tool').length;
    if (toolMsgs === 0) {
      return reply({ role: 'assistant', content: null, tool_calls: [
        { id: 'p1', type: 'function', function: { name: 'run_pipeline',
          arguments: JSON.stringify({ cards: [{ id: 'c1', title: 'card', task: 'CARD TASK' }] }) } },
        { id: 'p2', type: 'function', function: { name: 'blackboard_post',
          arguments: JSON.stringify({ text: 'parallel note' }) } }] });
    }
    return reply({ role: 'assistant', content: 'top done' });
  });
});
const providerPort = await freePort();
await new Promise((r) => provider.listen(providerPort, '127.0.0.1', r));

/* fake git host: records Authorization headers git sends */
const gitAuth = [];
const gitHost = http.createServer((req, res) => {
  gitAuth.push(req.headers.authorization || '');
  res.writeHead(404); res.end();
});
const gitPort = await freePort();
await new Promise((r) => gitHost.listen(gitPort, '127.0.0.1', r));

const port = await freePort();
const base = `http://127.0.0.1:${port}`;
const child = spawn(process.execPath, [serverJs], {
  env: { ...process.env, WORKSPACE_TOKEN: TOKEN, WORKSPACE_PORT: String(port),
    WORKSPACE_HOST: '127.0.0.1', WORKSPACE_ROOT: root,
    WORKSPACE_PORT_BASE: '18500', WORKSPACE_DOCKER: 'off',
    GIT_TERMINAL_PROMPT: '0' },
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

try {
  for (let i = 0; i < 50; i++) {
    try { const r = await fetch(base + '/health'); if (r.ok) break; } catch (_) {}
    await sleep(200);
  }
  /* pipeline Main card + parallel tool calls */
  const agents = [{ id: 1, name: 'Main Agent', leader: true, provider: 'Custom',
    baseUrl: `http://127.0.0.1:${providerPort}/v1`, apiKey: 'sk-test-key-0123456789',
    kind: 'openai', model: 'pipe-leader', effort: 'Low' }];
  let r = await req('POST', '/runs', { userText: 'TOP TASK', agentId: 1, agents });
  check('run accepted', r.status === 201, r.text.slice(0, 200));
  const runId = r.json.run.id;
  const runFile = path.join(root, '.vm-log', 'runs', runId + '.json');
  let run = null, midCardUsers = null;
  for (let i = 0; i < 60; i++) {
    await sleep(150);
    if (cardStarted && !midCardUsers) {
      await sleep(300); /* card is running now: read the restart checkpoint */
      midCardUsers = JSON.parse(fs.readFileSync(runFile, 'utf8')).messages
        .filter((m) => m.role === 'user').map((m) => m.content);
    }
    run = (await req('GET', `/runs/${runId}?since=0`)).json.run;
    if (['done', 'failed'].includes(run.status)) break;
  }
  check('run finished', run && run.status === 'done', run && (run.status + ' ' + (run.error || '')));
  check('top-level reply after pipeline', run && run.result === 'top done', run && run.result);
  check('mid-card checkpoint is the run conversation (restart-safe)',
    midCardUsers && midCardUsers.includes('TOP TASK') && !midCardUsers.includes('CARD TASK'),
    JSON.stringify(midCardUsers));
  const saved = JSON.parse(fs.readFileSync(runFile, 'utf8'));
  const savedUsers = saved.messages.filter((m) => m.role === 'user').map((m) => m.content);
  check('final checkpoint keeps the run conversation',
    savedUsers.includes('TOP TASK') && !savedUsers.includes('CARD TASK'), JSON.stringify(savedUsers));
  const savedToolIds = saved.messages.filter((m) => m.role === 'tool').map((m) => m.tool_call_id);
  check('both parallel tool calls answered', savedToolIds.includes('p1') && savedToolIds.includes('p2'),
    JSON.stringify(savedToolIds));
  check('no in-flight left after finish', !saved.inFlight);

  /* steer goes to the Leader, not the Employee running inside a delegation */
  const team = [
    { id: 1, name: 'Main Agent', leader: true, provider: 'Custom',
      baseUrl: `http://127.0.0.1:${providerPort}/v1`, apiKey: 'sk-test-key-0123456789',
      kind: 'openai', model: 'steer-leader', effort: 'Low' },
    { id: 2, name: 'Emp', leader: false, provider: 'Custom',
      baseUrl: `http://127.0.0.1:${providerPort}/v1`, apiKey: 'sk-test-key-0123456789',
      kind: 'openai', model: 'emp', effort: 'Low' }];
  r = await req('POST', '/runs', { userText: 'steer test', agentId: 1, agents: team });
  const steerRun = r.json.run.id;
  for (let i = 0; i < 40 && !empStarted; i++) await sleep(100);
  await req('POST', `/runs/${steerRun}/control`, { action: 'steer', text: 'use Python' });
  let sr = null;
  for (let i = 0; i < 60; i++) {
    await sleep(150);
    sr = (await req('GET', `/runs/${steerRun}?since=0`)).json.run;
    if (['done', 'failed'].includes(sr.status)) break;
  }
  check('steer run finished', sr && sr.status === 'done', sr && (sr.status + ' ' + (sr.error || '')));
  check('steer reaches the Leader', steerSeen.leader);
  check('Employee loop does not take the steer', !steerSeen.emp);

  /* server secrets never reach agent commands; export scrubs messages */
  r = await req('POST', '/projects', { id: 'envp' });
  r = await req('POST', '/exec', { projectId: 'envp', command: 'env' });
  check('exec env has no WORKSPACE_TOKEN', r.json && r.json.exitCode === 0
    && !r.json.stdout.includes(TOKEN) && !/WORKSPACE_TOKEN/.test(r.json.stdout));
  const leakKey = 'sk-leaked-in-message-0123456789abcdef';
  r = await req('POST', '/runs', { userText: 'my key is ' + leakKey, agentId: 1,
    agents: [Object.assign({}, team[0], { apiKey: leakKey, model: 'pipe-leader' })] });
  await sleep(800);
  r = await req('GET', '/export');
  check('export has no key from messages', r.status === 200 && !r.text.includes(leakKey));

  /* GitHub token scoping */
  r = await req('POST', '/projects', { id: 'gt' });
  check('project created', r.status === 201 || r.status === 200);
  r = await req('POST', '/exec', { projectId: 'gt', command:
    'git init -q && git -c user.name=t -c user.email=t@t commit -q --allow-empty -m init'
    + ` && git remote add origin http://127.0.0.1:${gitPort}/r.git` });
  check('repo prepared', r.json && r.json.exitCode === 0, r.text.slice(0, 300));
  await req('POST', '/git', { projectId: 'gt', action: 'push', githubToken: GH_TOKEN });
  await req('POST', '/git', { projectId: 'gt', action: 'pull', githubToken: GH_TOKEN });
  check('git contacted the non-GitHub remote', gitAuth.length > 0);
  check('push/pull send no GitHub token to a non-GitHub remote',
    gitAuth.every((h) => !h), JSON.stringify(gitAuth));
  gitAuth.length = 0;
  await req('POST', '/projects', { id: 'gt2' });
  await req('POST', '/git', { projectId: 'gt2', action: 'clone',
    url: `http://127.0.0.1:${gitPort}/x.git`, githubToken: GH_TOKEN });
  check('clone contacted the non-GitHub host', gitAuth.length > 0);
  check('clone sends no GitHub token to a non-GitHub host', gitAuth.every((h) => !h),
    JSON.stringify(gitAuth));
  check('token never in server log', !serverLog.includes(GH_TOKEN));
} finally {
  child.kill('SIGTERM');
  provider.close(); gitHost.close();
}
const exited = await new Promise((resolve) => {
  if (child.exitCode !== null) return resolve(true);
  const t = setTimeout(() => resolve(false), 7000);
  child.on('exit', () => { clearTimeout(t); resolve(true); });
});
check('server exits on SIGTERM', exited);
if (!exited) child.kill('SIGKILL');

/* web client static checks */
check('board toolbar array no longer overwrites BOARD_TOOLS',
  (html.match(/var BOARD_TOOLS=/g) || []).length === 1 && html.includes('var BOARD_UI_TOOLS='));
check('MCP ids are integers', html.includes('function mcpRpcId()') && !/id:Date\.now\(\)\+Math\.random\(\),method/.test(html));
check('diagram colours validated', html.includes('function safeColor(') && html.includes("safeColor(el.color,'#E4E4E7')"));
check('slot replace is $-safe', !/out=out\.replace\('\\u000[12]'\+i\+'\\u000[12]',html\)/.test(html));
check('html comment regex fixed', html.includes(".replace(/<!--[\\s\\S]*?-->/g,'')"));
check('checkpoint saves the leader frame', html.includes('var top=cpStack[0];'));
check('resume answers every open tool call', html.includes('function cpOpenToolCalls('));
check('anthropic final round keeps tool defs', html.includes("tool_choice={type:'none'}"));
check('max_tokens rename only for openai kind', html.includes("if(ep.kind==='openai'&&body.max_tokens&&err"));
check('sync keeps edits made during a sync', html.includes('syncAgain=true'));
check('backend run sends attachment text', html.includes('userText:runText'));
check('commit_file reads sha from target branch', html.includes("'?ref='+encodeURIComponent(args.branch)"));
check('web steers only to the top-level loop', html.includes('function drainSteers(){if(!topLoop)return;'));
check('MCP disconnect only on transport failure', html.includes('^MCP \\w+ failed \\(|^No MCP server |^MCP server ".*" disabled'));
check('quota 429 not retried', html.includes('if(err.noRetry)return {retry:false'));
check('chat ids unique per device', html.includes('function newChatId()') && !html.includes('id:nextChatId++'));
check('MCP sessions closed after use', html.includes('function mcpWithSession(') && html.includes('ctrl.close=function'));
check('chat sync masks keys in messages', html.includes('content:csScrub(m.content)'));
check('delegation test answers every tool call', html.includes('calls.map(function(c,i){'));
check('activity + reply stay in the turn chat', html.includes('activeTurnThread') && html.includes('if(onTurnChat())addAgentMsg('));

console.log(fail ? fail + ' FAIL' : 'ALL PASS');
console.log(pass + ' PASS, ' + fail + ' FAIL');
process.exit(fail ? 1 : 0);

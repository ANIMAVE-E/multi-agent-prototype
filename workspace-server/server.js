#!/usr/bin/env node
'use strict';
/*
 * Multi Agent Prototype — workspace server (zero npm dependencies).
 *
 * Project-based: a folder (and, when Docker is available, one container)
 * is created per PROJECT, when work is given — never pre-created per
 * Employee. An Employee working inside a project may be scoped to a
 * sub-directory `employees/<employeeId>/` inside the project folder,
 * created on demand by the first scoped exec/files/git request. The
 * Leader decides whether Employees share the project root or get their
 * own sub-directory (collision control).
 *
 * Env:
 *   WORKSPACE_TOKEN          required (refuses to start without it,
 *                            unless WORKSPACE_ALLOW_NO_TOKEN=1, local test only)
 *   WORKSPACE_PORT           default 8792
 *   WORKSPACE_HOST           default 0.0.0.0
 *   WORKSPACE_ROOT           default /opt/agents/workspaces
 *                            (falls back to ./workspaces if not writable)
 *   WORKSPACE_PORT_BASE      default 18100 (first per-project port)
 *   WORKSPACE_DOCKER         auto (default) | off  — off forces folder-only
 *   WORKSPACE_DOCKER_IMAGE   default node:22-bookworm
 *   WORKSPACE_CONTAINER_CPUS default 1
 *   WORKSPACE_CONTAINER_MEMORY default 512m
 *   WORKSPACE_PORT_BIND      default 127.0.0.1 (host bind for project ports)
 *   WORKSPACE_METRICS_INTERVAL_MS default 10000 (VM metrics sampler)
 *   WORKSPACE_LOG_MAX_BYTES  default 8388608 (.vm-log/metrics.jsonl cap)
 */
const http = require('node:http');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');
const crypto = require('node:crypto');
const zlib = require('node:zlib');
const vm = require('node:vm');
const { spawn, execFile } = require('node:child_process');

const TOKEN = process.env.WORKSPACE_TOKEN || '';
const ALLOW_NO_TOKEN = process.env.WORKSPACE_ALLOW_NO_TOKEN === '1';
if (!TOKEN && !ALLOW_NO_TOKEN) {
  console.error('FATAL: WORKSPACE_TOKEN is not set. Refusing to start. ' +
    'Set WORKSPACE_TOKEN, or WORKSPACE_ALLOW_NO_TOKEN=1 for local testing only.');
  process.exit(1);
}
const PORT = intEnv('WORKSPACE_PORT', 8792);
const HOST = process.env.WORKSPACE_HOST || '0.0.0.0';
const PORT_BASE = intEnv('WORKSPACE_PORT_BASE', 18100);
const DOCKER_OFF = /^(off|0|false|no)$/i.test(process.env.WORKSPACE_DOCKER || '');
const DOCKER_IMAGE = process.env.WORKSPACE_DOCKER_IMAGE || 'node:22-bookworm';
const CONTAINER_CPUS = process.env.WORKSPACE_CONTAINER_CPUS || '1';
const CONTAINER_MEMORY = process.env.WORKSPACE_CONTAINER_MEMORY || '512m';
const PORT_BIND = process.env.WORKSPACE_PORT_BIND || '127.0.0.1';

const MAX_BODY_BYTES = 8 * 1024 * 1024;      // request body cap
const MAX_FILE_BYTES = 1 * 1024 * 1024;      // single file read cap
const MAX_OUTPUT_BYTES = 200 * 1024;         // exec/git output cap
const MAX_TIMEOUT_MS = 120000;               // exec timeout cap
const DEFAULT_TIMEOUT_MS = 30000;
const ID_RE = /^[a-zA-Z0-9_-]{1,64}$/;

function intEnv(name, dflt) {
  const n = parseInt(process.env[name] || '', 10);
  return Number.isFinite(n) && n > 0 ? n : dflt;
}

/* ---------------- root + registry ---------------- */
function resolveRoot() {
  const wanted = process.env.WORKSPACE_ROOT || '/opt/agents/workspaces';
  try {
    fs.mkdirSync(wanted, { recursive: true });
    fs.accessSync(wanted, fs.constants.W_OK);
    return path.resolve(wanted);
  } catch (e) {
    const fallback = path.resolve(process.cwd(), 'workspaces');
    fs.mkdirSync(fallback, { recursive: true });
    console.error(`WARN: WORKSPACE_ROOT ${wanted} not writable (${e.code || e.message}); ` +
      `falling back to ${fallback}`);
    return fallback;
  }
}
const ROOT = resolveRoot();
const REGISTRY_PATH = path.join(ROOT, 'registry.json');
const EVENTS_PATH = path.join(ROOT, 'events.log');
const ARCHIVE_DIR = path.join(ROOT, '_archive');

let registry = { nextPort: PORT_BASE, projects: {} };
try {
  const raw = JSON.parse(fs.readFileSync(REGISTRY_PATH, 'utf8'));
  if (raw && typeof raw === 'object' && raw.projects) {
    registry = { nextPort: Math.max(PORT_BASE, raw.nextPort || PORT_BASE), projects: raw.projects };
  }
} catch (_) { /* fresh registry */ }

function saveRegistry() {
  const tmp = REGISTRY_PATH + '.tmp';
  fs.writeFileSync(tmp, JSON.stringify(registry, null, 2) + '\n');
  fs.renameSync(tmp, REGISTRY_PATH);
}

/* ---------------- events ---------------- */
const events = []; // in-memory ring, mirrored append-only to EVENTS_PATH
function logEvent(type, projectId, detail) {
  const ev = { ts: new Date().toISOString(), type };
  if (projectId) ev.projectId = projectId;
  if (detail) ev.detail = detail;
  events.push(ev);
  if (events.length > 500) events.splice(0, events.length - 500);
  try { fs.appendFileSync(EVENTS_PATH, JSON.stringify(ev) + '\n'); } catch (_) {}
  return ev;
}

/* ---------------- helpers ---------------- */
function send(res, status, obj) {
  let body = Buffer.from(JSON.stringify(obj));
  const headers = {
    'Content-Type': 'application/json; charset=utf-8',
    'Access-Control-Allow-Origin': '*',
    'Access-Control-Allow-Headers': 'Authorization, Content-Type',
    'Access-Control-Allow-Methods': 'GET, POST, PUT, DELETE, OPTIONS',
    'Cache-Control': 'no-store',
  };
  /* compression: gzip larger JSON (metrics/logs/run state) when accepted */
  const ae = (res.req && res.req.headers['accept-encoding']) || '';
  if (body.length > 1024 && /\bgzip\b/.test(ae)) {
    body = zlib.gzipSync(body, { level: 6 });
    headers['Content-Encoding'] = 'gzip';
    headers.Vary = 'Accept-Encoding';
  }
  headers['Content-Length'] = body.length;
  res.writeHead(status, headers);
  res.end(body);
}
function fail(res, status, error) { send(res, status, { ok: false, error }); }

function timingSafeEqualStr(a, b) {
  const ha = crypto.createHash('sha256').update(String(a)).digest();
  const hb = crypto.createHash('sha256').update(String(b)).digest();
  return crypto.timingSafeEqual(ha, hb);
}
function authorized(req) {
  if (!TOKEN && ALLOW_NO_TOKEN) return true;
  const header = req.headers.authorization || '';
  const m = /^Bearer\s+(.+)$/i.exec(header);
  return !!m && timingSafeEqualStr(m[1].trim(), TOKEN);
}

function readBody(req) {
  return new Promise((resolve, reject) => {
    const chunks = [];
    let size = 0;
    req.on('data', (c) => {
      size += c.length;
      if (size > MAX_BODY_BYTES) {
        reject(Object.assign(new Error('request body too large'), { status: 413 }));
        req.destroy();
        return;
      }
      chunks.push(c);
    });
    req.on('end', () => {
      if (!chunks.length) return resolve({});
      try { resolve(JSON.parse(Buffer.concat(chunks).toString('utf8'))); }
      catch (_) { reject(Object.assign(new Error('invalid JSON body'), { status: 400 })); }
    });
    req.on('error', reject);
  });
}

function validId(id) { return typeof id === 'string' && ID_RE.test(id); }
function slugify(name) {
  return String(name || '').toLowerCase().replace(/[^a-z0-9]+/g, '-')
    .replace(/^-+|-+$/g, '').slice(0, 48);
}

/*
 * Resolve `rel` inside `baseDir`, blocking traversal and symlink escapes.
 * Returns the absolute path, or null when it escapes.
 */
function resolveInside(baseDir, rel) {
  if (rel === undefined || rel === null || rel === '') rel = '.';
  if (typeof rel !== 'string' || rel.includes('\0') || path.isAbsolute(rel)) return null;
  const base = fs.realpathSync(baseDir);
  const target = path.resolve(base, rel);
  if (target !== base && !target.startsWith(base + path.sep)) return null;
  // Symlink check: nearest existing ancestor must really live inside base.
  let probe = target;
  while (!fs.existsSync(probe)) {
    const parent = path.dirname(probe);
    if (parent === probe) return null;
    probe = parent;
  }
  const real = fs.realpathSync(probe);
  if (real !== base && !real.startsWith(base + path.sep)) return null;
  if (probe !== target) {
    // Re-attach the not-yet-existing tail to the verified real ancestor.
    return path.join(real, path.relative(probe, target));
  }
  return real;
}

/* ---------------- docker ---------------- */
let dockerCache = { at: 0, available: false };
function dockerAvailable() {
  if (DOCKER_OFF) return Promise.resolve(false);
  if (Date.now() - dockerCache.at < 10000) return Promise.resolve(dockerCache.available);
  return new Promise((resolve) => {
    execFile('docker', ['version', '--format', '{{.Server.Version}}'],
      { timeout: 3000 }, (err) => {
        dockerCache = { at: Date.now(), available: !err };
        resolve(!err);
      });
  });
}
function runFile(cmd, args, opts) {
  return new Promise((resolve) => {
    execFile(cmd, args, Object.assign({ timeout: 60000, maxBuffer: 4 * 1024 * 1024 }, opts || {}),
      (err, stdout, stderr) => resolve({
        exitCode: err ? (typeof err.code === 'number' ? err.code : 1) : 0,
        stdout: String(stdout || ''), stderr: String(stderr || (err && err.message) || ''),
        timedOut: !!(err && err.killed),
      }));
  });
}
async function startContainer(project) {
  const args = ['run', '-d', '--name', project.container,
    '--cpus', String(CONTAINER_CPUS), '--memory', String(CONTAINER_MEMORY),
    '-v', `${projectDir(project.id)}:/workspace`, '-w', '/workspace',
    '-e', `PORT=${project.port}`, '-e', `PROJECT_ID=${project.id}`,
    '-p', `${PORT_BIND}:${project.port}:${project.port}`,
    DOCKER_IMAGE, 'sleep', 'infinity'];
  const r = await runFile('docker', args, { timeout: 180000 }); // first run may pull image
  if (r.exitCode !== 0) {
    throw new Error((r.stderr || r.stdout || 'docker run failed').trim().slice(0, 500));
  }
}

/* ---------------- projects ---------------- */
function projectDir(id) { return path.join(ROOT, id); }
function publicProject(p) {
  return {
    id: p.id, name: p.name, port: p.port, mode: p.mode, status: p.status,
    container: p.container || null, createdAt: p.createdAt,
    ...(p.dockerError ? { dockerError: p.dockerError } : {}),
  };
}
/*
 * Working directory for a scoped request: the project root, or the
 * Employee's on-demand sub-directory inside the project. Returns
 * {project, dir} or {error, status}. Creates the employee subdir only
 * when an employeeId is actually given (work is being done).
 */
function scopeDir(projectId, employeeId) {
  if (!validId(projectId)) return { status: 400, error: 'invalid projectId' };
  const project = registry.projects[projectId];
  if (!project || !fs.existsSync(projectDir(projectId))) {
    return { status: 404, error: `project not found: ${projectId} (create it with POST /projects)` };
  }
  if (employeeId === undefined || employeeId === null || employeeId === '') {
    return { project, dir: projectDir(projectId) };
  }
  if (!validId(employeeId)) return { status: 400, error: 'invalid employeeId' };
  const dir = path.join(projectDir(projectId), 'employees', employeeId);
  fs.mkdirSync(dir, { recursive: true });
  return { project, dir };
}

async function createProject(body) {
  const name = typeof body.name === 'string' ? body.name.trim().slice(0, 100) : '';
  let id = body.id || body.projectId;
  if (id === undefined || id === null || id === '') {
    id = slugify(name) || ('project-' + crypto.randomBytes(3).toString('hex'));
    if (registry.projects[id]) id = id + '-' + crypto.randomBytes(2).toString('hex');
  }
  if (!validId(id)) return { status: 400, error: 'invalid project id (allowed: a-z A-Z 0-9 _ -, 1-64 chars)' };
  const existing = registry.projects[id];
  if (existing && fs.existsSync(projectDir(id))) {
    // "create/open": opening an existing project is not an error.
    return { status: 200, project: existing, created: false };
  }
  fs.mkdirSync(projectDir(id), { recursive: true });
  const project = {
    id, name: name || id, port: registry.nextPort++,
    mode: 'folder', status: 'ready', container: null,
    createdAt: new Date().toISOString(),
  };
  if (await dockerAvailable()) {
    project.container = 'ma-' + id;
    try {
      await startContainer(project);
      project.mode = 'docker';
    } catch (e) {
      // Honest fallback: folder-only, no container isolation.
      project.container = null;
      project.dockerError = String(e.message || e).slice(0, 500);
    }
  }
  registry.projects[id] = project;
  saveRegistry();
  logEvent('project.created', id, { mode: project.mode, port: project.port });
  return { status: 201, project, created: true };
}

async function deleteProject(id) {
  const project = registry.projects[id];
  if (!project) return { status: 404, error: `project not found: ${id}` };
  let containerRemoved = false;
  if (project.container) {
    const r = await runFile('docker', ['rm', '-f', project.container], { timeout: 30000 });
    containerRemoved = r.exitCode === 0;
  }
  let archivedTo = null;
  const dir = projectDir(id);
  if (fs.existsSync(dir)) {
    fs.mkdirSync(ARCHIVE_DIR, { recursive: true });
    const stamp = new Date().toISOString().replace(/[:.]/g, '-');
    archivedTo = path.join('_archive', `${id}-${stamp}`);
    fs.renameSync(dir, path.join(ROOT, archivedTo));
  }
  delete registry.projects[id];
  saveRegistry();
  logEvent('project.archived', id, { archivedTo, containerRemoved });
  return { status: 200, archivedTo, containerRemoved };
}

/* ---------------- exec ---------------- */
/* Agent commands and git never inherit the server's own secrets
   (WORKSPACE_TOKEN from the systemd env file, any *_TOKEN/_KEY/_SECRET):
   `env` in a folder-mode project must not print the server token. */
const SECRET_ENV_RE = /^WORKSPACE_|TOKEN|SECRET|PASSWORD|PASSWD|API_?KEY|PRIVATE_?KEY|CREDENTIAL|^AWS_|^GH_|^GITHUB_/i;
function childEnv(extra) {
  const env = {};
  for (const [k, v] of Object.entries(process.env)) if (!SECRET_ENV_RE.test(k)) env[k] = v;
  return Object.assign(env, extra || {});
}
function runCommand(project, dir, command, timeoutMs) {
  const inDocker = project.mode === 'docker' && project.container;
  const rel = path.relative(projectDir(project.id), dir);
  const cwdInContainer = rel ? '/workspace/' + rel.split(path.sep).join('/') : '/workspace';
  const cmd = inDocker ? 'docker' : 'sh';
  const args = inDocker
    ? ['exec', '-w', cwdInContainer, '-e', `PORT=${project.port}`, project.container, 'sh', '-lc', command]
    : ['-lc', command];
  return new Promise((resolve) => {
    const started = Date.now();
    const child = spawn(cmd, args, {
      cwd: inDocker ? undefined : dir,
      env: childEnv({ PORT: String(project.port), PROJECT_ID: project.id }),
      detached: !inDocker, // own process group so timeout kills children too
    });
    let stdout = '', stderr = '', kept = 0, truncated = false, timedOut = false, done = false;
    const keep = (buf, isErr) => {
      const room = MAX_OUTPUT_BYTES - kept;
      if (room <= 0) { truncated = true; return; }
      const slice = buf.length > room ? buf.subarray(0, room) : buf;
      if (slice.length < buf.length) truncated = true;
      kept += slice.length;
      if (isErr) stderr += slice.toString('utf8'); else stdout += slice.toString('utf8');
    };
    child.stdout.on('data', (b) => keep(b, false));
    child.stderr.on('data', (b) => keep(b, true));
    const timer = setTimeout(() => {
      timedOut = true;
      try {
        if (!inDocker && child.pid) process.kill(-child.pid, 'SIGTERM');
        else child.kill('SIGTERM');
      } catch (_) {}
      setTimeout(() => { try { child.kill('SIGKILL'); } catch (_) {} }, 2000).unref();
    }, timeoutMs);
    const finish = (exitCode) => {
      if (done) return;
      done = true;
      clearTimeout(timer);
      resolve({ exitCode, stdout, stderr, truncated, timedOut, durationMs: Date.now() - started });
    };
    child.on('error', (e) => { stderr += String(e.message || e); finish(1); });
    child.on('close', (code) => finish(typeof code === 'number' ? code : (timedOut ? 124 : 1)));
  });
}

/* ---------------- git (execFile, no shell) ---------------- */
/* Git runs on the host for every project. Repo-controlled hooks and
   fsmonitor would run agent-written code on the host (outside any
   container) while the GitHub token is in the git process, so both are
   switched off; the environment carries no server secrets. */
const GIT_SAFE = ['-c', 'core.hooksPath=/dev/null', '-c', 'core.fsmonitor=false'];
async function runGit(dir, args, timeoutMs) {
  const r = await runFile('git', GIT_SAFE.concat(args), { cwd: dir, timeout: timeoutMs || 60000,
    env: childEnv({ GIT_TERMINAL_PROMPT: '0' }) });
  let out = r.stdout, err = r.stderr, truncated = false;
  if (Buffer.byteLength(out) + Buffer.byteLength(err) > MAX_OUTPUT_BYTES) {
    out = out.slice(0, MAX_OUTPUT_BYTES);
    err = err.slice(0, Math.max(0, MAX_OUTPUT_BYTES - Buffer.byteLength(out)));
    truncated = true;
  }
  return { exitCode: r.exitCode, stdout: out, stderr: err, truncated, timedOut: r.timedOut };
}
function scrubSecret(text, secret) {
  if (!text || !secret) return text || '';
  return String(text).split(secret).join('***')
    .split(Buffer.from('x-access-token:' + secret).toString('base64')).join('***');
}
async function cloneWithToken(dir, cloneUrl, token) {
  const args = [];
  if (token) {
    const basic = Buffer.from('x-access-token:' + token).toString('base64');
    args.push('-c', 'http.extraHeader=AUTHORIZATION: basic ' + basic);
  }
  args.push('clone', '--', cloneUrl, '.');
  const r = await runGit(dir, args, MAX_TIMEOUT_MS);
  r.stdout = scrubSecret(r.stdout, token);
  r.stderr = scrubSecret(r.stderr, token);
  return r;
}
/* The GitHub token is only ever sent to github.com: a clone/push/pull against
   any other host (e.g. a repo URL a model was told to use) never sees it. */
function isGithubHttpsUrl(u) { return /^https:\/\/github\.com\//i.test(String(u || '').trim()); }
async function originIsGithub(dir) {
  const r = await runGit(dir, ['remote', 'get-url', 'origin'], 10000);
  return r.exitCode === 0 && isGithubHttpsUrl(r.stdout);
}
function tokenArgs(token) {
  if (!token) return [];
  const basic = Buffer.from('x-access-token:' + token).toString('base64');
  return ['-c', 'http.extraHeader=AUTHORIZATION: basic ' + basic];
}
async function gitAction(dir, body) {
  const action = body.action;
  if (action === 'clone') {
    const url = body.url;
    if (typeof url !== 'string' || !url || url.startsWith('-') ||
        !/^(https?:\/\/|git@|ssh:\/\/)/.test(url)) {
      return { status: 400, error: 'clone needs an https://, ssh:// or git@ url' };
    }
    if (fs.readdirSync(dir).length > 0) {
      return { status: 409, error: 'target directory is not empty; clone into a fresh project or employee subdir' };
    }
    const token = body.githubToken && isGithubHttpsUrl(url) ? body.githubToken : null;
    const r = await runGit(dir, tokenArgs(token).concat(['clone', '--depth', '1', '--', url, '.']), MAX_TIMEOUT_MS);
    if (token) { r.stdout = scrubSecret(r.stdout, token); r.stderr = scrubSecret(r.stderr, token); }
    return { status: 200, result: r };
  }
  if (action === 'status') return { status: 200, result: await runGit(dir, ['status', '--porcelain=v1', '-b']) };
  if (action === 'diff') return { status: 200, result: await runGit(dir, ['diff', 'HEAD']) };
  if (action === 'commit') {
    const message = typeof body.message === 'string' && body.message.trim()
      ? body.message.trim().slice(0, 500) : 'agent commit';
    const add = await runGit(dir, ['add', '-A']);
    if (add.exitCode !== 0) return { status: 200, result: add };
    const r = await runGit(dir, ['-c', 'user.name=Multi Agent',
      '-c', 'user.email=agent@localhost', 'commit', '-m', message]);
    return { status: 200, result: r };
  }
  if (action === 'pull' || action === 'push') {
    const token = body.githubToken && await originIsGithub(dir) ? body.githubToken : null;
    const args = tokenArgs(token).concat(action === 'pull'
      ? ['pull', '--ff-only', 'origin', 'HEAD'] : ['push', 'origin', 'HEAD']);
    const r = await runGit(dir, args, MAX_TIMEOUT_MS);
    if (token) {
      r.stdout = scrubSecret(r.stdout, token);
      r.stderr = scrubSecret(r.stderr, token);
    }
    return { status: 200, result: r };
  }
  return { status: 400, error: 'action must be clone|status|diff|commit|push|pull' };
}


/* ---------------- VM metrics + full log (stored on the VM) ----------------
 * Live snapshot for the web VM section, a sampler that appends one JSON
 * line every ~10s to <root>/.vm-log/metrics.jsonl (rotated by size and
 * pruned to 7 days), and a downloadable full log combining an overview
 * summary + metrics history + workspace events. Token never appears in
 * any sample, summary or download. */
const VM_LOG_DIR = process.env.WORKSPACE_DATA_DIR
  ? path.resolve(process.env.WORKSPACE_DATA_DIR) : path.join(ROOT, '.vm-log');
const METRICS_PATH = path.join(VM_LOG_DIR, 'metrics.jsonl');
const METRICS_INTERVAL_MS = Math.max(1000, intEnv('WORKSPACE_METRICS_INTERVAL_MS', 10000));
const METRICS_MAX_BYTES = Math.max(65536, intEnv('WORKSPACE_LOG_MAX_BYTES', 8 * 1024 * 1024));
const METRICS_KEEP_MS = 7 * 24 * 3600 * 1000;
try { fs.mkdirSync(VM_LOG_DIR, { recursive: true }); } catch (_) {}

function readProc(file) { try { return fs.readFileSync(file, 'utf8'); } catch (_) { return ''; } }
function cpuTimes() {
  const out = {};
  for (const line of readProc('/proc/stat').split('\n')) {
    const m = /^(cpu\d*)\s+(.*)$/.exec(line);
    if (!m) continue;
    const v = m[2].trim().split(/\s+/).map(Number);
    const idle = (v[3] || 0) + (v[4] || 0);
    const total = v.reduce((a, b) => a + (b || 0), 0);
    out[m[1]] = { idle, total };
  }
  return out;
}
let prevCpu = cpuTimes();
function cpuUsage() {
  const now = cpuTimes();
  const pct = (a, b) => {
    if (!a || !b) return null;
    const dt = b.total - a.total, di = b.idle - a.idle;
    if (dt <= 0) return null;
    return Math.round(Math.max(0, Math.min(100, (1 - di / dt) * 100)) * 10) / 10;
  };
  const perCore = Object.keys(now).filter((k) => /^cpu\d+$/.test(k)).sort()
    .map((k) => pct(prevCpu[k], now[k]));
  const overall = pct(prevCpu.cpu, now.cpu);
  prevCpu = now;
  return { overall, perCore };
}
function memInfo() {
  const raw = {};
  for (const line of readProc('/proc/meminfo').split('\n')) {
    const m = /^(\w+):\s+(\d+)\s*kB/.exec(line);
    if (m) raw[m[1]] = Number(m[2]) * 1024;
  }
  const total = raw.MemTotal || os.totalmem();
  const available = raw.MemAvailable != null ? raw.MemAvailable : os.freemem();
  return {
    totalBytes: total, availableBytes: available, freeBytes: raw.MemFree || os.freemem(),
    usedBytes: Math.max(0, total - available),
    cacheBytes: (raw.Cached || 0) + (raw.Buffers || 0),
    swapTotalBytes: raw.SwapTotal || 0,
    swapUsedBytes: Math.max(0, (raw.SwapTotal || 0) - (raw.SwapFree || 0)),
  };
}
function diskInfo(p) {
  try {
    const s = fs.statfsSync(p);
    const total = s.blocks * s.bsize, free = s.bfree * s.bsize, avail = s.bavail * s.bsize;
    return { path: p, totalBytes: total, freeBytes: free, availableBytes: avail,
      usedBytes: Math.max(0, total - free) };
  } catch (_) { return null; }
}
let prevNet=null;
function netRates(net){
  const now=Date.now();
  let rxBps=null,txBps=null;
  if(prevNet&&now>prevNet.at){
    const dt=(now-prevNet.at)/1000;
    rxBps=Math.max(0,Math.round((net.rxBytes-prevNet.rx)/dt));
    txBps=Math.max(0,Math.round((net.txBytes-prevNet.tx)/dt));
  }
  prevNet={at:now,rx:net.rxBytes,tx:net.txBytes};
  return {rxBps,txBps};
}
async function gpuInfo(){
  const r=await runFile('nvidia-smi',
    ['--query-gpu=name,utilization.gpu,memory.used,memory.total,temperature.gpu',
     '--format=csv,noheader,nounits'],{timeout:8000});
  if(r.exitCode!==0||!r.stdout.trim())return {available:false,note:'no GPU detected'};
  const gpus=r.stdout.split('\n').filter(Boolean).map((l)=>{
    const p=l.split(',').map((x)=>x.trim());
    return {name:p[0],usagePct:Number(p[1]),vramUsedMB:Number(p[2]),
      vramTotalMB:Number(p[3]),tempC:Number(p[4])};});
  return {available:gpus.length>0,gpus};
}
function netInfo() {
  let rx = 0, tx = 0; const ifaces = [];
  for (const line of readProc('/proc/net/dev').split('\n').slice(2)) {
    const m = /^\s*([^:]+):\s*(.*)$/.exec(line);
    if (!m || m[1].trim() === 'lo') continue;
    const v = m[2].trim().split(/\s+/).map(Number);
    rx += v[0] || 0; tx += v[8] || 0;
    ifaces.push({ name: m[1].trim(), rxBytes: v[0] || 0, txBytes: v[8] || 0 });
  }
  return { rxBytes: rx, txBytes: tx, interfaces: ifaces };
}
function dirSize(dir, budget) {
  let size = 0, files = 0;
  const stack = [dir];
  while (stack.length && files < (budget || 20000)) {
    const d = stack.pop();
    let entries = [];
    try { entries = fs.readdirSync(d, { withFileTypes: true }); } catch (_) { continue; }
    for (const e of entries) {
      const p = path.join(d, e.name);
      if (e.isDirectory()) stack.push(p);
      else { files++; try { size += fs.statSync(p).size; } catch (_) {} }
    }
  }
  return { sizeBytes: size, files };
}
async function dockerContainers() {
  if (!(await dockerAvailable())) return { available: false, running: 0, containers: [] };
  const r = await runFile('docker',
    ['ps', '--format', '{{.Names}}\t{{.Image}}\t{{.Status}}\t{{.Ports}}'], { timeout: 10000 });
  const containers = (r.exitCode === 0 ? r.stdout : '').split('\n').filter(Boolean)
    .map((l) => { const p = l.split('\t');
      return { name: p[0] || '', image: p[1] || '', status: p[2] || '', ports: p[3] || '' }; });
  return { available: true, running: containers.length, containers };
}
async function topProcesses() {
  const r = await runFile('ps',
    ['-eo', 'pid=,comm=,%cpu=,%mem=', '--sort=-%cpu'], { timeout: 10000 });
  if (r.exitCode !== 0) return [];
  return r.stdout.split('\n').filter(Boolean).slice(0, 10).map((l) => {
    const m = /^\s*(\d+)\s+(\S+)\s+([\d.]+)\s+([\d.]+)/.exec(l);
    return m ? { pid: Number(m[1]), name: m[2], cpuPct: Number(m[3]), memPct: Number(m[4]) } : null;
  }).filter(Boolean);
}
async function collectMetrics(full) {
  const usage = cpuUsage();
  const cpus = os.cpus();
  const mem = memInfo();
  const m = {
    ts: new Date().toISOString(),
    hostname: os.hostname(),
    cpu: { model: (cpus[0] || {}).model || null, cores: cpus.length,
      usagePct: usage.overall, perCorePct: usage.perCore, loadavg: os.loadavg() },
    memory: Object.assign(mem, {
      usedPct: mem.totalBytes ? Math.round(mem.usedBytes / mem.totalBytes * 1000) / 10 : null }),
    disk: { workspace: diskInfo(ROOT), root: diskInfo('/') },
    uptimeSeconds: Math.round(os.uptime()),
    network: netInfo(),
    server: { pid: process.pid, uptimeSeconds: Math.round(process.uptime()),
      memoryBytes: process.memoryUsage().rss },
    projects: Object.values(registry.projects).map((p) => Object.assign(publicProject(p),
      full ? dirSize(projectDir(p.id)) : {})),
  };
  const rates = netRates(m.network);
  m.network.rxBps = rates.rxBps; m.network.txBps = rates.txBps;
  m.statsResetAt = statsResetAt();
  if (full) {
    m.docker = await dockerContainers();
    m.topProcesses = await topProcesses();
    m.gpu = await gpuInfo();
    m.server.health = 'ok';
  }
  return m;
}
function compactSample(m) {
  return { ts: m.ts, cpuPct: m.cpu.usagePct, perCorePct: m.cpu.perCorePct,
    load: m.cpu.loadavg, memUsedPct: m.memory.usedPct,
    memUsedBytes: m.memory.usedBytes, memTotalBytes: m.memory.totalBytes,
    diskUsedBytes: m.disk.workspace ? m.disk.workspace.usedBytes : null,
    diskTotalBytes: m.disk.workspace ? m.disk.workspace.totalBytes : null,
    uptimeSeconds: m.uptimeSeconds, netRxBytes: m.network.rxBytes,
    netTxBytes: m.network.txBytes, projects: m.projects.length };
}
function rotateMetricsIfNeeded() {
  try {
    const st = fs.statSync(METRICS_PATH);
    if (st.size < METRICS_MAX_BYTES) return;
    const cutoff = Date.now() - METRICS_KEEP_MS;
    const kept = fs.readFileSync(METRICS_PATH, 'utf8').split('\n').filter((l) => {
      if (!l.trim()) return false;
      try { return Date.parse(JSON.parse(l).ts) >= cutoff; } catch (_) { return false; }
    });
    // Still too big after pruning: keep the newest half of the lines.
    let lines = kept;
    while (lines.join('\n').length > METRICS_MAX_BYTES && lines.length > 10) {
      lines = lines.slice(Math.floor(lines.length / 2));
    }
    fs.writeFileSync(METRICS_PATH, lines.join('\n') + (lines.length ? '\n' : ''));
  } catch (_) {}
}
async function sampleMetrics() {
  try {
    const m = await collectMetrics(false);
    fs.mkdirSync(VM_LOG_DIR, { recursive: true });
    fs.appendFileSync(METRICS_PATH, JSON.stringify(compactSample(m)) + '\n');
    rotateMetricsIfNeeded();
  } catch (_) {}
}
function readMetricsHistory(limit) {
  let lines = [];
  try { lines = fs.readFileSync(METRICS_PATH, 'utf8').split('\n').filter(Boolean); }
  catch (_) { return []; }
  return lines.slice(-(limit || 360)).map((l) => { try { return JSON.parse(l); } catch (_) { return null; } })
    .filter(Boolean);
}
function readEventsFile(limit) {
  let lines = [];
  try { lines = fs.readFileSync(EVENTS_PATH, 'utf8').split('\n').filter(Boolean); }
  catch (_) { return events.slice(-(limit || 500)); }
  return lines.slice(-(limit || 5000)).map((l) => { try { return JSON.parse(l); } catch (_) { return null; } })
    .filter(Boolean);
}
const STATS_RESET_PATH = path.join(VM_LOG_DIR, 'stats-reset.json');
function statsResetAt(){
  try{return JSON.parse(fs.readFileSync(STATS_RESET_PATH,'utf8')).resetAt||null;}
  catch(_){return null;}
}
function logSummary(history, evts) {
  const resetAt = statsResetAt();
  if (resetAt) {
    const t = Date.parse(resetAt);
    history = history.filter((h) => Date.parse(h.ts) >= t);
    evts = evts.filter((e) => Date.parse(e.ts) >= t);
  }
  const nums = (key) => history.map((h) => h[key]).filter((v) => typeof v === 'number');
  const avg = (a) => a.length ? Math.round(a.reduce((x, y) => x + y, 0) / a.length * 10) / 10 : null;
  const peak = (a) => a.length ? Math.max.apply(null, a) : null;
  const byType = {};
  evts.forEach((e) => { byType[e.type] = (byType[e.type] || 0) + 1; });
  const hourAgo = Date.now() - 3600000;
  const lastHour = evts.filter((e) => Date.parse(e.ts) >= hourAgo);
  const last = evts.length ? evts[evts.length - 1] : null;
  return {
    statsResetAt: resetAt,
    period: { from: history.length ? history[0].ts : null,
      to: history.length ? history[history.length - 1].ts : null,
      samples: history.length, sampleEverySeconds: Math.round(METRICS_INTERVAL_MS / 1000) },
    cpu: { avgPct: avg(nums('cpuPct')), peakPct: peak(nums('cpuPct')) },
    memory: { avgUsedPct: avg(nums('memUsedPct')), peakUsedPct: peak(nums('memUsedPct')) },
    load: { avg1m: avg(history.map((h) => h.load && h.load[0]).filter((v) => typeof v === 'number')),
      peak1m: peak(history.map((h) => h.load && h.load[0]).filter((v) => typeof v === 'number')) },
    events: { total: evts.length, byType,
      execCount: byType.exec || 0,
      lastHour: lastHour.length,
      eventsPerMinuteLastHour: Math.round(lastHour.length / 60 * 100) / 100,
      lastActivityAt: last ? last.ts : null, lastActivityType: last ? last.type : null },
    projects: Object.keys(registry.projects).length,
  };
}
const metricsTimer = setInterval(sampleMetrics, METRICS_INTERVAL_MS);
if (metricsTimer.unref) metricsTimer.unref();
setTimeout(sampleMetrics, 500).unref?.();


/* ---------------- backend agent runner (work runs ON this VM) ----------
 * Submitting work from the web starts a run here; the browser is only a
 * viewer/controller, so refresh / browser close / phone off do not stop
 * the work. Provider keys arrive only over the existing authenticated
 * channel to this VM, are stored AES-256-GCM encrypted at rest (server
 * key file mode 600 in .vm-log/), decrypted in memory only, and never
 * logged or returned. Run state + events persist under .vm-log/runs/;
 * after a server restart an unfinished run resumes from its checkpoint
 * with any in-flight tool marked unknown (verify, never blind redo). */
const RUNS_DIR = path.join(VM_LOG_DIR, 'runs');
const RUNNER_KEY_PATH = path.join(VM_LOG_DIR, 'runner.key');
try { fs.mkdirSync(RUNS_DIR, { recursive: true }); } catch (_) {}
function runnerKey() {
  try {
    const k = fs.readFileSync(RUNNER_KEY_PATH);
    if (k.length === 32) return k;
  } catch (_) {}
  const k = crypto.randomBytes(32);
  fs.writeFileSync(RUNNER_KEY_PATH, k, { mode: 0o600 });
  try { fs.chmodSync(RUNNER_KEY_PATH, 0o600); } catch (_) {}
  return k;
}
function encryptSecret(plain) {
  const iv = crypto.randomBytes(12);
  const c = crypto.createCipheriv('aes-256-gcm', runnerKey(), iv);
  const enc = Buffer.concat([c.update(String(plain || ''), 'utf8'), c.final()]);
  return { iv: iv.toString('base64'), tag: c.getAuthTag().toString('base64'),
    data: enc.toString('base64') };
}
function decryptSecret(blob) {
  if (!blob || !blob.data) return '';
  const d = crypto.createDecipheriv('aes-256-gcm', runnerKey(),
    Buffer.from(blob.iv, 'base64'));
  d.setAuthTag(Buffer.from(blob.tag, 'base64'));
  return Buffer.concat([d.update(Buffer.from(blob.data, 'base64')), d.final()]).toString('utf8');
}
const runs = new Map(); // id -> run object (agents hold decrypted keys in memory only)
function runPath(id) { return path.join(RUNS_DIR, id + '.json'); }
function persistRun(run) {
  const copy = Object.assign({}, run, {
    githubTokenEnc: run.githubToken ? encryptSecret(run.githubToken) : null,
    agents: run.agents.map((a) => {
      const c = Object.assign({}, a);
      c.apiKeyEnc = encryptSecret(a.apiKey || '');
      delete c.apiKey;
      return c;
    }),
  });
  delete copy.githubToken;
  const tmp = runPath(run.id) + '.tmp';
  try {
    fs.writeFileSync(tmp, JSON.stringify(copy), { mode: 0o600 });
    fs.renameSync(tmp, runPath(run.id));
  } catch (_) {}
}
/* Detailed work log helpers: files/args for Monitor, secrets scrubbed. */
function wlScrubText(v) {
  return String(v == null ? '' : v)
    .replace(/\b(sk-[A-Za-z0-9_-]{8,}|AIza[A-Za-z0-9_-]{10,}|ghp_[A-Za-z0-9]{10,}|github_pat_[A-Za-z0-9_]{10,}|xox[baprs]-[A-Za-z0-9-]{10,}|AKIA[A-Z0-9]{12,})\b/g, '***')
    .replace(/\b(Bearer|Basic)\s+[A-Za-z0-9._~+\/-]{8,}/g, '$1 ***')
    .replace(/((?:api[_-]?key|access[_-]?token|auth[_-]?token|token|secret|password|authorization|credential)["']?\s*[:=]\s*["']?)[^\s"',}]+/gi, '$1***');
}
function wlFilesFromArgs(tool, args) {
  args = (args && typeof args === 'object') ? args : {};
  const files = [];
  const add = (f) => { f = String(f || '').trim();
    if (f && !files.includes(f)) files.push(f.slice(0, 300)); };
  if (args.path) add(args.repo ? args.repo + '/' + String(args.path).replace(/^\//, '') : args.path);
  ['paths', 'files'].forEach((k) => { if (Array.isArray(args[k])) args[k].forEach(add); });
  if (args.file) add(args.file);
  if (args.command) (String(args.command)
    .match(/[\w@./-]+\.(?:js|mjs|cjs|ts|tsx|jsx|py|html|css|json|md|sh|ya?ml|toml|txt|kt|java|go|rs|c|cpp|h|sql|env)\b/g) || [])
    .forEach(add);
  return files;
}
function wlArgsSummary(tool, args) {
  args = (args && typeof args === 'object') ? args : {};
  const bits = [];
  ['action', 'agent', 'projectId', 'employeeId', 'repo', 'path', 'query', 'topic', 'server', 'title', 'name', 'url']
    .forEach((k) => { if (args[k] != null && String(args[k]) !== '')
      bits.push(k + '=' + wlScrubText(String(args[k])).slice(0, 120)); });
  if (args.command) bits.push('command=' + wlScrubText(String(args.command)).slice(0, 200));
  if (args.task) bits.push('task=' + wlScrubText(String(args.task)).slice(0, 200));
  if (args.message) bits.push('message=' + wlScrubText(String(args.message)).slice(0, 120));
  if (args.content != null) bits.push('content=' + String(args.content).length + ' chars');
  if (args.prompt != null) bits.push('prompt=' + String(args.prompt).length + ' chars');
  return bits.join(' · ');
}
const runSubscribers = new Map(); /* runId -> Set<res> live SSE viewers */
function sseSend(res, event, obj) {
  try { res.write('event: ' + event + '\ndata: ' + JSON.stringify(obj) + '\n\n'); }
  catch (_) {}
}
function runEvent(run, type, actor, detail, data) {
  const ev = { seq: ++run.seq, ts: new Date().toISOString(), type,
    actor: actor || 'system',
    detail: wlScrubText(String(detail || '')).slice(0, 2000) };
  if (data !== undefined) ev.data = data;
  run.events.push(ev);
  if (run.events.length > 2000) run.events.splice(0, run.events.length - 2000);
  run.updatedAt = ev.ts;
  logEvent('run.' + type, null, { runId: run.id, actor: ev.actor,
    detail: ev.detail.slice(0, 300) });
  persistRun(run);
  /* push small delta to live viewers instantly (no polling delay) */
  const subs = runSubscribers.get(run.id);
  if (subs) subs.forEach((res) => sseSend(res, 'run', { seq: ev.seq,
    status: run.status, event: ev,
    artifact: (type === 'show_output' && data && data.artifactId)
      ? (run.artifacts || []).find((a) => a.id === data.artifactId) || null : null,
    result: ['done','failed','cancelled'].includes(run.status) ? run.result : undefined,
    error: run.status === 'failed' ? run.error : undefined }));
  if (subs && ['done', 'failed', 'cancelled'].includes(run.status)
      && /^run_(finished|failed|cancelled)$/.test(type)) {
    subs.forEach((res) => { try { res.end(); } catch (_) {} });
    runSubscribers.delete(run.id);
  }
  return ev;
}
/* Run text (user text, messages with exec stdout / file reads, results,
   blackboard, artifacts) can hold pasted or printed secrets: before an
   export leaves the VM, remove this run's real keys and anything that
   looks like a credential. */
function scrubRunSecrets(run, value) {
  const secrets = run.agents.map((a) => a.apiKey).concat([run.githubToken, TOKEN])
    .filter((x) => x && String(x).length >= 8);
  const clean = (v) => {
    if (typeof v === 'string') {
      let t = v; secrets.forEach((sec) => { t = scrubSecret(t, sec); });
      return wlScrubText(t);
    }
    if (Array.isArray(v)) return v.map(clean);
    if (v && typeof v === 'object') {
      const o = {}; for (const [k, x] of Object.entries(v)) o[k] = clean(x); return o;
    }
    return v;
  };
  return clean(value);
}
function publicRun(run, since) {
  return { id: run.id, status: run.status, userText: run.userText,
    threadId: run.threadId || null, projectId: run.projectId || null,
    agentName: run.agentName, createdAt: run.createdAt, updatedAt: run.updatedAt,
    result: run.result || null, error: run.error || null,
    paused: !!run.paused, seq: run.seq,
    agents: run.agents.map((a) => ({ id: a.id, name: a.name, leader: !!a.leader,
      provider: a.provider, model: a.model, effort: a.effort, role: a.role,
      persona: a.persona, context: a.context, sourceName: a.sourceName || null,
      apiKey: 'masked (set)' })),
    artifacts: run.artifacts || [],
    blackboard: run.blackboard || [],
    usage: run.usage || {},
    events: run.events.filter((e) => e.seq > (since || 0)) };
}

/* provider call: same wire formats/effort as the web harness */
function providerEndpoint(agent) {
  let base = String(agent.baseUrl || '').trim().replace(/\/+$/, '');
  const kind = agent.kind || 'openai';
  if (kind === 'responses') return { kind,
    url: /\/responses$/.test(base) ? base : base + '/responses',
    headers: { 'Content-Type': 'application/json',
      Authorization: 'Bearer ' + agent.apiKey } };
  if (kind === 'anthropic') return { kind,
    url: /\/messages$/.test(base) ? base : base + '/messages',
    headers: { 'Content-Type': 'application/json', 'x-api-key': agent.apiKey,
      'anthropic-version': '2023-06-01' } };
  return { kind: 'openai', gemini: !!agent.gemini,
    url: /\/chat\/completions$/.test(base) ? base : base + '/chat/completions',
    headers: { 'Content-Type': 'application/json',
      Authorization: 'Bearer ' + agent.apiKey } };
}
/* tokIn is always the FULL prompt size, so uncached = tokIn - tokCached for
   every provider. Anthropic reports input_tokens WITHOUT the cached part
   (cache_read / cache_creation are separate), the others include it. */
function usageOf(json, kind) {
  const u = (json && (json.usage || json.usageMetadata)) || {};
  const cacheRead = (u.prompt_tokens_details && u.prompt_tokens_details.cached_tokens)
    || (u.input_tokens_details && u.input_tokens_details.cached_tokens)
    || u.cache_read_input_tokens || u.cached_tokens || u.prompt_cache_hit_tokens
    || u.cachedContentTokenCount || 0;
  const base = u.input_tokens || u.prompt_tokens || u.promptTokenCount || 0;
  const tokIn = kind === 'anthropic'
    ? base + cacheRead + (u.cache_creation_input_tokens || 0) : base;
  return { tokCached: Math.min(cacheRead, tokIn || cacheRead), tokIn,
    tokOut: u.output_tokens || u.completion_tokens || u.candidatesTokenCount || 0 };
}
/* Anthropic only caches what is marked. Mark the stable prefix (system, last
   tool definition) and the newest message, on a request-time copy so the
   stored history never accumulates markers (max 4 per request). */
function anthropicCached(system, messages, tools) {
  const mark = { type: 'ephemeral' };
  const sys = [{ type: 'text', text: String(system || ''), cache_control: mark }];
  const msgs = messages.slice();
  const last = msgs[msgs.length - 1];
  if (last && last.role) {
    if (typeof last.content === 'string') {
      msgs[msgs.length - 1] = Object.assign({}, last,
        { content: [{ type: 'text', text: last.content, cache_control: mark }] });
    } else if (Array.isArray(last.content)) {
      const blocks = last.content.slice();
      for (let i = blocks.length - 1; i >= 0; i--) {
        if (blocks[i] && /^(text|tool_result|tool_use|image)$/.test(blocks[i].type)) {
          blocks[i] = Object.assign({}, blocks[i], { cache_control: mark }); break;
        }
      }
      msgs[msgs.length - 1] = Object.assign({}, last, { content: blocks });
    }
  }
  const toolDefs = (tools || []).map((t, i, a) => i === a.length - 1
    ? Object.assign({}, t, { cache_control: mark }) : t);
  return { system: sys, messages: msgs, tools: toolDefs };
}
const runAborts = new Map(); /* runId -> Set<AbortController> for real cancel */
async function callProvider(agent, system, messages, tools, runId) {
  const ep = providerEndpoint(agent);
  const eff = String(agent.effort || 'Low').toLowerCase();
  let body;
  if (ep.kind === 'responses') {
    body = { model: agent.model,
      input: [{ role: 'system', content: system }].concat(messages.map((m) =>
        m && m.type ? m : { role: m.role,
          content: typeof m.content === 'string' ? m.content : JSON.stringify(m.content) })),
      reasoning: { effort: eff }, stream: false };
    if (tools.length) body.tools = tools.map((t) => ({ type: 'function',
      name: t.name, description: t.description, parameters: t.params }));
  } else if (ep.kind === 'anthropic') {
    const budgets = { low: 1024, medium: 4096, high: 8192, max: 16384 };
    const budget = budgets[eff] || 1024;
    const cached = anthropicCached(system, messages, tools.map((t) => ({ name: t.name,
      description: t.description, input_schema: t.params })));
    body = { model: agent.model, max_tokens: budget + 32768, system: cached.system,
      messages: cached.messages, thinking: { type: 'enabled', budget_tokens: budget } };
    if (tools.length) body.tools = cached.tools;
  } else {
    body = { model: agent.model,
      messages: [{ role: 'system', content: system }].concat(messages) };
    if (tools.length) body.tools = tools.map((t) => ({ type: 'function',
      function: { name: t.name, description: t.description, parameters: t.params } }));
    const pname = String(agent.provider || '');
    if (ep.gemini) body.reasoning_effort = { low: 'low', medium: 'medium', high: 'high', max: 'high' }[eff] || 'low';
    else if (/^(OpenAI|xAI|OpenRouter)/.test(pname)) {
      body.reasoning_effort = { low: 'low', medium: 'medium', high: 'high', max: 'high' }[eff] || 'low';
    }
  }
  async function attempt() {
    const ctrl = new AbortController();
    const timer = setTimeout(() => ctrl.abort(), 240000);
    if (runId) {
      if (!runAborts.has(runId)) runAborts.set(runId, new Set());
      runAborts.get(runId).add(ctrl);
    }
    try {
      const r = await fetch(ep.url, { method: 'POST', headers: ep.headers,
        body: JSON.stringify(body), signal: ctrl.signal });
      const text = await r.text();
      let json = null; try { json = JSON.parse(text); } catch (_) {}
      if (!r.ok) {
        const msg = (json && json.error && (json.error.message || json.error)) || text.slice(0, 400);
        const err = new Error((r.status === 429 || r.status === 503)
          ? 'model provider overloaded (HTTP ' + r.status + ') — try again in a bit'
          : 'provider HTTP ' + r.status + ': ' + msg);
        err.status = r.status;
        const ra = Number(r.headers.get('retry-after'));
        if (ra > 0) err.retryAfterMs = Math.min(ra * 1000, 10000);
        throw err;
      }
      if (ep.kind === 'responses') {
        const items = (json && json.output) || [];
        let out = (json && json.output_text) || '';
        if (!out) out = items.map((it) => ((it && it.content) || [])
          .map((p) => (p && p.text) || '').join('')).join('');
        return { text: String(out).trim(), assistant: items, usage: usageOf(json, 'responses'),
          toolCalls: items.filter((it) => it && it.type === 'function_call')
            .map((it) => { let args = {}; try { args = JSON.parse(it.arguments || '{}'); } catch (_) {}
              return { id: it.call_id || it.id, name: it.name, args }; }) };
      }
      if (ep.kind === 'anthropic') {
        const blocks = (json && json.content) || [];
        return { text: blocks.map((b) => b && b.type === 'text' ? b.text : '').join('').trim(),
          assistant: { role: 'assistant', content: blocks }, usage: usageOf(json, 'anthropic'),
          toolCalls: blocks.filter((b) => b && b.type === 'tool_use')
            .map((b) => ({ id: b.id, name: b.name, args: b.input || {} })) };
      }
      const msg = (json && json.choices && json.choices[0] && json.choices[0].message) || {};
      const c = msg.content;
      return { text: (Array.isArray(c)
          ? c.map((x) => x && (x.text || x.content) || '').join('')
          : String(c || '')).trim(),
        assistant: msg, usage: usageOf(json, 'openai'),
        toolCalls: (msg.tool_calls || []).map((t) => {
          let args = {}; try { args = JSON.parse(t.function.arguments || '{}'); } catch (_) {}
          return { id: t.id, name: t.function && t.function.name, args }; }) };
    } finally { clearTimeout(timer);
      if (runId && runAborts.has(runId)) runAborts.get(runId).delete(ctrl); }
  }
  /* bounded transient retry (Architecture rule): 429/503 or network
     pre-response failure, max 2 retries, backoff, Retry-After capped 10s.
     Same model, no fallback. Timeout aborts are not retried. */
  async function attemptTransient(retriesLeft) {
    try { return await attempt(); } catch (err) {
      const transient = err.status === 429 || err.status === 503
        || (!err.status && err.name !== 'AbortError'
          && /fetch failed|ECONNRESET|ECONNREFUSED|ETIMEDOUT|EAI_AGAIN|socket/i
            .test(String(err.message || err)));
      if (!transient || retriesLeft <= 0) throw err;
      const wait = err.retryAfterMs
        || Math.min(1500 * Math.pow(2, 2 - retriesLeft), 6000);
      await new Promise((res) => setTimeout(res, wait));
      return attemptTransient(retriesLeft - 1);
    }
  }
  try { return await attemptTransient(2); } catch (err) {
    /* effort step-down on 400/422, same as web; no other retry/fallback */
    if ((err.status === 400 || err.status === 422)) {
      if (body.reasoning_effort && body.reasoning_effort !== 'low') {
        body.reasoning_effort = 'low'; return attemptTransient(2);
      }
      if (body.reasoning_effort) { delete body.reasoning_effort; return attemptTransient(2); }
      if (body.thinking) { delete body.thinking; return attemptTransient(2); }
      if (body.reasoning && body.reasoning.effort !== 'low') {
        body.reasoning.effort = 'low'; return attemptTransient(2);
      }
      if (body.reasoning) { delete body.reasoning; return attemptTransient(2); }
    }
    throw err;
  }
}

/* tool definitions (same names/shapes as web harness) */
const WS_TOOLS = [
  { name: 'workspace_info', description: 'Workspace server/VM information: connection, CPU/RAM/disk, projects.',
    params: { type: 'object', properties: {}, required: [] } },
  { name: 'workspace_metrics', description: 'Live VM metrics: CPU per core, load, RAM, disk, containers, projects, top processes, log summary.',
    params: { type: 'object', properties: {}, required: [] } },
  { name: 'workspace_project', description: 'Projects on the workspace server: action create/list/open. A project is a folder for a piece of work; projectId scopes exec/files/git.',
    params: { type: 'object', properties: { action: { type: 'string', enum: ['create', 'list', 'open'] },
      projectId: { type: 'string' }, name: { type: 'string' } }, required: ['action'] } },
  { name: 'workspace_exec', description: 'Run a command in a project on the VM and get the real result. employeeId optionally scopes to a subdir inside the project.',
    params: { type: 'object', properties: { projectId: { type: 'string' }, employeeId: { type: 'string' },
      command: { type: 'string' }, timeoutMs: { type: 'number' } }, required: ['projectId', 'command'] } },
  { name: 'workspace_files', description: 'Files inside a project: action list/read/write with path (write also content). Reading a file that is unchanged since you last read or wrote it returns a short unchanged note (sha, size) instead of the content again; pass force:true to get the content anyway.',
    params: { type: 'object', properties: { action: { type: 'string', enum: ['list', 'read', 'write'] },
      projectId: { type: 'string' }, employeeId: { type: 'string' }, path: { type: 'string' },
      content: { type: 'string' },
      force: { type: 'boolean', description: 'read: send the content again even if it is unchanged since you last read or wrote it' } },
      required: ['action', 'projectId'] } },
  { name: 'workspace_git', description: 'Git inside a project: clone (url), status, diff, commit (message), push, pull (origin; uses connected GitHub token safely when present, token never stored in git config).',
    params: { type: 'object', properties: { action: { type: 'string', enum: ['clone', 'status', 'diff', 'commit', 'push', 'pull'] },
      projectId: { type: 'string' }, employeeId: { type: 'string' }, url: { type: 'string' },
      message: { type: 'string' } }, required: ['action', 'projectId'] } },
];
const GITHUB_RUN_TOOL = { name: 'github',
  description: 'GitHub with the user-connected token (masked, never shown). Actions: list_repos, read_file (repo,path), list_tree (repo,path?), search_code (query), list_issues (repo), create_issue (repo,title,body), comment_issue (repo,number,body), list_prs (repo), create_pr (repo,title,head,base,body), commit_file (repo,path,content,message,branch?). repo is owner/name. To work in a repo on the VM: clone it as a project (workspace_project create + workspace_git clone, or user Clone to VM button), edit files, commit, workspace_git push.',
  params: { type: 'object', properties: {
    action: { type: 'string', enum: ['list_repos', 'read_file', 'list_tree', 'search_code', 'list_issues', 'create_issue', 'comment_issue', 'list_prs', 'create_pr', 'commit_file'] },
    repo: { type: 'string' }, path: { type: 'string' }, query: { type: 'string' },
    title: { type: 'string' }, body: { type: 'string' }, number: { type: 'number' },
    head: { type: 'string' }, base: { type: 'string' }, content: { type: 'string' },
    message: { type: 'string' }, branch: { type: 'string' } }, required: ['action'] } };
const SHARED_TOOLS = WS_TOOLS.concat([GITHUB_RUN_TOOL,
  { name: 'validate_project', description: 'Machine check of a project folder, no model tokens: syntax of .js/.mjs/.cjs, .json, .py, .sh, HTML structure with inline scripts, CSS braces. Nothing is executed. Returns only the failing files (path + error) plus a path/size/sha digest of the files, so a result that passes needs no re-reading and a failure names exactly what to fix. Optional paths[] limits it to files/folders.',
    params: { type: 'object', properties: { projectId: { type: 'string' }, employeeId: { type: 'string' },
      paths: { type: 'array', items: { type: 'string' } } }, required: ['projectId'] } },
  { name: 'run_status', description: 'Who did what in this run so far: per agent calls, tool calls, tokens in/out, cached vs uncached input, active tasks; leader vs employee split; repeated reads avoided; capacity (parallel slots, active, queued).',
    params: { type: 'object', properties: {}, required: [] } },
  { name: 'read_result', description: 'Open the rest of a long reply that was stored and shortened (id like res-3), in slices.',
    params: { type: 'object', properties: { id: { type: 'string' }, offset: { type: 'number' }, length: { type: 'number' } }, required: ['id'] } },
  { name: 'blackboard_post', description: 'Post to the shared blackboard every agent in this run can read.',
    params: { type: 'object', properties: { topic: { type: 'string' }, text: { type: 'string' } }, required: ['text'] } },
  { name: 'blackboard_read', description: 'Read shared blackboard posts (optional topic filter).',
    params: { type: 'object', properties: { topic: { type: 'string' } }, required: [] } },
  { name: 'peer_message', description: 'Send a message to another agent in this run (recorded; they see it in the run log/blackboard).',
    params: { type: 'object', properties: { to: { type: 'string' }, text: { type: 'string' } }, required: ['to', 'text'] } },
  { name: 'show_output', description: 'Show output to the user in chat: kind diagram/chart/table/code/html/text with title and content. For a website preview use kind html with the COMPLETE assembled HTML file only — partial fragments (.part, style/script only) are shown as code with no preview. Stored as a run artifact and delivered to the chat.',
    params: { type: 'object', properties: { kind: { type: 'string' }, title: { type: 'string' },
      content: { type: 'string' } }, required: ['content'] } },
]);
const MAIN_RUN_TOOLS = SHARED_TOOLS.concat([
  { name: 'give_task_to_agent', description: 'Give a task to one of your employees and get its result back.',
    params: { type: 'object', properties: { agent: { type: 'string' }, task: { type: 'string' },
      priority: { type: 'string', enum: ['background', 'normal', 'high'] } }, required: ['agent', 'task'] } },
  { name: 'create_employee', description: 'Create a new employee reusing a configured API key (source_agent, default you) with name/role/model/effort; persona/context yours to set or leave default.',
    params: { type: 'object', properties: { name: { type: 'string' }, role: { type: 'string' },
      persona: { type: 'string' }, context: { type: 'string' }, model: { type: 'string' },
      effort: { type: 'string', enum: ['Low', 'Medium', 'High', 'Max'] },
      source_agent: { type: 'string' }, chat_link: { type: 'string' } }, required: ['name'] } },
  { name: 'update_employee', description: 'Update an employee: name/role/persona/context/model/effort/key source/chatbot link. Only fields passed change.',
    params: { type: 'object', properties: { agent: { type: 'string' }, name: { type: 'string' },
      role: { type: 'string' }, persona: { type: 'string' }, context: { type: 'string' },
      model: { type: 'string' }, effort: { type: 'string', enum: ['Low', 'Medium', 'High', 'Max'] },
      source_agent: { type: 'string' }, chat_link: { type: 'string' } }, required: ['agent'] } },
  { name: 'delete_employee', description: 'Delete an employee by name.',
    params: { type: 'object', properties: { agent: { type: 'string' } }, required: ['agent'] } },
  { name: 'plan_pipeline', description: 'Plan work as cards (DAG): cards [{id,title,agent,task,dependsOn[]}]. Returns the plan; run_pipeline executes it.',
    params: { type: 'object', properties: { cards: { type: 'array', items: { type: 'object' } } }, required: ['cards'] } },
  { name: 'run_pipeline', description: 'Run a whole plan in one call. cards [{id,title,task,dependsOn[],agent?,role?,model?,effort?,persona?,context?}]: independent cards run in parallel waves (by capacity), dependents after their dependencies. A card goes to the employee named in agent (created from your key with the role/model/effort/persona/context you give, if it does not exist yet). With no agent it is routed to the least busy employee of a matching role, and one is created when all are busy and capacity has room. agent "self" runs the card yourself. Each employee gets only its card, plus short summaries of the cards it depends on; its reply comes back short. Optional per card: check:true with projectId (and paths[]) runs validate_project on the result by machine and sends only the failing files back to the same employee for up to checkRetries (default 1, max 3) targeted fixes, then reports pass/fail in the card result.',
    params: { type: 'object', properties: { cards: { type: 'array', items: { type: 'object', properties: {
      id: { type: 'string' }, title: { type: 'string' }, task: { type: 'string' },
      dependsOn: { type: 'array', items: { type: 'string' } }, agent: { type: 'string' },
      role: { type: 'string' }, model: { type: 'string' },
      effort: { type: 'string', enum: ['Low', 'Medium', 'High', 'Max'] },
      persona: { type: 'string' }, context: { type: 'string' },
      projectId: { type: 'string' }, employeeId: { type: 'string' },
      check: { type: 'boolean' }, checkRetries: { type: 'number' },
      paths: { type: 'array', items: { type: 'string' } } } } } }, required: ['cards'] } },
  { name: 'site_access', description: 'Run/site state information (agents masked, run status, blackboard, artifacts). Browser-only actions (chats UI, model testing, chatbot bridge) are honestly unavailable in backend runs.',
    params: { type: 'object', properties: { action: { type: 'string' } }, required: ['action'] } },
]);
const EMP_RUN_TOOLS = SHARED_TOOLS.concat([
  { name: 'use_chatbot', description: 'Send a prompt to your own chatbot and get its reply.',
    params: { type: 'object', properties: { prompt: { type: 'string' } }, required: ['prompt'] } },
  { name: 'draw_diagram', description: 'Show a diagram to the user (stored as artifact, delivered to chat).',
    params: { type: 'object', properties: { title: { type: 'string' }, content: { type: 'string' } }, required: ['content'] } },
  { name: 'draw_chart', description: 'Show a chart to the user (stored as artifact, delivered to chat).',
    params: { type: 'object', properties: { title: { type: 'string' }, content: { type: 'string' } }, required: ['content'] } },
]);

function findRunEmployee(run, name) {
  const wanted = String(name || '').trim().toLowerCase();
  const workers = run.agents.filter((a) => !a.leader);
  return workers.find((a) => a.name.toLowerCase() === wanted)
    || workers.find((a) => wanted && a.name.toLowerCase().includes(wanted)) || null;
}
function employeeSystem(run, a) {
  const lines = ['You are ' + a.name + (a.role ? ' (' + a.role + ')' : '') + '.',
    'Your leader is the Main Agent. This run executes on the workspace VM backend; ' +
    'the user may close the browser — work continues here. Tools: workspace_info, ' +
    'workspace_metrics, workspace_project (create/list/open; a project folder scopes ' +
    'the work), workspace_exec, workspace_files, workspace_git (projectId scopes; ' +
    'employeeId optional subdir), validate_project, run_status, read_result, ' +
    'blackboard_post/read, peer_message, show_output, draw_diagram, draw_chart, use_chatbot. ' +
    'How this run works: the project folder is shared, your final reply goes into ' +
    "the Leader's context and stays there for every later round, so the files hold " +
    'the detail and a short summary (what was done, file paths, validation result) is ' +
    'what comes back. validate_project checks files by machine; a file you read or wrote ' +
    'and did not change is not sent again.'];
  if (a.persona && a.persona.trim()) lines.push(a.persona.trim());
  if (a.context && a.context.trim()) lines.push(a.context.trim());
  return lines.join('\n');
}
/* capacity: parallel delegations limited by machine cores (waves) */
const MAX_PARALLEL = Math.max(1, Math.min(8,
  intEnv('WORKSPACE_MAX_PARALLEL_AGENTS', os.cpus().length || 4)));
let delegActive = 0; const delegQueue = [];
function delegSlot(priority) {
  return new Promise((resolve) => {
    const item = { priority: priority === 'high' ? 0 : priority === 'background' ? 2 : 1, resolve };
    delegQueue.push(item);
    delegQueue.sort((a, b) => a.priority - b.priority);
    pumpDeleg();
  });
}
function pumpDeleg() {
  while (delegActive < MAX_PARALLEL && delegQueue.length) {
    delegActive++;
    delegQueue.shift().resolve(() => { delegActive--; pumpDeleg(); });
  }
}
/* Pause/cancel apply to every loop. User steers are for the Leader: only the
   run's top-level loop takes them, so an Employee round can never swallow
   a note meant for the Leader. */
async function gateRun(run, takeSteers) {
  while (run.paused && !run.cancelled) {
    await new Promise((r) => setTimeout(r, 500));
  }
  if (takeSteers && run.steers && run.steers.length) {
    const notes = run.steers.splice(0, run.steers.length);
    persistRun(run);
    return notes;
  }
  return null;
}
async function workspaceToolServer(run, agent, name, args, loop) {
  const j = (o) => JSON.stringify(o, null, 1);
  if (name === 'workspace_info') {
    const m = await collectMetrics(false);
    return j({ ok: true, available: true, state: 'connected (backend run on VM)',
      cpu: m.cpu, memory: m.memory, disk: m.disk, uptimeSeconds: m.uptimeSeconds,
      projects: m.projects, root: ROOT });
  }
  if (name === 'workspace_metrics') {
    const m = await collectMetrics(true);
    const history = readMetricsHistory(360);
    return j({ ok: true, metrics: m, summary: logSummary(history, readEventsFile(5000)) });
  }
  if (name === 'workspace_project') {
    const act = String(args.action || 'list').toLowerCase();
    if (act === 'list') {
      return j({ ok: true, projects: Object.values(registry.projects).map(publicProject) });
    }
    const pid = (args.projectId && validId(args.projectId)) ? args.projectId
      : slugify(args.name || args.projectId || '');
    if (!pid) return j({ ok: false, error: 'workspace_project ' + act + ' needs projectId or name' });
    const r = await createProject({ id: pid, name: args.name || pid });
    if (r.error) return j({ ok: false, error: r.error });
    return j({ ok: true, created: r.created, project: publicProject(r.project) });
  }
  const scope = scopeDir(args.projectId, args.employeeId);
  if (scope.error) return j({ ok: false, error: scope.error });
  if (name === 'workspace_exec') {
    if (!String(args.command || '').trim()) return j({ ok: false, error: 'workspace_exec needs command' });
    const timeoutMs = Math.min(MAX_TIMEOUT_MS, Math.max(100, Number(args.timeoutMs) || DEFAULT_TIMEOUT_MS));
    const r = await runCommand(scope.project, scope.dir, String(args.command), timeoutMs);
    logEvent('exec', scope.project.id, { employeeId: args.employeeId || null,
      exitCode: r.exitCode, timedOut: r.timedOut, durationMs: r.durationMs, via: 'backend-run' });
    return j(Object.assign({ ok: true, mode: scope.project.mode }, r));
  }
  if (name === 'workspace_files') {
    const act = String(args.action || 'list').toLowerCase();
    if (act === 'list') {
      const target = resolveInside(scope.dir, args.path || '.');
      if (!target) return j({ ok: false, error: 'path escapes the project directory' });
      if (!fs.existsSync(target) || !fs.statSync(target).isDirectory()) {
        return j({ ok: false, error: 'path is not a directory' });
      }
      const entries = fs.readdirSync(target, { withFileTypes: true }).map((e) => {
        let size = null; try { size = fs.statSync(path.join(target, e.name)).size; } catch (_) {}
        return { name: e.name, type: e.isDirectory() ? 'dir' : 'file', size };
      }).sort((a, b) => a.name.localeCompare(b.name));
      return j({ ok: true, path: args.path || '.', entries });
    }
    if (act === 'read') {
      const target = resolveInside(scope.dir, args.path || '');
      if (!target) return j({ ok: false, error: 'path escapes the project directory' });
      if (!fs.existsSync(target) || !fs.statSync(target).isFile()) return j({ ok: false, error: 'file not found' });
      const size = fs.statSync(target).size;
      if (size > MAX_FILE_BYTES) return j({ ok: false, error: 'file too large (' + size + ' bytes)' });
      const text = fs.readFileSync(target, 'utf8');
      const sha = fileSha(text);
      const reads = loop ? loopReadsFor(loop) : null;
      const key = readKey(args, args.path);
      const seen = reads && reads.get(key);
      if (seen && seen.sha === sha && !args.force) {
        runStats(run).readsAvoided++;
        return j({ ok: true, path: args.path, size, sha, unchanged: true,
          note: 'Unchanged since ' + seen.how + ' (step ' + seen.step + '): same content (sha ' + sha +
            '), not sent again; it is still in your context above. Pass force:true to read it again.' });
      }
      const readId = 'r' + (run.readSeq = (run.readSeq || 0) + 1);
      if (reads) reads.set(key, { sha, readId, how: 'you read it', step: loop.length });
      return j({ ok: true, path: args.path, size, sha, readId, content: text });
    }
    if (act === 'write') {
      if (typeof args.content !== 'string') return j({ ok: false, error: 'content (string) is required' });
      if (!args.path || args.path === '.') return j({ ok: false, error: 'path is required' });
      const target = resolveInside(scope.dir, args.path);
      if (!target) return j({ ok: false, error: 'path escapes the project directory' });
      fs.mkdirSync(path.dirname(target), { recursive: true });
      const verified = resolveInside(scope.dir, args.path);
      if (!verified) return j({ ok: false, error: 'path escapes the project directory' });
      fs.writeFileSync(verified, args.content);
      if (loop) {
        loopReadsFor(loop).set(readKey(args, args.path),
          { sha: fileSha(args.content), readId: null, how: 'you wrote it', step: loop.length });
        let w = loopWrites.get(loop); if (!w) loopWrites.set(loop, (w = new Set()));
        w.add(path.posix.normalize(String(args.path)));
      }
      logEvent('file.write', scope.project.id,
        { employeeId: args.employeeId || null, path: args.path, via: 'backend-run' });
      return j({ ok: true, path: args.path, size: Buffer.byteLength(args.content), sha: fileSha(args.content) });
    }
    return j({ ok: false, error: 'action must be list|read|write' });
  }
  if (name === 'workspace_git') {
    const r = await gitAction(scope.dir, Object.assign({}, args, { githubToken: run.githubToken || null }));
    if (r.error) return j({ ok: false, error: r.error });
    logEvent('git', scope.project.id, { employeeId: args.employeeId || null,
      action: args.action, exitCode: r.result.exitCode, via: 'backend-run' });
    return j(Object.assign({ ok: true, action: args.action }, r.result));
  }
  return j({ ok: false, error: 'unknown workspace tool ' + name });
}
async function githubToolServer(run, args) {
  const token = run.githubToken;
  if (!token) return 'GitHub error: GitHub is not connected. The user can '
    + 'connect it with the GitHub icon below the composer.';
  const base = process.env.GITHUB_API_BASE || 'https://api.github.com';
  async function gh(path, opts) {
    const r = await fetch(base + path, {
      method: (opts && opts.method) || 'GET',
      headers: { Authorization: 'Bearer ' + token,
        Accept: 'application/vnd.github+json',
        'Content-Type': 'application/json' },
      body: opts && opts.body ? JSON.stringify(opts.body) : undefined });
    const j = await r.json().catch(() => ({}));
    if (!r.ok) throw new Error('GitHub HTTP ' + r.status + ': ' + (j.message || 'failed'));
    return j;
  }
  const a = args.action, repo = args.repo;
  try {
    let out;
    if (a === 'list_repos') out = (await gh('/user/repos?per_page=100&sort=updated'))
      .map((r) => ({ full_name: r.full_name, private: r.private, clone_url: r.clone_url, default_branch: r.default_branch }));
    else if (a === 'read_file') { const j = await gh('/repos/' + repo + '/contents/' + encodeURI(args.path || ''));
      out = { path: j.path, sha: j.sha, content: j.content ? Buffer.from(j.content, 'base64').toString('utf8') : '' }; }
    else if (a === 'list_tree') { const j = await gh('/repos/' + repo + '/contents/' + encodeURI(args.path || ''));
      out = Array.isArray(j) ? j.map((x) => ({ name: x.name, path: x.path, type: x.type })) : j; }
    else if (a === 'search_code') { const j = await gh('/search/code?q=' + encodeURIComponent(args.query || ''));
      out = { total: j.total_count, items: (j.items || []).slice(0, 30).map((x) => ({ repo: x.repository.full_name, path: x.path })) }; }
    else if (a === 'list_issues') out = (await gh('/repos/' + repo + '/issues?state=open&per_page=50'))
      .map((x) => ({ number: x.number, title: x.title, state: x.state }));
    else if (a === 'create_issue') { const j = await gh('/repos/' + repo + '/issues',
      { method: 'POST', body: { title: args.title, body: args.body || '' } });
      out = { number: j.number, url: j.html_url }; }
    else if (a === 'comment_issue') { const j = await gh('/repos/' + repo + '/issues/' + args.number + '/comments',
      { method: 'POST', body: { body: args.body || '' } }); out = { url: j.html_url }; }
    else if (a === 'list_prs') out = (await gh('/repos/' + repo + '/pulls?state=open&per_page=50'))
      .map((x) => ({ number: x.number, title: x.title, head: x.head && x.head.ref, base: x.base && x.base.ref }));
    else if (a === 'create_pr') { const j = await gh('/repos/' + repo + '/pulls',
      { method: 'POST', body: { title: args.title, head: args.head, base: args.base || 'main', body: args.body || '' } });
      out = { number: j.number, url: j.html_url }; }
    else if (a === 'commit_file') {
      let sha = null;
      try { sha = (await gh('/repos/' + repo + '/contents/' + encodeURI(args.path))).sha; } catch (_) {}
      const body = { message: args.message || ('Update ' + args.path),
        content: Buffer.from(String(args.content || ''), 'utf8').toString('base64') };
      if (sha) body.sha = sha;
      if (args.branch) body.branch = args.branch;
      const j = await gh('/repos/' + repo + '/contents/' + encodeURI(args.path),
        { method: 'PUT', body });
      out = { commit: j.commit && j.commit.sha, path: args.path };
    } else return 'GitHub error: unknown action ' + a;
    return scrubSecret(JSON.stringify(out).slice(0, 30000), token);
  } catch (e) { return 'GitHub error: ' + scrubSecret(e.message, token); }
}

/* ---------------- efficiency: results, read dedupe, compaction ----------------
 * Information/structure for the agents, never limits on what they may do:
 *  - long Employee replies come back to the Leader as a short summary; the full
 *    text is stored and readable (read_result), so it is not resent each round
 *  - re-reading an unchanged file returns a tiny "unchanged" note (force:true
 *    reads it again); machine checks (validate_project) replace model re-reads
 *  - old, bulky tool output is compacted in big batches, so the start of the
 *    conversation stays byte-identical between rounds (provider prefix cache)
 */
const RESULT_INLINE_CHARS = 2500;
const RESULT_STORE_CHARS = 200000;
const COMPACT_KEEP = 12;          // newest tool results always stay verbatim
const COMPACT_MIN = 1500;         // shorter results are never touched
const COMPACT_BATCH = 60000;      // compact only when old results hold this much
const COMPACT_MARK = '…[compacted: ';
function runStats(run) {
  return run.stats || (run.stats = { readsAvoided: 0, compactions: 0, compactedChars: 0 });
}
function shortenResult(run, who, text) {
  text = String(text == null ? '' : text);
  if (text.length <= RESULT_INLINE_CHARS) return text;
  run.results = run.results || {};
  const id = 'res-' + (run.resultSeq = (run.resultSeq || 0) + 1);
  run.results[id] = { id, from: who, chars: text.length, ts: new Date().toISOString(),
    text: text.slice(0, RESULT_STORE_CHARS) };
  return text.slice(0, 2000) + '\n…[' + (text.length - 2000) + ' more chars from ' + who +
    ' stored as ' + id + '. The files in the project folder hold the work; open the rest of ' +
    'this reply with read_result {id:"' + id + '"} if you need it]';
}
function readResult(run, args) {
  const r = (run.results || {})[String(args.id || '')];
  if (!r) return 'No stored result "' + args.id + '". Stored: ' +
    (Object.keys(run.results || {}).join(', ') || 'none') + '.';
  const off = Math.max(0, Number(args.offset) || 0);
  const len = Math.min(20000, Math.max(1, Number(args.length) || 8000));
  const part = r.text.slice(off, off + len);
  return part + (off + len < r.text.length
    ? '\n…[' + (r.text.length - off - len) + ' more chars; call again with offset ' + (off + len) + ']' : '');
}
const loopWrites = new WeakMap(); // files written through workspace_files, per conversation
const loopReads = new WeakMap(); // one read-memory per conversation (messages array)
function loopReadsFor(loop) {
  let m = loopReads.get(loop);
  if (!m) { m = new Map(); loopReads.set(loop, m); }
  return m;
}
function resultSlots(messages) {
  const slots = [];
  messages.forEach((m) => {
    if (!m) return;
    if (m.role === 'tool' && typeof m.content === 'string')
      slots.push({ get: () => m.content, set: (v) => { m.content = v; } });
    else if (m.type === 'function_call_output' && typeof m.output === 'string')
      slots.push({ get: () => m.output, set: (v) => { m.output = v; } });
    else if (m.role === 'user' && Array.isArray(m.content))
      m.content.forEach((b) => {
        if (b && b.type === 'tool_result' && typeof b.content === 'string')
          slots.push({ get: () => b.content, set: (v) => { b.content = v; } });
      });
  });
  return slots;
}
function compactOldResults(messages) {
  const slots = resultSlots(messages);
  const old = slots.slice(0, Math.max(0, slots.length - COMPACT_KEEP));
  const cand = old.filter((sl) => { const c = sl.get(); return c.length > COMPACT_MIN && !c.includes(COMPACT_MARK); });
  const total = cand.reduce((a, sl) => a + sl.get().length, 0);
  if (total < COMPACT_BATCH) return null;
  const reads = loopReads.get(messages);
  let saved = 0;
  cand.forEach((sl) => {
    const c = sl.get();
    if (reads) for (const m of c.matchAll(/"readId":\s*"(r\d+)"/g))
      for (const [k, v] of reads) if (v.readId === m[1]) reads.delete(k); // full content gone: a re-read must return it
    const next = c.slice(0, 500) + '\n' + COMPACT_MARK + (c.length - 750) +
      ' chars of older tool output removed to keep the context small; run the tool again if you need it]…\n' + c.slice(-250);
    saved += c.length - next.length;
    sl.set(next);
  });
  return { results: cand.length, chars: saved };
}
function fileSha(text) { return crypto.createHash('sha1').update(text).digest('hex').slice(0, 10); }
function readKey(args, rel) {
  return String(args.employeeId || '') + '|' + String(args.projectId || '') + '|' + path.posix.normalize(String(rel || ''));
}

/* Machine validation (Checker & Merger, first stage): parse-only checks, no
   project code is executed and no model tokens are spent. */
const VALIDATE_SKIP_DIRS = new Set(['node_modules', '.git', 'dist', 'build', '__pycache__', '.venv', 'venv', '.next', 'coverage']);
const HTML_VOID = new Set(['area', 'base', 'br', 'col', 'embed', 'hr', 'img', 'input', 'link', 'meta', 'param', 'source', 'track', 'wbr']);
const HTML_OPTIONAL_END = new Set(['p', 'li', 'dt', 'dd', 'tr', 'td', 'th', 'thead', 'tbody', 'tfoot', 'option', 'optgroup', 'colgroup', 'caption', 'rt', 'rp']);
function checkHtml(text) {
  const errs = [];
  const stack = [];
  const re = /<!--[\s\S]*?-->|<(\/?)([a-zA-Z][\w:-]*)((?:"[^"]*"|'[^']*'|[^>"'])*)>/g;
  let m;
  while ((m = re.exec(text))) {
    if (!m[2]) continue;
    const tag = m[2].toLowerCase();
    if (!m[1]) {
      if (/\/\s*$/.test(m[3]) || HTML_VOID.has(tag)) continue;
      if (tag === 'script' || tag === 'style') {
        const end = text.toLowerCase().indexOf('</' + tag, re.lastIndex);
        if (end < 0) { errs.push('<' + tag + '> is never closed'); break; }
        if (tag === 'script' && !/\bsrc\s*=/.test(m[3]) && !/type\s*=\s*["']?(module|application\/json|application\/ld\+json|text\/template|text\/babel|importmap)/i.test(m[3])) {
          try { new vm.Script(text.slice(re.lastIndex, end)); }
          catch (e) { errs.push('inline <script> syntax: ' + String(e.message).split('\n')[0]); }
        }
        const close = text.indexOf('>', end);
        re.lastIndex = close < 0 ? text.length : close + 1; // past the closing tag
        continue;
      }
      stack.push(tag);
    } else {
      const i = stack.lastIndexOf(tag);
      if (i < 0) { if (!HTML_OPTIONAL_END.has(tag)) errs.push('stray </' + tag + '>'); }
      else {
        // elements still open above the one being closed were never closed
        stack.slice(i + 1).filter((t) => !HTML_OPTIONAL_END.has(t))
          .forEach((t) => errs.push('<' + t + '> is not closed before </' + tag + '>'));
        stack.length = i;
      }
    }
    if (errs.length >= 5) break;
  }
  stack.filter((t) => !HTML_OPTIONAL_END.has(t)).slice(0, 3)
    .forEach((t) => errs.push('<' + t + '> is never closed'));
  return errs.slice(0, 5);
}
function checkCssBraces(text) {
  const t = text.replace(/\/\*[\s\S]*?\*\//g, '').replace(/"(?:\\.|[^"\\])*"|'(?:\\.|[^'\\])*'/g, '');
  let d = 0;
  for (const ch of t) { if (ch === '{') d++; else if (ch === '}') d--; if (d < 0) return ['unmatched }']; }
  return d ? ['unclosed { (' + d + ')'] : [];
}
async function validateProject(scope, args) {
  const base = fs.realpathSync(scope.dir);
  const only = Array.isArray(args.paths) && args.paths.length ? args.paths.map(String) : null;
  const files = [];
  const stack = [base];
  while (stack.length && files.length < 2000) {
    const d = stack.pop();
    let ents = []; try { ents = fs.readdirSync(d, { withFileTypes: true }); } catch (_) { continue; }
    for (const e of ents) {
      const fp = path.join(d, e.name);
      if (e.isSymbolicLink()) continue;
      if (e.isDirectory()) { if (!VALIDATE_SKIP_DIRS.has(e.name)) stack.push(fp); }
      else files.push(fp);
    }
  }
  const failed = [], digest = [], skipped = [];
  let checked = 0, spawned = 0;
  const tools = {};
  const have = async (cmd) => {
    if (cmd in tools) return tools[cmd];
    const r = await runFile(cmd, ['--version'], { timeout: 5000, env: childEnv() });
    return (tools[cmd] = r.exitCode === 0);
  };
  for (const fp of files.sort()) {
    const rel = path.relative(base, fp).split(path.sep).join('/');
    if (only && !only.some((o) => rel === o || rel.startsWith(o.replace(/\/?$/, '/')))) continue;
    let st; try { st = fs.statSync(fp); } catch (_) { continue; }
    if (st.size > MAX_FILE_BYTES) { skipped.push(rel + ' (over ' + MAX_FILE_BYTES + ' bytes)'); continue; }
    const ext = path.extname(rel).toLowerCase();
    const text = /^\.(js|mjs|cjs|json|html?|css|py|sh)$/.test(ext) ? fs.readFileSync(fp, 'utf8') : null;
    if (digest.length < 200) digest.push({ path: rel, bytes: st.size, sha: text != null ? fileSha(text) : undefined });
    if (text == null) continue;
    checked++;
    let errs = [];
    if (ext === '.json') { try { JSON.parse(text); } catch (e) { errs = [String(e.message).slice(0, 160)]; } }
    else if (ext === '.html' || ext === '.htm') errs = checkHtml(text);
    else if (ext === '.css') errs = checkCssBraces(text);
    else if (spawned < 300 && /^\.(js|mjs|cjs)$/.test(ext)) {
      spawned++;
      const r = await runFile(process.execPath, ['--check', fp], { timeout: 15000, env: childEnv() });
      if (r.exitCode !== 0) {
        const msg = String(r.stderr).split('\n').filter((l) => /Error/.test(l)).pop() || String(r.stderr).slice(0, 160);
        if (!/Cannot use import statement|Unexpected token 'export'|require is not defined/.test(msg)) errs = [msg.slice(0, 200)];
      }
    } else if (spawned < 300 && ext === '.py') {
      if (await have('python3')) {
        spawned++;
        const r = await runFile('python3', ['-c', 'import ast,sys;ast.parse(open(sys.argv[1]).read())', fp], { timeout: 15000, env: childEnv() });
        if (r.exitCode !== 0) errs = [String(r.stderr).trim().split('\n').pop().slice(0, 200)];
      } else skipped.push(rel + ' (python3 not installed)');
    } else if (spawned < 300 && ext === '.sh') {
      spawned++;
      const r = await runFile('sh', ['-n', fp], { timeout: 15000, env: childEnv() });
      if (r.exitCode !== 0) errs = [String(r.stderr).trim().split('\n').pop().slice(0, 200)];
    }
    if (errs.length) failed.push({ path: rel, errors: errs });
  }
  return { ok: failed.length === 0, checked, failed, skipped: skipped.slice(0, 20),
    digest, note: 'Parse-only checks (syntax, JSON, HTML structure + inline scripts, CSS braces). ' +
      'Nothing was executed. digest lists path/size/sha so unchanged files need no re-read.' };
}

/* Routing (Guard & Smart Router, first stage): who should take a pipeline card. */
function createRunEmployee(run, creator, args) {
  const src = args.source_agent
    ? (run.agents.find((a) => a.name.toLowerCase() === String(args.source_agent).toLowerCase())
      || findRunEmployee(run, args.source_agent))
    : run.agents[0];
  if (!src || !src.apiKey) return { error: 'No configured key source for new employee. Nothing created.' };
  let name = String(args.name || '').trim() || ('Employee ' + run.agents.length);
  let k = 2; const base = name;
  while (run.agents.some((a) => a.name.toLowerCase() === name.toLowerCase())) name = base + ' ' + (k++);
  const n = { id: ++run.nextAgentId, name, leader: false,
    role: String(args.role || 'Employee'), persona: String(args.persona || ''),
    context: String(args.context || ''), provider: src.provider, baseUrl: src.baseUrl,
    apiKey: src.apiKey, kind: src.kind, gemini: src.gemini,
    model: String(args.model || src.model),
    effort: ['Low', 'Medium', 'High', 'Max'].includes(args.effort) ? args.effort : 'Low',
    chatLink: String(args.chat_link || ''), sourceName: src.name };
  run.agents.push(n);
  runEvent(run, 'employee_created', creator.name, name + ' · ' + n.role + ' · ' + n.model,
    { employee: { name: n.name, role: n.role, persona: n.persona, context: n.context,
      model: n.model, effort: n.effort, provider: n.provider, sourceName: src.name,
      chatLink: n.chatLink } });
  persistRun(run);
  return { employee: n, message: 'Created employee ' + name + ' (' + n.role + ') on ' + n.model +
    ' effort ' + n.effort + ', reusing ' + src.name + "'s configured API key." };
}
function routeWorker(run, creator, card, plan) {
  const wanted = String(card.agent || '').trim();
  if (/^(self|me|main|leader|you)$/i.test(wanted)) return { self: true };
  const spec = { role: card.role, model: card.model, effort: card.effort,
    persona: card.persona, context: card.context, source_agent: card.source_agent };
  if (wanted) {
    const w = findRunEmployee(run, wanted);
    if (w) return { worker: w };
    const r = createRunEmployee(run, creator, Object.assign({ name: wanted }, spec));
    return r.error ? { error: r.error } : { worker: r.employee, created: true };
  }
  run.busy = run.busy || {}; run.taskCounts = run.taskCounts || {};
  const load = (a) => (run.busy[a.name] || 0) + (plan.get(a.name) || 0);
  const emps = run.agents.filter((a) => !a.leader && a.apiKey && a.model);
  const role = String(card.role || '').toLowerCase();
  const matching = role ? emps.filter((a) => String(a.role || '').toLowerCase().includes(role)) : [];
  const pool = (matching.length ? matching : emps).slice()
    .sort((a, b) => load(a) - load(b) || (run.taskCounts[a.name] || 0) - (run.taskCounts[b.name] || 0));
  const best = pool[0];
  if (best && (load(best) === 0 || emps.length >= MAX_PARALLEL)) return { worker: best };
  const r = createRunEmployee(run, creator, Object.assign(
    { name: card.role ? String(card.role).slice(0, 40) : 'Worker' }, spec));
  if (r.error) return best ? { worker: best } : { error: r.error };
  return { worker: r.employee, created: true };
}

/* Shared Context between dependent cards: a card that builds on others gets
   their short results up front (the files are in the shared project folder),
   so the Leader does not have to copy them into every task. */
function withDependencyContext(card, cards, results) {
  if (!card.dependsOn || !card.dependsOn.length) return card.task;
  const parts = card.dependsOn.map((d) => {
    const dep = cards.find((x) => x.id === d);
    const r = String(results[d] == null ? '' : results[d]).replace(/\s+/g, ' ').trim();
    return '- ' + d + (dep && dep.title ? ' (' + dep.title + ')' : '') + ': ' + (r.length > 600 ? r.slice(0, 600) + '…' : r);
  });
  return 'Results of the cards this one builds on (short; their files are in the shared project folder):\n' +
    parts.join('\n') + '\n\nYour task:\n' + card.task;
}
/* Checker & Merger (machine stage) + Targeted Retry-Fix loop, chosen per card:
   validate the files by machine; only the failing files go back to the same
   employee, for a bounded number of rounds. No model reads the files. */
async function checkCard(run, creator, c, worker, firstResult, sink) {
  const scope = scopeDir(c.projectId, c.employeeId);
  if (scope.error) return firstResult + '\n[machine check skipped: ' + scope.error + ']';
  const maxFix = c.checkRetries == null ? 1 : Math.min(3, Math.max(0, Number(c.checkRetries) || 0));
  /* only this card's own files: the paths the Leader named, else the files its
     employee wrote through workspace_files (other cards share the folder and
     may be half-way through their own work) */
  const mine = new Set(c.paths || []); (sink || []).forEach((f) => mine.add(f));
  const scoped = () => (mine.size ? { paths: [...mine] } : {});
  let v = await validateProject(scope, scoped());
  let text = String(firstResult || ''), fixes = 0;
  while (!v.ok && fixes < maxFix && !run.cancelled) {
    fixes++;
    const list = v.failed.map((f) => '- ' + f.path + ': ' + f.errors.join('; ')).join('\n');
    runEvent(run, 'pipeline_check', creator.name, c.id + ': ' + v.failed.length +
      ' file(s) failed the machine check; only those go back to ' + worker.name +
      ' (fix ' + fixes + '/' + maxFix + ')', { card: c.id, failed: v.failed.map((f) => f.path), fix: fixes });
    const fixSink = [];
    const r = await runTool(run, creator, { id: 'pipe-fix-' + c.id + '-' + fixes, name: 'give_task_to_agent',
      args: { agent: worker.name, task: 'A machine check of the project found these problems. ' +
        'Fix only these files and leave everything else as it is:\n' + list }, sink: fixSink });
    fixSink.forEach((f) => mine.add(f));
    text += '\n[fix ' + fixes + '] ' + String(r).replace(/\s+/g, ' ').slice(0, 400);
    v = await validateProject(scope, scoped());
  }
  const scopeNote = mine.size ? ' (' + mine.size + ' file(s) this card wrote)' : ' (whole project: this card\'s files could not be told apart)';
  const verdict = v.ok ? 'passed' : 'FAILED: ' + v.failed.map((f) => f.path + ' (' + f.errors[0] + ')').join('; ');
  const tail = (fixes ? ' after ' + fixes + ' targeted fix round(s)' : '') + scopeNote;
  runEvent(run, 'pipeline_check', creator.name, c.id + ': machine check ' + verdict + tail,
    { card: c.id, ok: v.ok, fixes });
  return text + '\n[machine check ' + verdict + tail + ']';
}
function runStatus(run) {
  const u = run.usage || {};
  const rows = run.agents.map((a) => {
    const x = u[a.name] || {};
    const cached = x.tokCached || 0, tin = x.tokIn || 0;
    return { name: a.name, leader: !!a.leader, role: a.role || '', model: a.model, effort: a.effort,
      calls: x.calls || 0, toolCalls: x.tools || 0, tokensIn: tin, tokensCached: cached,
      tokensUncached: Math.max(0, tin - cached), cachePct: tin ? Math.round(cached / tin * 100) : 0,
      tokensOut: x.tokOut || 0, activeTasks: (run.busy || {})[a.name] || 0,
      tasksDone: (run.taskCounts || {})[a.name] || 0 };
  });
  const sum = (list, f) => list.reduce((t, r) => t + f(r), 0);
  const lead = rows.filter((r) => r.leader), emp = rows.filter((r) => !r.leader);
  const tok = (r) => r.tokensIn + r.tokensOut;
  const pct = (part, whole) => whole ? Math.round(part / whole * 100) : 0;
  const st = runStats(run);
  return { ok: true, status: run.status, employees: emp.length, agents: rows,
    whoDidWhat: {
      leaderTokensPct: pct(sum(lead, tok), sum(rows, tok)),
      employeeTokensPct: pct(sum(emp, tok), sum(rows, tok)),
      leaderToolCallsPct: pct(sum(lead, (r) => r.toolCalls), sum(rows, (r) => r.toolCalls)),
      employeeToolCallsPct: pct(sum(emp, (r) => r.toolCalls), sum(rows, (r) => r.toolCalls)) },
    savedByDesign: { repeatedReadsAvoided: st.readsAvoided, contextCompactions: st.compactions,
      charsCompacted: st.compactedChars, resultsStored: Object.keys(run.results || {}).length },
    capacity: { parallelSlots: MAX_PARALLEL, activeDelegations: delegActive, queued: delegQueue.length } };
}
async function runTool(run, agent, t, loop) {
  const args = t.args || {};
  runEvent(run, 'tool_call', agent.name, t.name +
    (args.projectId ? ' project ' + args.projectId : '') +
    (args.agent ? ' -> ' + args.agent : ''),
    { tool: t.name, action: args.action || '',
      files: wlFilesFromArgs(t.name, args),
      argsSummary: wlArgsSummary(t.name, args) });
  if (t.name === 'github') return githubToolServer(run, args);
  if (t.name === 'read_result') return readResult(run, args);
  if (t.name === 'run_status') return JSON.stringify(runStatus(run), null, 1);
  if (t.name === 'validate_project') {
    const scope = scopeDir(args.projectId, args.employeeId);
    if (scope.error) return JSON.stringify({ ok: false, error: scope.error });
    return JSON.stringify(await validateProject(scope, args), null, 1);
  }
  if (t.name.indexOf('workspace_') === 0) return workspaceToolServer(run, agent, t.name, args, loop);
  if (t.name === 'blackboard_post') {
    const post = { topic: String(args.topic || 'general'), author: agent.name,
      text: String(args.text || ''), ts: new Date().toISOString() };
    run.blackboard.push(post);
    runEvent(run, 'blackboard', agent.name, '[' + post.topic + '] ' + post.text.slice(0, 300));
    return 'Posted to blackboard [' + post.topic + '].';
  }
  if (t.name === 'blackboard_read') {
    const posts = run.blackboard.filter((p) => !args.topic || p.topic === args.topic);
    return posts.length ? posts.map((p) => '[' + p.topic + '] ' + p.author + ': ' + p.text).join('\n')
      : 'Blackboard is empty.';
  }
  if (t.name === 'peer_message') {
    const post = { topic: 'peer:' + String(args.to || ''), author: agent.name,
      text: String(args.text || ''), ts: new Date().toISOString() };
    run.blackboard.push(post);
    runEvent(run, 'peer_message', agent.name, 'to ' + args.to + ': ' + post.text.slice(0, 300));
    return 'Message recorded for ' + args.to + ' (visible in run log/blackboard).';
  }
  if (t.name === 'show_output' || t.name === 'draw_diagram' || t.name === 'draw_chart') {
    let artKind = args.kind ||
        (t.name === 'draw_diagram' ? 'diagram' : t.name === 'draw_chart' ? 'chart' : 'text');
    if (artKind === 'html') {
      const c = String(args.content || '');
      const visible = c.replace(/<head[\s\S]*?<\/head>/gi, '')
        .replace(/<style[\s\S]*?<\/style>/gi, '')
        .replace(/<script[\s\S]*?<\/script>/gi, '')
        .replace(/<[^>]+>/g, ' ').trim();
      if (/\.part\b/i.test(String(args.title || '')) || visible.length < 2) artKind = 'code';
    }
    const art = { id: 'art-' + (++run.artifactSeq), kind: artKind ||
        (t.name === 'draw_diagram' ? 'diagram' : t.name === 'draw_chart' ? 'chart' : 'text'),
      title: String(args.title || ''), content: String(args.content || ''),
      author: agent.name, ts: new Date().toISOString() };
    run.artifacts.push(art);
    runEvent(run, 'show_output', agent.name, art.kind + (art.title ? ': ' + art.title : ''),
      { artifactId: art.id });
    persistRun(run);
    return 'Shown to user as ' + art.kind + ' artifact ' + art.id + ' (delivered to chat).';
  }
  if (t.name === 'use_chatbot') {
    return 'Chatbot bridge is not connected to the VM backend run, so use_chatbot ' +
      'did nothing. No chatbot work was done. Do the work yourself with your tools.';
  }
  if (t.name === 'create_employee') {
    const r = createRunEmployee(run, agent, args);
    return r.error || r.message;
  }
  if (t.name === 'update_employee') {
    const a = findRunEmployee(run, args.agent);
    if (!a) return 'There is no employee named "' + args.agent + '". Nothing changed.';
    if (args.source_agent) {
      const src = run.agents.find((x) => x.name.toLowerCase() === String(args.source_agent).toLowerCase())
        || findRunEmployee(run, args.source_agent);
      if (src && src.apiKey) { a.provider = src.provider; a.baseUrl = src.baseUrl;
        a.apiKey = src.apiKey; a.kind = src.kind; a.gemini = src.gemini; a.sourceName = src.name; }
    }
    ['name', 'role', 'model'].forEach((f) => { if (args[f] != null && String(args[f]) !== '') a[f] = String(args[f]); });
    ['persona', 'context'].forEach((f) => { if (args[f] != null) a[f] = String(args[f]); });
    if (['Low', 'Medium', 'High', 'Max'].includes(args.effort)) a.effort = args.effort;
    if (args.chat_link != null) a.chatLink = String(args.chat_link);
    runEvent(run, 'employee_updated', agent.name, a.name + ' · ' + a.model,
      { employee: { name: a.name, role: a.role, persona: a.persona, context: a.context,
        model: a.model, effort: a.effort, provider: a.provider, sourceName: a.sourceName,
        chatLink: a.chatLink } });
    persistRun(run);
    return 'Updated employee ' + a.name + ' (' + a.role + ') on ' + a.model + ' effort ' + a.effort + '.';
  }
  if (t.name === 'delete_employee') {
    const a = findRunEmployee(run, args.agent);
    if (!a) return 'There is no employee named "' + args.agent + '".';
    run.agents = run.agents.filter((x) => x !== a);
    runEvent(run, 'employee_deleted', agent.name, a.name, { employee: { name: a.name } });
    persistRun(run);
    return 'Deleted employee ' + a.name + '.';
  }
  if (t.name === 'give_task_to_agent') {
    const worker = findRunEmployee(run, args.agent);
    if (!worker) return 'There is no agent named "' + args.agent + '".';
    if (!worker.apiKey || !worker.model) return worker.name + ' is not connected — no API set up.';
    runEvent(run, 'delegation', agent.name,
      'to ' + worker.name + ': ' + String(args.task || '').slice(0, 500));
    const release = await delegSlot(args.priority);
    const delegStarted = Date.now();
    run.busy = run.busy || {}; run.taskCounts = run.taskCounts || {};
    run.busy[worker.name] = (run.busy[worker.name] || 0) + 1;
    try {
      const taskMsgs = [{ role: 'user', content: String(args.task || '') }];
      let text;
      try { text = await agentLoop(run, worker, employeeSystem(run, worker), taskMsgs, EMP_RUN_TOOLS, 25); }
      finally { if (t.sink) (loopWrites.get(taskMsgs) || []).forEach((f) => t.sink.push(f)); }
      run.taskCounts[worker.name] = (run.taskCounts[worker.name] || 0) + 1;
      runEvent(run, 'delegation_done', worker.name,
        String(text || '').slice(0, 500),
        { durationMs: Date.now() - delegStarted, status: 'ok',
          resultChars: String(text || '').length });
      return text ? shortenResult(run, worker.name, text) : worker.name + ' returned an empty result.';
    } catch (e) {
      runEvent(run, 'delegation_failed', worker.name, String(e.message || e).slice(0, 500),
        { durationMs: Date.now() - delegStarted, status: 'failed' });
      return worker.name + ' could not do it: ' + (e.message || 'error');
    } finally { run.busy[worker.name]--; release(); }
  }
  if (t.name === 'plan_pipeline') {
    const cards = Array.isArray(args.cards) ? args.cards : [];
    runEvent(run, 'pipeline_planned', agent.name, cards.length + ' cards');
    return 'Plan recorded: ' + cards.map((c) => (c.id || '?') + ' ' + (c.title || '') +
      ' -> ' + (c.agent || 'Main')).join('; ') + '. Call run_pipeline with these cards to execute.';
  }
  if (t.name === 'run_pipeline') {
    const cards = (Array.isArray(args.cards) ? args.cards : []).map((c, i) => ({
      id: String(c.id || 'card-' + (i + 1)), title: String(c.title || ''),
      agent: c.agent, task: String(c.task || c.title || ''),
      role: c.role, model: c.model, effort: c.effort, persona: c.persona, context: c.context,
      source_agent: c.source_agent,
      projectId: c.projectId, employeeId: c.employeeId, check: !!c.check,
      checkRetries: c.checkRetries, paths: Array.isArray(c.paths) ? c.paths.map(String) : undefined,
      dependsOn: Array.isArray(c.dependsOn) ? c.dependsOn.map(String) : [] }));
    const done = {}, results = {};
    let remaining = cards.slice();
    /* capacity: at most MAX_PARALLEL cards of a wave run at once. A local
       limit (not the shared delegation slots) so a Leader card that itself
       delegates can never deadlock waiting for a slot it holds. */
    const limitCards = async (list, fn) => {
      let next = 0;
      const lane = async () => { while (next < list.length) { const c = list[next++]; await fn(c); } };
      await Promise.all(Array.from({ length: Math.min(MAX_PARALLEL, list.length) }, lane));
    };
    while (remaining.length) {
      if (run.cancelled) return 'Pipeline cancelled by user.';
      const ready = remaining.filter((c) => c.dependsOn.every((d) => done[d]));
      if (!ready.length) return 'Pipeline stuck: dependency cycle or missing card among ' +
        remaining.map((c) => c.id).join(', ') + '. Results so far: ' + JSON.stringify(results).slice(0, 2000);
      /* route the whole wave first (sequentially, so cards spread over
         employees and the team grows by capacity), then run it in parallel */
      const plan = new Map();
      ready.forEach((c) => {
        c.route = routeWorker(run, agent, c, plan);
        if (c.route.worker) plan.set(c.route.worker.name, (plan.get(c.route.worker.name) || 0) + 1);
      });
      await limitCards(ready, async (c) => {
        if (run.cancelled) { results[c.id] = 'Card cancelled.'; done[c.id] = true; return; }
        if (c.route.error) { results[c.id] = 'Card could not be assigned: ' + c.route.error; done[c.id] = true; return; }
        const worker = c.route.worker || null;
        runEvent(run, 'pipeline_card', agent.name, c.id + ' ' + c.title + ' -> ' +
          (worker ? worker.name + (c.route.created ? ' (created)' : '') : 'Main (self)'));
        try {
          const task = withDependencyContext(c, cards, results);
          const sink = [];
          results[c.id] = worker
            ? await runTool(run, agent, { id: 'pipe-' + c.id, name: 'give_task_to_agent',
                args: { agent: worker.name, task }, sink })
            : await agentLoop(run, agent, run.system,
                [{ role: 'user', content: task }], MAIN_RUN_TOOLS, 25);
          if (c.check && worker) results[c.id] = await checkCard(run, agent, c, worker, results[c.id], sink);
        } catch (e) { results[c.id] = 'Card failed: ' + (e.message || e); }
        done[c.id] = true;
      });
      remaining = remaining.filter((c) => !done[c.id]);
    }
    return 'Pipeline finished. Results:\n' + cards.map((c) =>
      '## ' + c.id + ' ' + c.title + '\n' + String(results[c.id] || '').slice(0, 3000)).join('\n\n');
  }
  if (t.name === 'site_access') {
    if (args.action === 'state' || args.action === 'manifest') {
      return JSON.stringify({ ok: true, backendRun: publicRun(run, run.seq),
        note: 'Backend run on VM. Browser UI actions (chats, sections, model ' +
          'testing, chatbot bridge) are not available here; agents, workspace, ' +
          'blackboard, artifacts and run state above are real. Keys masked.' }, null, 1);
    }
    return 'site_access action "' + args.action + '" needs the browser and is ' +
      'unavailable in a backend VM run. Nothing was done.';
  }
  return 'Unknown tool ' + t.name + '.';
}
async function agentLoop(run, agent, system, messages, tools, maxRounds) {
  const kind = providerEndpoint(agent).kind;
  /* Only the run's own top-level loop is checkpointed into run.messages.
     Pipeline cards run the Leader on a separate message list; saving that
     over run.messages would lose the real conversation on resume. */
  const top = messages === run.messages;
  for (let round = 0; ; round++) {
    const steers = await gateRun(run, top);
    if (run.cancelled) return 'Run cancelled by user intervention.';
    if (steers) steers.forEach((s) =>
      messages.push({ role: 'user', content: '[User steer during run] ' + s }));
    if (round > 0) {
      const c = compactOldResults(messages);
      if (c) {
        const st = runStats(run); st.compactions++; st.compactedChars += c.chars;
        runEvent(run, 'context_compacted', agent.name,
          c.results + ' older tool results shortened (' + c.chars + ' chars) to keep the conversation prefix stable',
          { results: c.results, chars: c.chars });
        if (top) persistRun(run);
      }
    }
    const withTools = round < maxRounds;
    const callStarted = Date.now();
    let out;
    try {
      out = await callProvider(agent, system, messages, withTools ? tools : [], run.id);
    } catch (e) {
      runEvent(run, 'model_call', agent.name,
        'model call failed: ' + String(e.message || e).slice(0, 400),
        { model: agent.model || '', provider: agent.provider || '',
          effort: agent.effort || 'Low', durationMs: Date.now() - callStarted,
          status: 'failed',
          reason: 'provider/network error surfaced as-is (no fallback)' });
      throw e;
    }
    /* Empty reply (no text, no tool call) is transient on flaky provider
       networks: bounded retry, same model, no silent fallback. */
    for (let emptyTry = 0; !String(out.text || '').trim()
        && !(out.toolCalls && out.toolCalls.length) && emptyTry < 2; emptyTry++) {
      const wait = 1500 * Math.pow(2, emptyTry);
      runEvent(run, 'provider_backoff', agent.name,
        'model returned an empty reply; retry ' + (emptyTry + 1)
        + ' in ' + wait + 'ms; same model/provider ' + (agent.model || ''));
      await new Promise((res) => setTimeout(res, wait));
      out = await callProvider(agent, system, messages,
        withTools ? tools : [], run.id);
    }
    const chosen = (out.toolCalls || []).map((t) => t.name);
    runEvent(run, 'model_call', agent.name,
      chosen.length ? 'decided to call ' + chosen.join(', ')
        : 'replied directly (' + String(out.text || '').length + ' chars)',
      { model: agent.model || '', provider: agent.provider || '',
        effort: agent.effort || 'Low', durationMs: Date.now() - callStarted,
        tokIn: (out.usage && out.usage.tokIn) || 0,
        tokCached: (out.usage && out.usage.tokCached) || 0,
        tokOut: (out.usage && out.usage.tokOut) || 0, status: 'ok',
        reason: chosen.length ? 'model chose tool(s): ' + chosen.join(', ')
          : 'model answered without tools' });
    run.usage[agent.name] = run.usage[agent.name] || { calls: 0, tokIn: 0, tokCached: 0, tokOut: 0, tools: 0 };
    run.usage[agent.name].calls++;
    run.usage[agent.name].tokIn += out.usage.tokIn || 0;
    run.usage[agent.name].tokCached = (run.usage[agent.name].tokCached || 0) + (out.usage.tokCached || 0);
    run.usage[agent.name].tokOut += out.usage.tokOut || 0;
    run.usage[agent.name].tools = (run.usage[agent.name].tools || 0) + (out.toolCalls || []).length;
    if (!out.toolCalls.length || !withTools) {
      if (top) persistRun(run);
      return out.text;
    }
    if (Array.isArray(out.assistant)) out.assistant.forEach((it) => messages.push(it));
    else messages.push(out.assistant);
    /* every call of this round is in flight until all results are pushed:
       a restart must answer each call id or the provider rejects the history */
    if (top) { run.inFlight = out.toolCalls.map((t) => ({ id: t.id, name: t.name })); persistRun(run); }
    const results = await Promise.all(out.toolCalls.map(async (t) => {
      const toolStarted = Date.now();
      const toolMeta = { tool: t.name, action: (t.args && t.args.action) || '',
        files: wlFilesFromArgs(t.name, t.args),
        argsSummary: wlArgsSummary(t.name, t.args) };
      try {
        const content = await runTool(run, agent, t, messages);
        runEvent(run, 'tool_done', agent.name, t.name + ' finished',
          Object.assign({}, toolMeta, { durationMs: Date.now() - toolStarted,
            status: 'ok',
            resultChars: String(content == null ? '' : content).length }));
        return { id: t.id, content: String(content == null ? '' : content) };
      } catch (e) {
        runEvent(run, 'tool_done', agent.name,
          t.name + ' failed: ' + String(e.message || 'error').slice(0, 400),
          Object.assign({}, toolMeta, { durationMs: Date.now() - toolStarted,
            status: 'failed' }));
        return { id: t.id, content: 'Tool ' + t.name + ' failed: ' + (e.message || 'error') };
      }
    }));
    if (kind === 'anthropic') messages.push({ role: 'user', content: results.map((r) =>
      ({ type: 'tool_result', tool_use_id: r.id, content: r.content })) });
    else if (kind === 'responses') results.forEach((r) =>
      messages.push({ type: 'function_call_output', call_id: r.id, output: r.content }));
    else results.forEach((r) =>
      messages.push({ role: 'tool', tool_call_id: r.id, content: r.content }));
    if (top) { run.inFlight = null; persistRun(run); }
  }
}
async function executeRun(run, resumeNote) {
  run.status = 'running'; run.paused = false;
  runEvent(run, resumeNote ? 'run_resumed' : 'run_started', run.agentName,
    (resumeNote || run.userText || '').slice(0, 500));
  try {
    const leader = run.agents.find((a) => a.id === run.agentId) || run.agents[0];
    const tools = leader.leader ? MAIN_RUN_TOOLS : EMP_RUN_TOOLS;
    const text = await agentLoop(run, leader, run.system, run.messages, tools, 60);
    if (run.cancelled) {
      run.status = 'cancelled'; run.result = text || 'Run cancelled.';
      runEvent(run, 'run_cancelled', leader.name, run.result.slice(0, 300));
    } else {
      if (!text) throw new Error('the model returned an empty reply');
      run.status = 'done'; run.result = text;
      runEvent(run, 'run_finished', leader.name, text.slice(0, 500));
    }
  } catch (e) {
    if (run.cancelled) {
      run.status = 'cancelled'; run.result = 'Run cancelled.';
      runEvent(run, 'run_cancelled', run.agentName, 'cancelled by user');
      persistRun(run); return;
    }
    run.status = 'failed'; run.error = String(e.message || e).slice(0, 1000);
    runEvent(run, 'run_failed', run.agentName, run.error);
  }
  persistRun(run);
}
function loadRunsFromDisk() {
  let files = [];
  try { files = fs.readdirSync(RUNS_DIR).filter((f) => f.endsWith('.json')); } catch (_) {}
  for (const f of files) {
    try {
      const run = JSON.parse(fs.readFileSync(path.join(RUNS_DIR, f), 'utf8'));
      run.agents.forEach((a) => { a.apiKey = decryptSecret(a.apiKeyEnc); delete a.apiKeyEnc; });
      if (run.githubTokenEnc) { run.githubToken = decryptSecret(run.githubTokenEnc); delete run.githubTokenEnc; }
      run.busy = {}; // tasks that were active before a restart are not active now
      runs.set(run.id, run);
      if (run.status === 'running' || run.status === 'queued') {
        /* server restarted mid-run: resume from checkpoint, in-flight unknown */
        const leader = run.agents.find((a) => a.id === run.agentId) || run.agents[0];
        const kind = leader ? providerEndpoint(leader).kind : 'openai';
        const open = Array.isArray(run.inFlight) ? run.inFlight
          : (run.inFlight ? [run.inFlight] : []);
        if (open.length) {
          const note = (name) => '[Workspace server restarted while tool "' + name +
            '" was running. Its result is UNKNOWN — verify current state ' +
            '(workspace files/events) before repeating anything; do not redo ' +
            'work already done. Continue the original task.]';
          if (kind === 'anthropic') run.messages.push({ role: 'user', content: open.map((c) =>
            ({ type: 'tool_result', tool_use_id: c.id, content: note(c.name) })) });
          else if (kind === 'responses') open.forEach((c) => run.messages.push(
            { type: 'function_call_output', call_id: c.id, output: note(c.name) }));
          else open.forEach((c) => run.messages.push(
            { role: 'tool', tool_call_id: c.id, content: note(c.name) }));
          run.inFlight = null;
        } else {
          run.messages.push({ role: 'user', content: '[Workspace server restarted ' +
            'during this work; run auto-resumed from checkpoint. Check work already ' +
            'done, do not redo blindly. Continue the original task.]' });
        }
        run.status = 'interrupted';
        setTimeout(() => executeRun(run, 'auto-resumed after server restart'), 1000).unref?.();
      }
    } catch (_) {}
  }
}


/* Stable text first, run-specific text last: the system prompt is the start of
   every provider request, so anything that changes per run (team, repo) goes
   at the end and the part before it stays byte-identical across runs. */
const BACKEND_RUN_INFO = '\n[Backend run: this work executes on the workspace VM. The user may ' +
  'refresh, close the browser, or switch the phone off; work continues here and the result ' +
  'is delivered when they reconnect. ' +
  'Tools: give_task_to_agent, create/update/delete_employee, run_pipeline / plan_pipeline, ' +
  'workspace_* (info, metrics, project, exec, files, git), github, validate_project, run_status, ' +
  'read_result, blackboard_post/read, peer_message, show_output, site_access (state only). ' +
  'Browser-only tools (MCP, board, chatbot bridge, model testing) are unavailable here and say so. ' +
  'How this run works: everything you do yourself stays in your context and is sent again on ' +
  'every later round, on your key. An employee runs on its own key in its own context; only its ' +
  'final reply comes back to you, shortened when it is long (the full text stays readable with ' +
  'read_result). The project folder is shared between you and your employees, so files hold the ' +
  'detail and replies can be short. You can create employees yourself (create_employee, or a ' +
  'whole plan in one call with run_pipeline, which creates and routes employees for its cards) ' +
  'and choose each one\'s model, effort, role, persona and context, reusing a configured API key ' +
  '(source_agent). Employees run in parallel, about ' +
  Math.max(1, Math.min(8, os.cpus().length || 4)) + ' at once on this machine; more cards wait for a ' +
  'free slot. validate_project checks files by machine (syntax, JSON, HTML, CSS) with no model ' +
  'tokens, and an unchanged file you already read or wrote is not sent to you again. ' +
  'run_status shows who did what so far, cached vs uncached tokens, and capacity. ' +
  'A new, unrelated task gets a NEW project folder (workspace_project create with a fresh ' +
  'projectId); an old project and earlier chats are reference only when the user asks to ' +
  'continue them. ';
/* ---------------- http ---------------- */
const server = http.createServer(async (req, res) => {
  try {
    const url = new URL(req.url, 'http://localhost');
    const pathname = url.pathname.replace(/\/+$/, '') || '/';

    if (req.method === 'OPTIONS') {
      res.writeHead(204, {
        'Access-Control-Allow-Origin': '*',
        'Access-Control-Allow-Headers': 'Authorization, Content-Type',
        'Access-Control-Allow-Methods': 'GET, POST, PUT, DELETE, OPTIONS',
        'Access-Control-Max-Age': '86400',
      });
      return res.end();
    }
    if (req.method === 'GET' && pathname === '/health') {
      return send(res, 200, { ok: true }); // public, minimal on purpose
    }
    if (!authorized(req)) return fail(res, 401, 'unauthorized: Bearer token required');

    if (req.method === 'GET' && pathname === '/info') {
      let disk = null;
      try {
        const s = fs.statfsSync(ROOT);
        disk = { totalBytes: s.blocks * s.bsize, freeBytes: s.bfree * s.bsize, availableBytes: s.bavail * s.bsize };
      } catch (_) {}
      return send(res, 200, {
        ok: true,
        cpu: { cores: os.cpus().length, model: (os.cpus()[0] || {}).model || null, loadavg: os.loadavg() },
        memory: { totalBytes: os.totalmem(), freeBytes: os.freemem(), usedBytes: os.totalmem() - os.freemem() },
        disk,
        dockerAvailable: await dockerAvailable(),
        projectCount: Object.keys(registry.projects).length,
        uptimeSeconds: Math.round(process.uptime()),
        root: ROOT, portBase: PORT_BASE,
      });
    }

    if (req.method === 'POST' && pathname === '/github/clone') {
      const body = await readBody(req);
      const cloneUrl = String(body.cloneUrl || '');
      const token = body.token || null;
      const allowLocal = process.env.WORKSPACE_ALLOW_LOCAL_CLONE === '1';
      if (!/^https:\/\/github\.com\//.test(cloneUrl) && !(allowLocal && /^file:\/\//.test(cloneUrl))) {
        return fail(res, 400, 'cloneUrl must be an https://github.com/ URL');
      }
      const projectId = String(body.projectId || '');
      if (!validId(projectId)) return fail(res, 400, 'invalid projectId');
      const dir = projectDir(projectId);
      if (fs.existsSync(dir) && fs.readdirSync(dir).length > 0) {
        return fail(res, 409, 'project ' + projectId + ' already exists and is not empty');
      }
      /* a cloned repo is a normal project: same container isolation as
         POST /projects when Docker is available (it used to be folder-only) */
      if (!registry.projects[projectId]) {
        const created = await createProject({ id: projectId, name: projectId });
        if (created.error) return fail(res, created.status, created.error);
      }
      fs.mkdirSync(dir, { recursive: true });
      const r = await cloneWithToken(dir, cloneUrl, token);
      if (r.exitCode !== 0) {
        return fail(res, 502, 'git clone failed: ' + scrubSecret(r.stderr || '', token).slice(0, 500));
      }
      logEvent('github.clone', projectId, { cloneUrl: cloneUrl.replace(/\/\/[^/@]*@/, '//') });
      return send(res, 200, { ok: true, projectId,
        mode: registry.projects[projectId] ? registry.projects[projectId].mode : 'folder' });
    }
    if (req.method === 'POST' && pathname === '/projects') {
      const r = await createProject(await readBody(req));
      if (r.error) return fail(res, r.status, r.error);
      return send(res, r.status, { ok: true, created: r.created, project: publicProject(r.project) });
    }
    if (req.method === 'GET' && pathname === '/projects') {
      const list = Object.values(registry.projects)
        .sort((a, b) => a.createdAt.localeCompare(b.createdAt)).map(publicProject);
      return send(res, 200, { ok: true, projects: list });
    }
    const delMatch = /^\/projects\/([^/]+)$/.exec(pathname);
    if (req.method === 'DELETE' && delMatch) {
      const id = decodeURIComponent(delMatch[1]);
      if (!validId(id)) return fail(res, 400, 'invalid project id');
      const r = await deleteProject(id);
      if (r.error) return fail(res, r.status, r.error);
      return send(res, 200, { ok: true, archivedTo: r.archivedTo, containerRemoved: r.containerRemoved });
    }

    if (req.method === 'POST' && pathname === '/exec') {
      const body = await readBody(req);
      if (typeof body.command !== 'string' || !body.command.trim()) {
        return fail(res, 400, 'command (string) is required');
      }
      const scope = scopeDir(body.projectId, body.employeeId);
      if (scope.error) return fail(res, scope.status, scope.error);
      const timeoutMs = Math.min(MAX_TIMEOUT_MS,
        Math.max(100, Number(body.timeoutMs) || DEFAULT_TIMEOUT_MS));
      const r = await runCommand(scope.project, scope.dir, body.command, timeoutMs);
      logEvent('exec', scope.project.id,
        { employeeId: body.employeeId || null, exitCode: r.exitCode, timedOut: r.timedOut, durationMs: r.durationMs });
      return send(res, 200, Object.assign({ ok: true, mode: scope.project.mode }, r));
    }

    if (req.method === 'GET' && pathname === '/files') {
      const scope = scopeDir(url.searchParams.get('projectId'), url.searchParams.get('employeeId'));
      if (scope.error) return fail(res, scope.status, scope.error);
      const target = resolveInside(scope.dir, url.searchParams.get('path') || '.');
      if (!target) return fail(res, 403, 'path escapes the project directory');
      if (!fs.existsSync(target)) return fail(res, 404, 'path not found');
      if (!fs.statSync(target).isDirectory()) return fail(res, 400, 'path is not a directory');
      const entries = fs.readdirSync(target, { withFileTypes: true }).map((e) => {
        let size = null, modifiedAt = null;
        try { const s = fs.statSync(path.join(target, e.name)); size = s.size; modifiedAt = s.mtime.toISOString(); } catch (_) {}
        return { name: e.name, type: e.isDirectory() ? 'dir' : 'file', size, modifiedAt };
      }).sort((a, b) => a.name.localeCompare(b.name));
      return send(res, 200, { ok: true, path: url.searchParams.get('path') || '.', entries });
    }

    if (req.method === 'GET' && pathname === '/file') {
      const scope = scopeDir(url.searchParams.get('projectId'), url.searchParams.get('employeeId'));
      if (scope.error) return fail(res, scope.status, scope.error);
      const target = resolveInside(scope.dir, url.searchParams.get('path') || '');
      if (!target) return fail(res, 403, 'path escapes the project directory');
      if (!fs.existsSync(target) || !fs.statSync(target).isFile()) return fail(res, 404, 'file not found');
      const size = fs.statSync(target).size;
      if (size > MAX_FILE_BYTES) return fail(res, 413, `file too large (${size} bytes, cap ${MAX_FILE_BYTES})`);
      return send(res, 200, { ok: true, path: url.searchParams.get('path'), size, content: fs.readFileSync(target, 'utf8') });
    }

    if (req.method === 'PUT' && pathname === '/file') {
      const body = await readBody(req);
      if (typeof body.content !== 'string') return fail(res, 400, 'content (string) is required');
      if (!body.path || body.path === '.') return fail(res, 400, 'path (file path inside the project) is required');
      const scope = scopeDir(body.projectId, body.employeeId);
      if (scope.error) return fail(res, scope.status, scope.error);
      const target = resolveInside(scope.dir, body.path);
      if (!target || target === fs.realpathSync(scope.dir)) {
        return fail(res, 403, 'path escapes the project directory');
      }
      fs.mkdirSync(path.dirname(target), { recursive: true });
      // Re-verify after creating parents (symlink planted in between).
      const verified = resolveInside(scope.dir, body.path);
      if (!verified) return fail(res, 403, 'path escapes the project directory');
      fs.writeFileSync(verified, body.content);
      logEvent('file.write', scope.project.id, { employeeId: body.employeeId || null, path: body.path });
      return send(res, 200, { ok: true, path: body.path, size: Buffer.byteLength(body.content) });
    }

    if (req.method === 'POST' && pathname === '/git') {
      const body = await readBody(req);
      const scope = scopeDir(body.projectId, body.employeeId);
      if (scope.error) return fail(res, scope.status, scope.error);
      const r = await gitAction(scope.dir, body);
      if (r.error) return fail(res, r.status, r.error);
      logEvent('git', scope.project.id, { employeeId: body.employeeId || null, action: body.action, exitCode: r.result.exitCode });
      return send(res, 200, Object.assign({ ok: true, action: body.action }, r.result));
    }




    if (req.method === 'GET' && pathname === '/export') {
      /* Portable export: runs/agents/logs WITHOUT any raw keys, so the
         backend can move to a permanent server and this VM can be deleted. */
      const history = readMetricsHistory(100000);
      const evts = readEventsFile(100000);
      const bundle = {
        format: 'multi-agent-backend-export-v1',
        exportedAt: new Date().toISOString(),
        note: 'No raw API keys are included. Re-enter provider keys on the new server.',
        summary: logSummary(history, evts),
        projects: Object.values(registry.projects).map(publicProject),
        runs: Array.from(runs.values()).map((r) => scrubRunSecrets(r,
          Object.assign(publicRun(r, 0), { messages: r.messages }))),
        metricsHistory: history,
        events: evts,
      };
      const body = JSON.stringify(bundle, null, 1);
      res.writeHead(200, {
        'Content-Type': 'application/json; charset=utf-8',
        'Content-Length': Buffer.byteLength(body),
        'Content-Disposition': 'attachment; filename="multi-agent-backend-export.json"',
        'Access-Control-Allow-Origin': '*',
        'Access-Control-Allow-Headers': 'Authorization, Content-Type',
        'Access-Control-Allow-Methods': 'GET, POST, PUT, DELETE, OPTIONS',
        'Access-Control-Expose-Headers': 'Content-Disposition',
      });
      return res.end(body);
    }
    if (req.method === 'POST' && pathname === '/import') {
      const body = await readBody(req);
      if (body.format !== 'multi-agent-backend-export-v1' || !Array.isArray(body.runs)) {
        return fail(res, 400, 'not a multi-agent-backend-export-v1 bundle');
      }
      let imported = 0;
      for (const r of body.runs.slice(0, 500)) {
        if (!r || !r.id || runs.has(r.id)) continue;
        const run = {
          id: String(r.id), status: ['done', 'failed', 'cancelled'].includes(r.status)
            ? r.status : 'interrupted',
          userText: String(r.userText || ''), agentId: r.agentId,
          agentName: String(r.agentName || ''), system: '',
          messages: Array.isArray(r.messages) ? r.messages : [],
          agents: (r.agents || []).map((a) => Object.assign({}, a, { apiKey: '' })),
          events: Array.isArray(r.events) ? r.events : [], seq: r.seq || 0,
          artifacts: r.artifacts || [], artifactSeq: (r.artifacts || []).length,
          blackboard: r.blackboard || [], usage: r.usage || {}, steers: [],
          paused: false, cancelled: false, inFlight: null,
          nextAgentId: 1000, createdAt: r.createdAt || new Date().toISOString(),
          updatedAt: new Date().toISOString(), result: r.result || null,
          error: r.error || null,
        };
        runs.set(run.id, run); persistRun(run); imported++;
      }
      logEvent('backend.import', null, { imported });
      return send(res, 200, { ok: true, imported,
        note: 'Keys were not in the export; re-enter provider keys before new runs.' });
    }

    if (req.method === 'POST' && pathname === '/runs') {
      const body = await readBody(req);
      if (!Array.isArray(body.agents) || !body.agents.length) {
        return fail(res, 400, 'agents array is required');
      }
      if (!String(body.userText || '').trim()) return fail(res, 400, 'userText is required');
      const agents = body.agents.slice(0, 200).map((a, i) => ({
        id: Number(a.id) || i + 1, name: String(a.name || 'Agent ' + (i + 1)).slice(0, 80),
        leader: !!a.leader, role: String(a.role || ''), persona: String(a.persona || ''),
        context: String(a.context || ''), provider: String(a.provider || ''),
        baseUrl: String(a.baseUrl || ''), apiKey: String(a.apiKey || ''),
        kind: ['responses', 'anthropic', 'openai'].includes(a.kind) ? a.kind : 'openai',
        gemini: !!a.gemini, model: String(a.model || ''),
        effort: ['Low', 'Medium', 'High', 'Max'].includes(a.effort) ? a.effort : 'Low',
        chatLink: String(a.chatLink || ''), sourceName: a.sourceName || null,
      }));
      const leader = agents.find((a) => a.id === Number(body.agentId)) || agents[0];
      if (!leader.apiKey || !leader.model || !leader.baseUrl) {
        return fail(res, 400, 'selected agent API is not set up (key/model/baseUrl required)');
      }
      const history = Array.isArray(body.history) ? body.history.slice(-30)
        .filter((m) => m && (m.role === 'user' || m.role === 'assistant')
          && typeof m.content === 'string')
        .map((m) => ({ role: m.role, content: m.content.slice(0, 20000) })) : [];
      const run = {
        id: 'run-' + Date.now().toString(36) + '-' + crypto.randomBytes(4).toString('hex'),
        status: 'queued', userText: String(body.userText).slice(0, 20000),
        agentId: leader.id, agentName: leader.name,
        threadId: Number(body.threadId) || null,
        projectId: body.projectId ? String(body.projectId).slice(0, 100) : null,
        githubToken: body.githubToken || null,
        connectedRepo: (body.connectedRepo && body.connectedRepo.fullName)
          ? { fullName: String(body.connectedRepo.fullName).slice(0, 200),
              projectId: String(body.connectedRepo.projectId || '').slice(0, 100) }
          : null,
        system: String(body.system || 'You are the main agent, the orchestrator and leader of this team.').slice(0, 60000)
          + BACKEND_RUN_INFO
          + 'Current team: ' + agents.map((a) =>
              a.name + (a.leader ? ' (Leader, you)' : ' (Employee)')
              + ' · ' + (a.model || 'no model') + ' · effort ' + (a.effort || 'Low')
              ).join('; ') + '. '
          + ((body.connectedRepo && body.connectedRepo.fullName)
              ? 'Connected GitHub repo: ' + String(body.connectedRepo.fullName).slice(0, 200)
                + ' is cloned in the VM as project "'
                + String(body.connectedRepo.projectId || '').slice(0, 100)
                + '"; you and your employees can commit/push/pull in it with '
                + 'workspace_git (token auth is handled safely, never shown).'
              : '')
          + ']',
        messages: history.concat([{ role: 'user', content: String(body.userText) }]),
        agents, events: [], seq: 0, artifacts: [], artifactSeq: 0, blackboard: [],
        usage: {}, steers: [], paused: false, cancelled: false, inFlight: null,
        nextAgentId: Math.max.apply(null, agents.map((a) => a.id).concat([1])),
        createdAt: new Date().toISOString(), updatedAt: new Date().toISOString(),
        result: null, error: null,
      };
      runs.set(run.id, run);
      persistRun(run);
      setImmediate(() => executeRun(run));
      return send(res, 201, { ok: true, run: publicRun(run, 0) });
    }
    if (req.method === 'GET' && pathname === '/runs/active') {
      const active = Array.from(runs.values())
        .filter((r) => ['running', 'queued', 'interrupted'].includes(r.status))
        .sort((a, b) => b.createdAt.localeCompare(a.createdAt));
      const recent = Array.from(runs.values())
        .sort((a, b) => b.createdAt.localeCompare(a.createdAt)).slice(0, 5);
      return send(res, 200, { ok: true,
        active: active.map((r) => publicRun(r, r.seq)),
        recent: recent.map((r) => publicRun(r, r.seq)) });
    }
    if (req.method === 'GET' && pathname === '/ping') {
      return send(res, 200, { ok: true, ts: Date.now(),
        serverTime: new Date().toISOString() });
    }
    const streamMatch = /^\/runs\/([^/]+)\/stream$/.exec(pathname);
    if (streamMatch && req.method === 'GET') {
      const run = runs.get(decodeURIComponent(streamMatch[1]));
      if (!run) return fail(res, 404, 'run not found');
      const since = Math.max(0,
        parseInt(url.searchParams.get('since') || '0', 10) || 0);
      res.writeHead(200, {
        'Content-Type': 'text/event-stream; charset=utf-8',
        'Cache-Control': 'no-cache, no-transform',
        Connection: 'keep-alive',
        'X-Accel-Buffering': 'no',
        'Access-Control-Allow-Origin': '*',
        'Access-Control-Allow-Headers': 'Authorization, Content-Type',
      });
      res.write(': connected\n\n');
      /* catch-up: only deltas after the client's last seq */
      run.events.filter((e) => e.seq > since).forEach((ev) =>
        sseSend(res, 'run', { seq: ev.seq, status: run.status, event: ev,
          artifact: (ev.type === 'show_output' && ev.data && ev.data.artifactId)
            ? (run.artifacts || []).find((a) => a.id === ev.data.artifactId) || null : null }));
      sseSend(res, 'state', { seq: run.seq, status: run.status,
        result: ['done','failed','cancelled'].includes(run.status) ? run.result : undefined,
        error: run.status === 'failed' ? run.error : undefined,
        artifacts: ['done','failed','cancelled'].includes(run.status)
          ? (run.artifacts || []) : undefined });
      if (['done','failed','cancelled'].includes(run.status)) return res.end();
      if (!runSubscribers.has(run.id)) runSubscribers.set(run.id, new Set());
      runSubscribers.get(run.id).add(res);
      const hb = setInterval(() => { try { res.write(': hb ' + Date.now() + '\n\n'); } catch (_) {} }, 15000);
      hb.unref?.();
      req.on('close', () => { clearInterval(hb);
        const set = runSubscribers.get(run.id);
        if (set) { set.delete(res); if (!set.size) runSubscribers.delete(run.id); } });
      return;
    }
    const runMatch = /^\/runs\/([^/]+)(\/control)?$/.exec(pathname);
    if (runMatch && req.method === 'GET' && !runMatch[2]) {
      const run = runs.get(decodeURIComponent(runMatch[1]));
      if (!run) return fail(res, 404, 'run not found');
      const since = Math.max(0, parseInt(url.searchParams.get('since') || '0', 10) || 0);
      return send(res, 200, { ok: true, run: publicRun(run, since) });
    }
    if (runMatch && req.method === 'POST' && runMatch[2]) {
      const run = runs.get(decodeURIComponent(runMatch[1]));
      if (!run) return fail(res, 404, 'run not found');
      const body = await readBody(req);
      const act = String(body.action || '');
      if (act === 'pause') { run.paused = true; runEvent(run, 'intervention', 'user', 'pause'); }
      else if (act === 'resume') { run.paused = false; runEvent(run, 'intervention', 'user', 'resume'); }
      else if (act === 'cancel') { run.cancelled = true; run.paused = false;
        /* abort in-flight provider calls so cancel is immediate, not
           only between rounds */
        const ctrls = runAborts.get(run.id);
        if (ctrls) ctrls.forEach((c) => { try { c.abort(); } catch (_) {} });
        runEvent(run, 'intervention', 'user', 'cancel'); }
      else if (act === 'steer' && String(body.text || '').trim()) {
        run.steers.push(String(body.text).slice(0, 4000));
        runEvent(run, 'intervention', 'user', 'steer: ' + String(body.text).slice(0, 300));
      } else return fail(res, 400, 'action must be pause|resume|cancel|steer');
      persistRun(run);
      return send(res, 200, { ok: true, run: publicRun(run, run.seq) });
    }


    if (req.method === 'POST' && pathname === '/stats/reset') {
      const resetAt = new Date().toISOString();
      try { fs.mkdirSync(VM_LOG_DIR, { recursive: true });
        fs.writeFileSync(STATS_RESET_PATH, JSON.stringify({ resetAt })); } catch (_) {}
      logEvent('stats.reset', null, { resetAt });
      return send(res, 200, { ok: true, statsResetAt: resetAt,
        note: 'New measurement window started; chats/agents/keys/files untouched.' });
    }
    if (req.method === 'POST' && pathname === '/speedtest/disk') {
      const sizeMB = 64, buf = crypto.randomBytes(1024 * 1024);
      const tmp = path.join(VM_LOG_DIR, '.disk-speedtest.tmp');
      try {
        fs.mkdirSync(VM_LOG_DIR, { recursive: true });
        let t0 = Date.now();
        const fd = fs.openSync(tmp, 'w');
        for (let i = 0; i < sizeMB; i++) fs.writeSync(fd, buf);
        fs.fsyncSync(fd); fs.closeSync(fd);
        const writeMs = Date.now() - t0;
        t0 = Date.now();
        const data = fs.readFileSync(tmp);
        const readMs = Date.now() - t0;
        fs.unlinkSync(tmp);
        const mbps = (ms) => Math.round(sizeMB / (ms / 1000) * 10) / 10;
        const result = { ok: true, sizeMB, writeMBps: mbps(writeMs),
          readMBps: mbps(readMs), bytesRead: data.length,
          at: new Date().toISOString() };
        logEvent('speedtest.disk', null, result);
        return send(res, 200, result);
      } catch (e) {
        try { fs.unlinkSync(tmp); } catch (_) {}
        return fail(res, 500, 'disk speed test failed: ' + (e.message || e));
      }
    }
    if (req.method === 'POST' && pathname === '/speedtest/network') {
      const bytes = 10 * 1024 * 1024;
      try {
        let t0 = Date.now();
        const dl = await fetch('https://speed.cloudflare.com/__down?bytes=' + bytes,
          { signal: AbortSignal.timeout(30000) });
        if (!dl.ok) throw new Error('download HTTP ' + dl.status);
        const buf = await dl.arrayBuffer();
        const dlMs = Date.now() - t0;
        t0 = Date.now();
        const up = await fetch('https://speed.cloudflare.com/__up', {
          method: 'POST', body: Buffer.alloc(5 * 1024 * 1024, 1),
          signal: AbortSignal.timeout(30000) });
        if (!up.ok) throw new Error('upload HTTP ' + up.status);
        await up.text();
        const upMs = Date.now() - t0;
        const mbps = (b, ms) => Math.round(b * 8 / (ms / 1000) / 1e6 * 10) / 10;
        const result = { ok: true, downloadMbps: mbps(buf.byteLength, dlMs),
          uploadMbps: mbps(5 * 1024 * 1024, upMs),
          downloadMB: Math.round(buf.byteLength / 1048576 * 10) / 10,
          at: new Date().toISOString(), via: 'speed.cloudflare.com' };
        logEvent('speedtest.network', null, result);
        return send(res, 200, result);
      } catch (e) {
        return fail(res, 502, 'network speed test failed: ' + (e.message || e));
      }
    }

    if (req.method === 'GET' && pathname === '/metrics') {
      const histLimit = Math.min(2000, Math.max(1,
        parseInt(url.searchParams.get('history') || '360', 10) || 360));
      const metrics = await collectMetrics(true);
      const history = readMetricsHistory(histLimit);
      return send(res, 200, { ok: true, metrics, history,
        summary: logSummary(history, readEventsFile(5000)) });
    }
    if (req.method === 'GET' && pathname === '/logs/summary') {
      const history = readMetricsHistory(2000);
      return send(res, 200, { ok: true,
        summary: logSummary(history, readEventsFile(5000)),
        logFile: '.vm-log/metrics.jsonl (on this VM)' });
    }
    if (req.method === 'GET' && pathname === '/logs/download') {
      const history = readMetricsHistory(100000);
      const evts = readEventsFile(100000);
      const summary = logSummary(history, evts);
      const now = await collectMetrics(true);
      const head = [
        'Multi Agent VM full log',
        'Generated: ' + new Date().toISOString(),
        'Host: ' + now.hostname + ' · CPU: ' + (now.cpu.model || '?') +
          ' · ' + now.cpu.cores + ' cores · uptime ' + now.uptimeSeconds + 's',
        'Overview: avg CPU ' + summary.cpu.avgPct + '% · peak CPU ' +
          summary.cpu.peakPct + '% · avg RAM ' + summary.memory.avgUsedPct +
          '% · peak RAM ' + summary.memory.peakUsedPct + '% · avg load(1m) ' +
          summary.load.avg1m + ' · peak load(1m) ' + summary.load.peak1m,
        'Work: ' + summary.events.total + ' events · ' + summary.events.execCount +
          ' exec · ' + summary.events.eventsPerMinuteLastHour +
          ' events/min (last hour) · last activity ' +
          (summary.events.lastActivityAt || 'none') + ' (' +
          (summary.events.lastActivityType || '-') + ') · projects ' + summary.projects,
        'Period: ' + (summary.period.from || '-') + ' to ' +
          (summary.period.to || '-') + ' · ' + summary.period.samples +
          ' metric samples, one every ~' + summary.period.sampleEverySeconds + 's',
        'Events by type: ' + JSON.stringify(summary.events.byType),
        '',
        '=== METRICS HISTORY (JSON lines, stored on VM in .vm-log/metrics.jsonl) ===',
      ].join('\n');
      const body = head + '\n' +
        history.map((h) => JSON.stringify(h)).join('\n') +
        '\n\n=== WORKSPACE EVENTS (JSON lines) ===\n' +
        evts.map((e) => JSON.stringify(e)).join('\n') + '\n';
      res.writeHead(200, {
        'Content-Type': 'text/plain; charset=utf-8',
        'Content-Length': Buffer.byteLength(body),
        'Content-Disposition': 'attachment; filename="vm-full-log.txt"',
        'Access-Control-Allow-Origin': '*',
        'Access-Control-Allow-Headers': 'Authorization, Content-Type',
        'Access-Control-Allow-Methods': 'GET, POST, PUT, DELETE, OPTIONS',
        'Access-Control-Expose-Headers': 'Content-Disposition',
      });
      return res.end(body);
    }

    if (req.method === 'GET' && pathname === '/events') {
      const limit = Math.min(500, Math.max(1, parseInt(url.searchParams.get('limit') || '100', 10) || 100));
      return send(res, 200, { ok: true, events: events.slice(-limit) });
    }

    return fail(res, 404, `no such route: ${req.method} ${pathname}`);
  } catch (e) {
    return fail(res, e.status || 500, String(e.message || e));
  }
});

server.listen(PORT, HOST, () => {
  console.log(`workspace-server listening on http://${HOST}:${PORT} root=${ROOT} ` +
    `auth=${TOKEN ? 'token' : 'DISABLED (local test only)'} docker=${DOCKER_OFF ? 'off' : 'auto'}`);
  logEvent('server.start', null, { port: PORT });
  loadRunsFromDisk();
});
for (const sig of ['SIGTERM', 'SIGINT']) {
  process.on(sig, () => {
    /* live SSE streams never end on their own; close them so shutdown
       (systemctl stop/restart) does not hang until SIGKILL */
    runSubscribers.forEach((set) => set.forEach((res) => { try { res.end(); } catch (_) {} }));
    runSubscribers.clear();
    server.close(() => process.exit(0));
    if (server.closeIdleConnections) server.closeIdleConnections();
    setTimeout(() => process.exit(0), 5000).unref();
  });
}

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
 */
const http = require('node:http');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');
const crypto = require('node:crypto');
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

const MAX_BODY_BYTES = 2 * 1024 * 1024;      // request body cap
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
  const body = JSON.stringify(obj);
  res.writeHead(status, {
    'Content-Type': 'application/json; charset=utf-8',
    'Content-Length': Buffer.byteLength(body),
    'Access-Control-Allow-Origin': '*',
    'Access-Control-Allow-Headers': 'Authorization, Content-Type',
    'Access-Control-Allow-Methods': 'GET, POST, PUT, DELETE, OPTIONS',
  });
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
      env: Object.assign({}, process.env, { PORT: String(project.port), PROJECT_ID: project.id }),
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
async function runGit(dir, args, timeoutMs) {
  const r = await runFile('git', args, { cwd: dir, timeout: timeoutMs || 60000 });
  let out = r.stdout, err = r.stderr, truncated = false;
  if (Buffer.byteLength(out) + Buffer.byteLength(err) > MAX_OUTPUT_BYTES) {
    out = out.slice(0, MAX_OUTPUT_BYTES);
    err = err.slice(0, Math.max(0, MAX_OUTPUT_BYTES - Buffer.byteLength(out)));
    truncated = true;
  }
  return { exitCode: r.exitCode, stdout: out, stderr: err, truncated, timedOut: r.timedOut };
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
    const r = await runGit(dir, ['clone', '--depth', '1', '--', url, '.'], MAX_TIMEOUT_MS);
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
  return { status: 400, error: 'action must be clone|status|diff|commit' };
}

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
});
for (const sig of ['SIGTERM', 'SIGINT']) {
  process.on(sig, () => server.close(() => process.exit(0)));
}

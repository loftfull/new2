import http from 'node:http';
import { readFile, stat } from 'node:fs/promises';
import { randomBytes } from 'node:crypto';
import { spawn } from 'node:child_process';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import { GitHubClient } from './lib/github.mjs';
import { resolvePublicPath } from './lib/static.mjs';
import { freshnessState, createMonitorState } from './lib/monitor.mjs';

const root = path.dirname(fileURLToPath(import.meta.url));
const publicDir = path.join(root, 'public');
const port = Number(process.env.PORT || 4173);
const accessToken = process.env.MISSION_CONTROL_TOKEN || randomBytes(18).toString('hex');
const github = new GitHubClient();
let snapshot = null;
let lastError = null;
let agentEvents = [];
const sseClients = new Set();
const monitorState = createMonitorState();
let lastGitHubAttemptAt = monitorState.github.lastAttemptAt;
let lastGitHubSuccessAt = monitorState.github.lastSuccessAt;
let agentHudChild = null;
let agentHudRestartTimer = null;
const agentHudState = monitorState.agentHud;
let refreshInFlight = false;

function hasAuth(req) {
  const url = new URL(req.url, `http://${req.headers.host || 'localhost'}`);
  const q = url.searchParams.get('token');
  const cookie = req.headers.cookie || '';
  return q === accessToken || cookie.split(';').some(x => x.trim() === `mc_token=${accessToken}`);
}

function json(res, code, body) {
  res.writeHead(code, { 'content-type': 'application/json; charset=utf-8', 'cache-control': 'no-store' });
  res.end(JSON.stringify(body));
}

async function refresh() {
  if (refreshInFlight) return false;
  refreshInFlight = true;
  lastGitHubAttemptAt = new Date().toISOString();
  try {
    snapshot = await github.snapshot();
    lastError = null;
    lastGitHubSuccessAt = new Date().toISOString();
  } catch (error) {
    lastError = String(error?.message || error);
  } finally {
    refreshInFlight = false;
  }
  broadcast();
  return !lastError;
}

function payload() {
  return {
    ok: !lastError,
    error: lastError,
    snapshot,
    localAgents: agentEvents.slice(-120),
    monitor: {
      github: { lastAttemptAt: lastGitHubAttemptAt, lastSuccessAt: lastGitHubSuccessAt, freshness: freshnessState(lastGitHubSuccessAt), error: lastError },
      agentHud: { ...agentHudState },
    },
  };
}

function broadcast() {
  const data = `data: ${JSON.stringify(payload())}\n\n`;
  for (const client of sseClients) client.write(data);
}

function recordAgentEvent(evt) {
  const receivedAt = new Date().toISOString();
  agentEvents.push({ ...evt, receivedAt });
  agentHudState.lastEventAt = receivedAt;
  if (agentEvents.length > 500) agentEvents = agentEvents.slice(-300);
  broadcast();
}

function scheduleAgentHudRestart() {
  if (agentHudRestartTimer) return;
  agentHudRestartTimer = setTimeout(() => {
    agentHudRestartTimer = null;
    agentHudState.restartCount += 1;
    startAgentHud();
  }, 5000);
  agentHudRestartTimer.unref?.();
}

function startAgentHud() {
  if (agentHudChild) return agentHudChild;
  agentHudState.status = 'starting';
  agentHudState.lastError = null;
  const child = spawn('agenthud', ['follow', '--json'], { stdio: ['ignore', 'pipe', 'pipe'], windowsHide: true });
  agentHudChild = child;
  let buffer = '';
  child.on('spawn', () => {
    agentHudState.status = 'connected';
    agentHudState.pid = child.pid || null;
    broadcast();
  });
  child.on('error', error => {
    agentHudState.status = 'error';
    agentHudState.pid = null;
    agentHudState.lastError = String(error?.message || error).slice(0, 240);
    recordAgentEvent({ type: 'agenthud_error', message: agentHudState.lastError });
    agentHudChild = null;
    scheduleAgentHudRestart();
  });
  child.stdout.on('data', chunk => {
    buffer += chunk.toString();
    const lines = buffer.split(/\r?\n/);
    buffer = lines.pop() || '';
    for (const line of lines) {
      if (!line.trim()) continue;
      try {
        const evt = JSON.parse(line);
        recordAgentEvent(evt);
      } catch {}
    }
  });
  child.stderr.on('data', chunk => {
    const message = chunk.toString().trim();
    if (message) recordAgentEvent({ type: 'agenthud_stderr', message: message.slice(0, 240) });
  });
  child.on('exit', code => {
    if (agentHudChild === child) agentHudChild = null;
    agentHudState.status = 'restarting';
    agentHudState.pid = null;
    recordAgentEvent({ type: 'agenthud_exit', code });
    scheduleAgentHudRestart();
  });
  return child;
}

const types = { '.html':'text/html; charset=utf-8','.js':'text/javascript; charset=utf-8','.css':'text/css; charset=utf-8','.svg':'image/svg+xml','.json':'application/json; charset=utf-8' };

const server = http.createServer(async (req, res) => {
  const url = new URL(req.url, `http://${req.headers.host || 'localhost'}`);
  if (url.pathname === '/health') return json(res, 200, { ok: true, generatedAt: snapshot?.generatedAt || null });
  if (!hasAuth(req)) {
    res.writeHead(401, { 'content-type': 'text/html; charset=utf-8' });
    return res.end('<h1>INSTA Mission Control</h1><p>Access token required.</p>');
  }
  if (url.searchParams.get('token') === accessToken) {
    const secure = String(req.headers['x-forwarded-proto'] || '').toLowerCase() === 'https' ? '; Secure' : '';
    res.setHeader('Set-Cookie', `mc_token=${accessToken}; HttpOnly; SameSite=Strict; Path=/; Max-Age=86400${secure}`);
  }
  if (url.pathname === '/api/status') return json(res, 200, payload());
  if (url.pathname === '/api/refresh' && req.method === 'POST') { await refresh(); return json(res, 200, payload()); }
  if (url.pathname === '/events') {
    res.writeHead(200, { 'content-type': 'text/event-stream', 'cache-control':'no-cache', connection:'keep-alive' });
    res.write(`data: ${JSON.stringify(payload())}\n\n`);
    sseClients.add(res);
    req.on('close', () => sseClients.delete(res));
    return;
  }
  const absolute = resolvePublicPath(publicDir, url.pathname);
  if (!absolute) {
    res.writeHead(404);
    return res.end('Not found');
  }
  try {
    const info = await stat(absolute);
    if (!info.isFile()) throw new Error('not file');
    const body = await readFile(absolute);
    res.writeHead(200, { 'content-type': types[path.extname(absolute)] || 'application/octet-stream', 'cache-control':'no-cache' });
    res.end(body);
  } catch {
    res.writeHead(404); res.end('Not found');
  }
});

await refresh();
setInterval(refresh, Number(process.env.GITHUB_POLL_MS || 10000)).unref();
setInterval(broadcast, Number(process.env.MONITOR_HEARTBEAT_MS || 5000)).unref();
startAgentHud();
server.listen(port, '0.0.0.0', () => {
  console.log(`INSTA Mission Control: http://127.0.0.1:${port}/?token=${accessToken}`);
  console.log(`MISSION_CONTROL_TOKEN=${accessToken}`);
});

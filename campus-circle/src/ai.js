import { spawn, spawnSync } from 'node:child_process';
import { existsSync, readdirSync } from 'node:fs';
import { dirname, join } from 'node:path';
import { fileURLToPath } from 'node:url';

const root = join(dirname(fileURLToPath(import.meta.url)), '..');
const servicePath = join(root, 'ai', 'service.py');
const PORT = Number(process.env.AI_PORT) || 7072;
const base = `http://127.0.0.1:${PORT}`;

let child = null;
let ready = false;
let lastError = '';
let pythonLabel = '';
let resolveTried = false;
let python = null;

function pickPython() {
  if (resolveTried) return python;
  resolveTried = true;

  const candidates = [];
  if (process.env.AI_PYTHON) candidates.push({ cmd: process.env.AI_PYTHON, args: [] });
  candidates.push({ cmd: 'py', args: ['-3'] });
  candidates.push({ cmd: 'python', args: [] });
  candidates.push({ cmd: 'python3', args: [] });

  const programDirs = [
    process.env.LOCALAPPDATA && join(process.env.LOCALAPPDATA, 'Programs', 'Python'),
    process.env.ProgramFiles && join(process.env.ProgramFiles, 'Python'),
    'C:\\'
  ].filter(Boolean);
  for (const dir of programDirs) {
    try {
      for (const name of readdirSync(dir)) {
        if (!/^Python3\d*$/i.test(name)) continue;
        const exe = join(dir, name, 'python.exe');
        if (existsSync(exe)) candidates.push({ cmd: exe, args: [] });
      }
    } catch {
      // 目录不可读时跳过
    }
  }

  for (const candidate of candidates) {
    const result = spawnSync(candidate.cmd, [...candidate.args, '--version'], {
      encoding: 'utf8',
      timeout: 5000,
      windowsHide: true
    });
    if (result.status === 0) {
      python = candidate;
      pythonLabel = `${candidate.cmd} ${candidate.args.join(' ')}`.trim();
      return python;
    }
  }

  lastError = '未找到可用的 Python 3 解释器';
  return null;
}

export function aiStatus() {
  return {
    ready,
    port: PORT,
    python: pythonLabel,
    error: lastError
  };
}

async function probe() {
  try {
    const response = await fetch(`${base}/health`, { signal: AbortSignal.timeout(600) });
    if (!response.ok) return null;
    return await response.json();
  } catch {
    return null;
  }
}

export async function startAiService() {
  const alive = await probe();
  if (alive) {
    ready = true;
    lastError = '';
    return true;
  }

  const interpreter = pickPython();
  if (!interpreter) return false;
  if (!existsSync(servicePath)) {
    lastError = 'AI 服务脚本缺失：ai/service.py';
    return false;
  }

  child = spawn(interpreter.cmd, [...interpreter.args, servicePath, String(PORT)], {
    cwd: root,
    stdio: ['ignore', 'pipe', 'pipe'],
    windowsHide: true,
    env: { ...process.env, PYTHONIOENCODING: 'utf-8', PYTHONUTF8: '1' }
  });
  child.stdout.on('data', (chunk) => process.stdout.write(`[ai] ${chunk}`));
  child.stderr.on('data', (chunk) => process.stderr.write(`[ai] ${chunk}`));
  child.on('exit', (code) => {
    ready = false;
    child = null;
    lastError = `AI 服务进程已退出（code ${code}）`;
  });

  for (let i = 0; i < 60; i += 1) {
    if (await probe()) {
      ready = true;
      lastError = '';
      return true;
    }
    await new Promise((resolve) => setTimeout(resolve, 100));
  }
  lastError = 'AI 服务启动超时（6s）';
  return false;
}

async function post(path, payload, timeoutMs) {
  const response = await fetch(`${base}${path}`, {
    method: 'POST',
    headers: { 'Content-Type': 'application/json; charset=utf-8' },
    body: JSON.stringify(payload),
    signal: AbortSignal.timeout(timeoutMs)
  });
  if (!response.ok) return null;
  return response.json();
}

async function get(path, timeoutMs) {
  const response = await fetch(`${base}${path}`, { signal: AbortSignal.timeout(timeoutMs) });
  if (!response.ok) return null;
  return response.json();
}

export async function kbHealth(timeoutMs = 8000) {
  if (!ready) return null;
  try {
    return await get('/kb/health', timeoutMs);
  } catch {
    return null;
  }
}

export async function searchKnowledge(query, topK = 4, timeoutMs = 3000) {
  if (!ready || !query) return null;
  try {
    return await post('/kb/search', { query, topK }, timeoutMs);
  } catch {
    return null;
  }
}

export async function askKnowledge(question, timeoutMs = 45_000) {
  if (!ready || !question) return null;
  try {
    return await post('/kb/ask', { question }, timeoutMs);
  } catch {
    return null;
  }
}

export async function analyzeSemantics(text, timeoutMs = 900) {
  if (!ready || !text) return null;
  try {
    return await post('/analyze', { text }, timeoutMs);
  } catch (error) {
    if (error.name !== 'TimeoutError') {
      ready = false;
      lastError = error.message;
    }
    return null;
  }
}

export async function analyzeSemanticsBatch(texts, timeoutMs = 4000) {
  if (!ready || texts.length === 0) return null;
  try {
    const data = await post('/batch', { texts }, timeoutMs);
    return data?.items || null;
  } catch (error) {
    if (error.name !== 'TimeoutError') {
      ready = false;
      lastError = error.message;
    }
    return null;
  }
}

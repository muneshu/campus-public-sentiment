import { spawn } from 'node:child_process';
import { existsSync } from 'node:fs';
import { dirname, join } from 'node:path';
import { fileURLToPath } from 'node:url';

const root = join(dirname(fileURLToPath(import.meta.url)), '..');
const engineDir = join(root, 'engine');
const exePath = join(engineDir, 'bin', 'rules-engine.exe');
const PORT = Number(process.env.CAMPUS_ENGINE_PORT) || 7071;
const base = `http://127.0.0.1:${PORT}`;

let child = null;
let ready = false;
let lastError = '';

export function engineStatus() {
  return {
    ready,
    port: PORT,
    compiled: existsSync(exePath),
    error: lastError
  };
}

async function post(path, body) {
  const response = await fetch(`${base}${path}`, {
    method: 'POST',
    headers: { 'Content-Type': 'text/plain; charset=utf-8' },
    body
  });
  if (!response.ok) throw new Error(`引擎接口 ${path} 返回 ${response.status}`);
  return response.json();
}

async function probe() {
  try {
    const response = await fetch(`${base}/health`, { signal: AbortSignal.timeout(500) });
    return response.ok;
  } catch {
    return false;
  }
}

export async function startEngine() {
  if (await probe()) {
    ready = true;
    lastError = '';
    return true;
  }
  if (!existsSync(exePath)) {
    lastError = '引擎未编译：engine/bin/rules-engine.exe 不存在，请先运行 engine/build.cmd';
    return false;
  }

  child = spawn(exePath, [String(PORT)], {
    cwd: engineDir,
    stdio: ['ignore', 'pipe', 'pipe'],
    windowsHide: true
  });
  child.stdout.on('data', (chunk) => process.stdout.write(`[engine] ${chunk}`));
  child.stderr.on('data', (chunk) => process.stderr.write(`[engine] ${chunk}`));
  child.on('exit', (code) => {
    ready = false;
    child = null;
    lastError = `引擎进程已退出（code ${code}）`;
  });

  for (let i = 0; i < 50; i += 1) {
    if (await probe()) {
      ready = true;
      lastError = '';
      return true;
    }
    await new Promise((resolve) => setTimeout(resolve, 100));
  }
  lastError = '引擎启动超时（5s）';
  return false;
}

export async function moderateText(text) {
  if (!ready) return null;
  try {
    return await post('/moderate', text);
  } catch (error) {
    ready = false;
    lastError = error.message;
    return null;
  }
}

export async function hotnessBatch(items) {
  if (!ready || items.length === 0) return null;
  const body = items
    .map((item) => `${item.likeCount},${item.commentCount},${item.shareCount},${item.ageHours}`)
    .join('\n');
  try {
    return await post('/hotness', body);
  } catch (error) {
    ready = false;
    lastError = error.message;
    return null;
  }
}

export async function analyzeEmotion(text) {
  if (!ready) return null;
  try {
    return await post('/emotion', text);
  } catch (error) {
    ready = false;
    lastError = error.message;
    return null;
  }
}

export async function extractKeywords(lines) {
  if (!ready || lines.length === 0) return null;
  try {
    return await post('/keywords', lines.join('\n'));
  } catch (error) {
    ready = false;
    lastError = error.message;
    return null;
  }
}

export async function reloadEngine() {
  if (!ready) return null;
  try {
    return await post('/reload', '');
  } catch (error) {
    lastError = error.message;
    return null;
  }
}

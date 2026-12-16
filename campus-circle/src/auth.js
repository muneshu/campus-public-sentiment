import { createHmac, randomBytes, timingSafeEqual } from 'node:crypto';
import { existsSync, mkdirSync, readFileSync, writeFileSync } from 'node:fs';
import { dirname, join } from 'node:path';
import { fileURLToPath } from 'node:url';

const root = join(dirname(fileURLToPath(import.meta.url)), '..');
const dataDir = join(root, 'data');
mkdirSync(dataDir, { recursive: true });

const secretPath = join(dataDir, 'secret.key');
let secret = existsSync(secretPath) ? readFileSync(secretPath, 'utf8').trim() : '';
if (!secret) {
  secret = randomBytes(32).toString('hex');
  writeFileSync(secretPath, secret, { mode: 0o600 });
}

const TTL = 7 * 24 * 60 * 60 * 1000;
const encode = (value) => Buffer.from(value).toString('base64url');
const mac = (value) => createHmac('sha256', secret).update(value).digest('base64url');

export function signToken(userId) {
  const payload = encode(JSON.stringify({ uid: userId, exp: Date.now() + TTL }));
  return `${payload}.${mac(payload)}`;
}

export function verifyToken(token) {
  const [payload, signature] = String(token).split('.');
  if (!payload || !signature) return null;
  const expected = mac(payload);
  if (signature.length !== expected.length) return null;
  if (!timingSafeEqual(Buffer.from(signature), Buffer.from(expected))) return null;
  try {
    const data = JSON.parse(Buffer.from(payload, 'base64url').toString('utf8'));
    if (!data.uid || !data.exp || data.exp < Date.now()) return null;
    return data;
  } catch {
    return null;
  }
}

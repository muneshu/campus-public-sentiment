import { readFile, writeFile } from 'node:fs/promises';
import { dirname, join } from 'node:path';
import { fileURLToPath } from 'node:url';

export const CATEGORIES = ['违法违规', '涉稳', '人身安全', '广告营销', '不文明用语'];
export const SEVERITIES = ['high', 'medium', 'low'];
export const ACTIONS = ['block', 'review', 'flag'];

const rulesPath = join(
  dirname(fileURLToPath(import.meta.url)),
  '..',
  'engine',
  'rules',
  'rules.txt'
);

const HEADER = [
  '# 校园舆情规则库',
  '# 格式：词条|分类|严重级别(high/medium/low)|处置动作(block/review/flag)',
  '# block=直接拦截，review=转人工复核，flag=标记但不拦截',
  ''
].join('\n');

export async function readRules() {
  const raw = await readFile(rulesPath, 'utf8');
  const rules = [];
  raw.split(/\r?\n/).forEach((line) => {
    const text = line.trim();
    if (!text || text.startsWith('#')) return;
    const [word, category, severity, action] = text.split('|').map((part) => part.trim());
    if (!word || !category) return;
    rules.push({ index: rules.length, word, category, severity, action });
  });
  return rules;
}

export async function writeRules(rules) {
  const lines = rules.map((rule) => [rule.word, rule.category, rule.severity, rule.action].join('|'));
  await writeFile(rulesPath, `${HEADER}\n${lines.join('\n')}\n`, 'utf8');
}

export function validateRule({ word, category, severity, action }) {
  const value = String(word ?? '').trim();
  if (!value) return '词条不能为空';
  if (value.length > 40) return '词条不能超过 40 个字符';
  if (/[|\r\n]/.test(value)) return '词条不能包含竖线或换行';
  if (!CATEGORIES.includes(category)) return '请选择有效的分类';
  if (!SEVERITIES.includes(severity)) return '请选择有效的严重级别';
  if (!ACTIONS.includes(action)) return '请选择有效的处置动作';
  return null;
}

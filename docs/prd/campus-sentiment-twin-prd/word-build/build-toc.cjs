const { execFileSync } = require('child_process');
const fs = require('fs');
const path = require('path');

const dir = __dirname;
const outDoc = path.join(dir, '..', '校园实时舆情与数字孪生动态圈子系统-产品需求文档-v1.0.docx');
const preview = path.join(dir, '_preview');
fs.mkdirSync(preview, { recursive: true });

const norm = (s) => s.replace(/\s+/g, '');

function build(env) {
  execFileSync(process.execPath, ['generate.cjs'], {
    cwd: dir,
    env: { ...process.env, ...env },
    stdio: 'inherit'
  });
}

function renderPages() {
  for (const f of fs.readdirSync(preview)) {
    if (f.endsWith('.pdf') || f.endsWith('.txt')) fs.unlinkSync(path.join(preview, f));
  }
  execFileSync('soffice', ['--headless', '--convert-to', 'pdf', '--outdir', preview, outDoc], { stdio: 'inherit' });
  const pdf = fs.readdirSync(preview).find((f) => f.endsWith('.pdf'));
  const pdftotext = path.join(process.env.APPDATA, 'TRAE SOLO CN', 'ModularData', 'ai-agent', 'vm', 'tools', 'app', 'poppler', 'pdftotext.exe');
  execFileSync(pdftotext, ['-layout', path.join(preview, pdf), path.join(preview, 'doc.txt')], { stdio: 'inherit' });
  return fs.readFileSync(path.join(preview, 'doc.txt'), 'utf8').split('\f');
}

function locate(headings, pages, startIndex) {
  const map = {};
  for (const h of headings) {
    const key = norm(h.text);
    let found = 0;
    for (const exact of [true, false]) {
      for (let i = startIndex; i < pages.length && !found; i += 1) {
        const hit = pages[i]
          .split(/\r?\n/)
          .some((line) => {
            const value = norm(line);
            return exact ? value === key : value.startsWith(key);
          });
        if (hit) found = i + 1;
      }
      if (found) break;
    }
    if (!found) console.warn('[warn] heading not located:', h.text);
    map[key] = found;
  }
  return map;
}

const readHeadings = () => JSON.parse(fs.readFileSync(path.join(dir, 'headings.json'), 'utf8'));

build({ SKIP_TOC: '1' });
const headings = readHeadings();
const plain = locate(headings, renderPages(), 1);

const shifted = {};
for (const [k, v] of Object.entries(plain)) shifted[k] = v + 1;
fs.writeFileSync(path.join(dir, 'toc-pages.json'), JSON.stringify(shifted, null, 2));

build({});
const actual = locate(readHeadings(), renderPages(), 2);

const mismatch = Object.entries(actual).filter(([k, v]) => shifted[k] !== v);
if (mismatch.length) {
  console.warn('[fix] adjusting page numbers:', mismatch);
  fs.writeFileSync(path.join(dir, 'toc-pages.json'), JSON.stringify(actual, null, 2));
  build({});
  renderPages();
  const final = locate(readHeadings(), renderPages(), 2);
  const left = Object.entries(final).filter(([k, v]) => actual[k] !== v);
  if (left.length) console.warn('[warn] still mismatched:', left);
}

console.log('[done] toc pages:', actual);

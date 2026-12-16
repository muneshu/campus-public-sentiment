"""校园圈本地知识库：检索 + LLM 问答。

只用 Python 标准库：
- 文档：ai/kb/*.md，按二级标题切块，超长小节按句子再切
- 检索：中文二元组 + BM25，返回带来源的片段
- 生成：调用 OpenAI 兼容的 /chat/completions；未配置、不可达或超时时
  退化为抽取式回答，保证离线环境也能演示

环境变量：
- LLM_BASE_URL  默认 http://127.0.0.1:11434/v1（本地 Ollama）
- LLM_MODEL     默认 qwen2.5:7b
- LLM_API_KEY   为空时不发送 Authorization
- LLM_TIMEOUT   默认 20 秒
"""

import json
import math
import os
import re
import time
import urllib.error
import urllib.request

KB_DIR = os.path.join(os.path.dirname(os.path.abspath(__file__)), "kb")
MAX_CHUNK = 560
DEFAULT_TOP_K = 4

K1 = 1.5
B = 0.75

LLM_BASE_URL = os.environ.get("LLM_BASE_URL", "http://127.0.0.1:11434/v1").strip().rstrip("/")
LLM_MODEL = os.environ.get("LLM_MODEL", "qwen2.5:7b").strip()
LLM_API_KEY = os.environ.get("LLM_API_KEY", "").strip()
LLM_TIMEOUT = float(os.environ.get("LLM_TIMEOUT", "20"))
LLM_ENABLED = bool(LLM_BASE_URL) and LLM_BASE_URL.lower() not in ("off", "none", "0")

SYSTEM_PROMPT = (
    "你是校园圈助手，负责回答校园生活相关问题。"
    "只能依据给定的知识库资料作答，不要编造资料之外的事实。"
    "用中文回答，先给结论，再给必要步骤；资料不足时明确说明「知识库暂未收录」。"
    "引用资料时在句末标注编号，例如 [1]。"
)

_LAST = {"ok": None, "error": "", "at": 0.0, "latency": 0}
_PROBE = {"at": 0.0, "ok": None, "error": ""}


def _tokenize(text):
    text = (text or "").lower()
    tokens = []
    for word in re.findall(r"[a-z0-9]+", text):
        tokens.append(word)
    for run in re.findall(r"[\u4e00-\u9fa5]+", text):
        if len(run) == 1:
            tokens.append(run)
            continue
        for i in range(len(run) - 1):
            tokens.append(run[i:i + 2])
    return tokens


def _sentences(text):
    parts = re.split(r"(?<=[。！？；])", text)
    return [part.strip() for part in parts if part.strip()]


def _split_long(text):
    if len(text) <= MAX_CHUNK:
        return [text]
    pieces = []
    buf = ""
    for sentence in _sentences(text):
        if buf and len(buf) + len(sentence) > MAX_CHUNK:
            pieces.append(buf)
            buf = sentence
        else:
            buf += sentence
    if buf:
        pieces.append(buf)
    return pieces


def _read_doc(name, raw):
    title = os.path.splitext(name)[0]
    sections = []
    current = "概述"
    buf = []

    for line in raw.splitlines():
        stripped = line.strip()
        if not stripped:
            continue
        if stripped.startswith("## "):
            if buf:
                sections.append((current, " ".join(buf)))
            current = stripped[3:].strip() or current
            buf = []
        elif stripped.startswith("# "):
            title = stripped[2:].strip() or title
        else:
            buf.append(stripped)
    if buf:
        sections.append((current, " ".join(buf)))

    chunks = []
    for section, text in sections:
        for piece in _split_long(text):
            chunks.append({
                "title": title,
                "section": section,
                "source": name,
                "text": piece,
            })
    return chunks


def _snippet(text, query, width=90):
    tokens = sorted(set(_tokenize(query)), key=len, reverse=True)
    position = -1
    for token in tokens:
        if len(token) < 2:
            continue
        position = text.find(token)
        if position >= 0:
            break
    if position < 0:
        return text[:width] + ("…" if len(text) > width else "")
    start = max(0, position - width // 3)
    end = min(len(text), position + width)
    prefix = "…" if start > 0 else ""
    suffix = "…" if end < len(text) else ""
    return prefix + text[start:end] + suffix


class KnowledgeBase:
    def __init__(self):
        self.docs = []
        self.chunks = []
        self.tf = []
        self.lengths = []
        self.df = {}
        self.avg_len = 0.0
        self.built_at = 0.0
        self.build()

    def build(self):
        chunks = []
        docs = []
        if os.path.isdir(KB_DIR):
            for name in sorted(os.listdir(KB_DIR)):
                if not name.lower().endswith(".md"):
                    continue
                path = os.path.join(KB_DIR, name)
                try:
                    with open(path, "r", encoding="utf-8-sig") as handle:
                        raw = handle.read()
                except OSError:
                    continue
                doc_chunks = _read_doc(name, raw)
                if not doc_chunks:
                    continue
                chunks.extend(doc_chunks)
                docs.append({
                    "name": os.path.splitext(name)[0],
                    "source": name,
                    "sections": len({chunk["section"] for chunk in doc_chunks}),
                    "chars": sum(len(chunk["text"]) for chunk in doc_chunks),
                })

        self.docs = docs
        self.chunks = chunks
        self.tf = []
        self.lengths = []
        self.df = {}

        for chunk in chunks:
            counts = {}
            tokens = _tokenize(chunk["title"] + " " + chunk["section"] + " " + chunk["text"])
            for token in tokens:
                counts[token] = counts.get(token, 0) + 1
            self.tf.append(counts)
            self.lengths.append(len(tokens))
            for token in counts:
                self.df[token] = self.df.get(token, 0) + 1

        self.avg_len = (sum(self.lengths) / len(self.lengths)) if self.lengths else 0.0
        self.built_at = time.time()

    def search(self, query, top_k=DEFAULT_TOP_K):
        tokens = _tokenize(query)
        if not tokens or not self.chunks:
            return []

        query_counts = {}
        for token in tokens:
            query_counts[token] = query_counts.get(token, 0) + 1

        total = len(self.chunks)
        scored = []
        for index, counts in enumerate(self.tf):
            length = self.lengths[index] or 1
            score = 0.0
            for token, weight in query_counts.items():
                freq = counts.get(token, 0)
                if not freq:
                    continue
                df = self.df.get(token, 0)
                idf = math.log(1 + (total - df + 0.5) / (df + 0.5))
                norm = freq + K1 * (1 - B + B * length / (self.avg_len or 1))
                score += idf * (freq * (K1 + 1) / norm) * min(weight, 3)
            if score > 0:
                scored.append((score, index))

        scored.sort(key=lambda item: (-item[0], item[1]))

        hits = []
        for score, index in scored[:max(1, min(top_k, 8))]:
            chunk = self.chunks[index]
            hits.append({
                "title": chunk["title"],
                "section": chunk["section"],
                "source": chunk["source"],
                "text": chunk["text"],
                "score": round(score, 3),
                "snippet": _snippet(chunk["text"], query),
            })
        return hits

    def status(self, probe=False):
        if probe:
            _probe_llm(force=True)
        return {
            "ready": bool(self.chunks),
            "docs": len(self.docs),
            "chunks": len(self.chunks),
            "builtAt": round(self.built_at, 3),
            "sources": self.docs,
            "llm": {
                "enabled": LLM_ENABLED,
                "model": LLM_MODEL,
                "baseUrl": LLM_BASE_URL,
                "online": _PROBE["ok"],
                "probeError": _PROBE["error"],
                "lastOk": _LAST["ok"],
                "lastError": _LAST["error"],
                "lastLatency": _LAST["latency"],
            },
        }


def _chat_url():
    if LLM_BASE_URL.endswith("/chat/completions"):
        return LLM_BASE_URL
    return LLM_BASE_URL + "/chat/completions"


def _models_url():
    return LLM_BASE_URL + "/models"


def _headers():
    headers = {"Content-Type": "application/json; charset=utf-8"}
    if LLM_API_KEY:
        headers["Authorization"] = "Bearer " + LLM_API_KEY
    return headers


def _probe_llm(force=False):
    if not LLM_ENABLED:
        return
    now = time.time()
    if not force and now - _PROBE["at"] < 30:
        return
    _PROBE["at"] = now
    try:
        request = urllib.request.Request(_models_url(), headers=_headers(), method="GET")
        with urllib.request.urlopen(request, timeout=5) as response:
            response.read(2048)
        _PROBE["ok"] = True
        _PROBE["error"] = ""
    except Exception as exc:  # 网络异常、超时、鉴权失败都视为不可用
        _PROBE["ok"] = False
        _PROBE["error"] = str(exc)


def _context(hits):
    lines = []
    for index, hit in enumerate(hits, start=1):
        lines.append("[%d] 《%s · %s》%s" % (index, hit["title"], hit["section"], hit["text"]))
    return "\n".join(lines)


def _llm_answer(question, hits):
    payload = json.dumps({
        "model": LLM_MODEL,
        "messages": [
            {"role": "system", "content": SYSTEM_PROMPT},
            {"role": "user", "content": "知识库资料：\n%s\n\n问题：%s" % (_context(hits), question)},
        ],
        "temperature": 0.2,
        "max_tokens": 900,
        "stream": False,
    }, ensure_ascii=False).encode("utf-8")

    request = urllib.request.Request(_chat_url(), data=payload, headers=_headers(), method="POST")
    with urllib.request.urlopen(request, timeout=LLM_TIMEOUT) as response:
        data = json.loads(response.read().decode("utf-8"))

    choices = data.get("choices") or []
    if not choices:
        raise ValueError("LLM 未返回 choices")
    content = (choices[0].get("message") or {}).get("content") or ""
    content = content.strip()
    if not content:
        raise ValueError("LLM 返回空内容")
    return content


def _extractive_answer(question, hits):
    tokens = set(_tokenize(question))
    lines = []
    for index, hit in enumerate(hits[:2], start=1):
        sentences = _sentences(hit["text"])
        ranked = sorted(sentences, key=lambda item: -len(tokens & set(_tokenize(item))))
        picked = [item for item in ranked[:2] if item]
        if not picked:
            picked = [hit["text"][:120]]
        picked.sort(key=lambda item: hit["text"].find(item))
        lines.append("根据《%s · %s》[%d]：%s" % (hit["title"], hit["section"], index, "".join(picked)))
    return "\n".join(lines)


def _citations(hits):
    return [{
        "n": index,
        "title": hit["title"],
        "section": hit["section"],
        "source": hit["source"],
        "score": hit["score"],
        "snippet": hit["snippet"],
    } for index, hit in enumerate(hits, start=1)]


def ask(question, top_k=DEFAULT_TOP_K):
    started = time.time()
    hits = KB.search(question, top_k)

    if not hits:
        return {
            "answer": "知识库暂未收录与「%s」相关的内容。可以换个说法，或到信息流发帖求助。" % question[:40],
            "mode": "none",
            "model": "bm25",
            "citations": [],
            "latency": 0,
        }

    best = hits[0]["score"]
    hits = [hit for hit in hits if hit["score"] >= best * 0.45][:3]

    answer = None
    mode = "extractive"
    error = ""

    if LLM_ENABLED:
        try:
            answer = _llm_answer(question, hits)
            mode = "llm"
            _LAST.update({"ok": True, "error": "", "at": time.time(), "latency": 0})
        except Exception as exc:
            error = str(exc)
            _LAST.update({"ok": False, "error": error, "at": time.time(), "latency": 0})

    if answer is None:
        answer = _extractive_answer(question, hits)

    latency = int((time.time() - started) * 1000)
    if mode == "llm":
        _LAST["latency"] = latency

    payload = {
        "answer": answer,
        "mode": mode,
        "model": LLM_MODEL if mode == "llm" else "bm25-extractive",
        "citations": _citations(hits),
        "latency": latency,
    }
    if error:
        payload["llmError"] = error
    return payload


KB = KnowledgeBase()

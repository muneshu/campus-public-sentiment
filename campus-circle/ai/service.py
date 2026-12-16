"""校园圈 AI 语义识别与本地知识库薄服务。

只用 Python 标准库，不依赖任何第三方包：
- 语义情绪：词典 + 否定 / 程度副词修正
- 反讽识别：正面措辞 × 负面事件、反讽标记、反问句式
- 话题归类：校园话题关键词打分
- 意图识别：投诉 / 求助 / 称赞 / 提问 / 分享
- 本地知识库：BM25 检索 + 可选 LLM 生成（见 ai/kb.py）

启动：python ai/service.py [port]，默认 127.0.0.1:7072。
"""

import json
import os
import re
import sys
import time
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

from kb import KB, ask as kb_ask, DEFAULT_TOP_K

VERSION = "1.1.0"
MODEL = "lexicon-rule-v1"
START_AT = time.time()
MAX_BODY = 256 * 1024

POSITIVE = {
    "满意": 1.0,
    "喜欢": 0.9,
    "开心": 0.9,
    "治愈": 0.9,
    "值得": 0.8,
    "划算": 0.8,
    "方便": 0.7,
    "安静": 0.7,
    "贴心": 0.9,
    "高效": 0.9,
    "给力": 0.9,
    "不错": 0.8,
    "真棒": 1.0,
    "太好了": 1.0,
    "感动": 0.9,
    "感谢": 0.7,
    "谢谢": 0.7,
    "辛苦": 0.6,
    "进步": 0.7,
    "舒服": 0.8,
    "温暖": 0.8,
    "好用": 0.7,
    "靠谱": 0.8,
    "好吃": 0.8,
    "足": 0.5,
    "有用": 0.7,
    "快": 0.4,
}

NEGATIVE = {
    "停水": 1.0,
    "停热水": 1.0,
    "停": 0.5,
    "坏了": 0.9,
    "故障": 0.9,
    "报修": 0.8,
    "维修": 0.5,
    "投诉": 0.9,
    "没人管": 1.0,
    "没人": 0.7,
    "垃圾": 0.9,
    "难吃": 0.9,
    "太贵": 0.9,
    "涨价": 0.8,
    "贵": 0.5,
    "排队": 0.7,
    "吵": 0.8,
    "闷": 0.7,
    "冷": 0.6,
    "脏": 0.8,
    "差": 0.8,
    "烦": 0.7,
    "累": 0.6,
    "焦虑": 0.8,
    "难过": 0.8,
    "失望": 0.9,
    "生气": 0.8,
    "离谱": 0.9,
    "无语": 0.8,
    "崩溃": 0.9,
    "漏": 0.7,
    "堵": 0.7,
    "迟到": 0.7,
    "敷衍": 0.9,
    "推诿": 0.9,
    "不作为": 0.9,
    "问题": 0.4,
    "投诉无门": 1.0,
    "没人给个说法": 1.0,
}

NEGATIONS = ("不", "没", "无", "别", "未", "非", "毫无")
INTENSIFIERS = (
    ("非常", 1.4),
    ("特别", 1.3),
    ("极其", 1.5),
    ("有点", 0.8),
    ("稍微", 0.7),
    ("很", 1.2),
    ("太", 1.3),
    ("真", 1.25),
    ("超", 1.3),
    ("巨", 1.3),
)

IRONY_MARKERS = (
    "呵呵",
    "真棒",
    "真行",
    "可真",
    "真是",
    "太好了",
    "真贴心",
    "真高效",
    "效率真高",
    "有意思",
    "笑死",
    "绝了",
    "佩服",
    "厉害了",
    "谢谢啊",
    "辛苦了",
    "呢",
)

TOPICS = (
    ("后勤报修", ("热水", "停水", "报修", "维修", "后勤", "空调", "管道", "宿舍", "断电", "漏水", "故障", "师傅", "修好")),
    ("失物招领", ("捡到", "丢失", "失物", "认领", "U盘", "u盘", "校园卡", "钥匙", "钱包", "值班室")),
    ("学习资源", ("图书馆", "占座", "复习", "期末", "自习", "资料", "考试", "作业", "课程", "论文", "刷题")),
    ("餐饮服务", ("食堂", "窗口", "牛腩", "套餐", "涨价", "饭菜", "外卖", "餐", "价格", "分量")),
    ("运动健身", ("操场", "跑步", "夜跑", "配速", "篮球", "球场", "运动", "健身", "打卡", "草坪")),
    ("情绪倾诉", ("治愈", "烦", "累", "焦虑", "难过", "开心", "压力", "emo", "崩溃", "心情", "解压")),
    ("校园活动", ("活动", "社团", "讲座", "比赛", "报名", "志愿", "晚会", "招新")),
)

HELP_WORDS = ("求", "请问", "谁有", "推荐", "怎么", "哪里", "能不能", "有没有", "求助", "寻")
COMPLAINT_WORDS = ("投诉", "没人管", "到底", "说法", "退钱", "不作为", "推诿", "敷衍", "曝光")
PRAISE_WORDS = ("谢谢", "感谢", "推荐", "好评", "点赞", "值得", "真棒", "太好吃")


def _score_lexicon(text, lexicon):
    total = 0.0
    hits = []
    for word, weight in lexicon.items():
        start = 0
        while True:
            index = text.find(word, start)
            if index < 0:
                break
            start = index + len(word)
            before = text[max(0, index - 3):index]
            factor = 1.0
            for marker, boost in INTENSIFIERS:
                if before.endswith(marker):
                    factor = boost
                    break
            sign = -1.0 if any(before.endswith(neg) for neg in NEGATIONS) else 1.0
            total += weight * factor * sign
            hits.append(word)
    return total, hits


IRONY_THRESHOLD = 0.6


def detect_irony(text, pos_hits, neg_hits):
    score = 0.0
    signals = []

    if pos_hits and neg_hits:
        score += 0.4
        signals.append("正面措辞与负面事件并存")

    marker_hits = [marker for marker in IRONY_MARKERS if marker in text]
    if marker_hits:
        score += min(0.35, 0.18 * len(marker_hits))
        signals.append("反讽标记：" + "、".join(marker_hits[:3]))

    if re.search(r"真[^，。！？\s]{1,4}", text):
        score += 0.1
        signals.append("「真…」反语结构")

    if re.search(r"不是[^，。]{0,12}吗", text) or "难道" in text:
        score += 0.2
        signals.append("反问句式")

    if neg_hits and re.search(r"又[^，。]{0,10}了", text):
        score += 0.1
        signals.append("「又…了」重复抱怨")

    if neg_hits and re.search(r"真[^，。！？\s]{1,4}[啊呢呀]", text):
        score += 0.25
        signals.append("「真…啊/呢」反语语气")

    if "呵呵" in text or "笑死" in text or "绝了" in text:
        score += 0.15
        signals.append("口语化讽刺")

    return min(1.0, score), signals


def classify_topics(text):
    scored = []
    for label, words in TOPICS:
        hits = [word for word in words if word in text]
        if hits:
            scored.append((label, hits, min(1.0, 0.35 * len(hits))))
    scored.sort(key=lambda item: (item[2], len(item[1])), reverse=True)
    return scored[:2]


def detect_intent(text, sentiment, irony):
    if irony >= 0.55 or (sentiment == "negative" and any(word in text for word in COMPLAINT_WORDS)):
        return "投诉"
    if sentiment == "positive" and any(word in text for word in PRAISE_WORDS):
        return "称赞"
    if any(word in text for word in HELP_WORDS):
        return "求助"
    if "？" in text or "?" in text or "吗" in text:
        return "提问"
    return "分享"


def analyze(text):
    text = (text or "").strip()[:500]
    pos_score, pos_hits = _score_lexicon(text, POSITIVE)
    neg_score, neg_hits = _score_lexicon(text, NEGATIVE)

    magnitude = abs(pos_score) + abs(neg_score)
    score = (pos_score - neg_score) / magnitude if magnitude else 0.0
    score = max(-1.0, min(1.0, score * 0.9))

    irony, irony_signals = detect_irony(text, pos_hits, neg_hits)
    if irony >= 0.55:
        score = -max(0.45, min(0.95, 0.45 + irony * 0.4))

    if score >= 0.15:
        sentiment = "positive"
    elif score <= -0.15:
        sentiment = "negative"
    else:
        sentiment = "neutral"

    matches = len(pos_hits) + len(neg_hits)
    confidence = 0.35 + min(0.4, matches * 0.12) + (0.1 if irony >= 0.55 else 0)
    if matches == 0 and irony < 0.55:
        confidence = 0.3
    confidence = round(min(0.95, confidence), 3)

    topics = classify_topics(text)
    topic = topics[0][0] if topics else "校园日常"
    signals = list(irony_signals) if irony >= 0.55 else []
    if topics:
        signals.append(f"话题命中：{topics[0][0]}（{'、'.join(topics[0][1][:3])}）")
    if neg_hits:
        signals.append("负面词：" + "、".join(neg_hits[:3]))
    if pos_hits:
        signals.append("正面词：" + "、".join(pos_hits[:3]))

    keywords = []
    for word in pos_hits + neg_hits + ([w for _, hits, _ in topics for w in hits]):
        if word not in keywords:
            keywords.append(word)

    return {
        "sentiment": sentiment,
        "score": round(score, 3),
        "confidence": confidence,
        "irony": irony >= 0.55,
        "ironyScore": round(irony, 3),
        "topic": topic,
        "topics": [{"label": label, "score": round(weight, 3)} for label, _, weight in topics],
        "intent": detect_intent(text, sentiment, irony),
        "keywords": keywords[:8],
        "signals": signals[:5],
        "model": MODEL,
    }


class Handler(BaseHTTPRequestHandler):
    server_version = "CampusAI/" + VERSION

    def log_message(self, fmt, *args):
        sys.stderr.write("[ai] %s\n" % (fmt % args))

    def _reply(self, status, payload):
        body = json.dumps(payload, ensure_ascii=False).encode("utf-8")
        self.send_response(status)
        self.send_header("Content-Type", "application/json; charset=utf-8")
        self.send_header("Content-Length", str(len(body)))
        self.end_headers()
        self.wfile.write(body)

    def _read_json(self):
        length = int(self.headers.get("Content-Length") or 0)
        if length <= 0 or length > MAX_BODY:
            return {}
        raw = self.rfile.read(length)
        try:
            return json.loads(raw.decode("utf-8"))
        except (ValueError, UnicodeDecodeError):
            return {}

    def do_GET(self):
        if self.path == "/health":
            kb_state = KB.status()
            self._reply(200, {
                "status": "ok",
                "service": "ai-semantic",
                "version": VERSION,
                "model": MODEL,
                "uptime": round(time.time() - START_AT, 1),
                "lexicon": {
                    "positive": len(POSITIVE),
                    "negative": len(NEGATIVE),
                    "topics": len(TOPICS),
                },
                "kb": {
                    "ready": kb_state["ready"],
                    "docs": kb_state["docs"],
                    "chunks": kb_state["chunks"],
                    "llm": {
                        "enabled": kb_state["llm"]["enabled"],
                        "model": kb_state["llm"]["model"],
                        "online": kb_state["llm"]["online"],
                    },
                },
            })
            return

        if self.path == "/kb/health":
            self._reply(200, KB.status(probe=True))
            return

        self._reply(404, {"error": "接口不存在"})

    def do_POST(self):
        if self.path == "/analyze":
            payload = self._read_json()
            text = payload.get("text") if isinstance(payload, dict) else ""
            if not isinstance(text, str) or not text.strip():
                self._reply(400, {"error": "text 不能为空"})
                return
            self._reply(200, analyze(text))
            return

        if self.path == "/batch":
            payload = self._read_json()
            lines = payload.get("texts") if isinstance(payload, dict) else None
            if not isinstance(lines, list):
                self._reply(400, {"error": "texts 必须是数组"})
                return
            items = [analyze(str(line)) for line in lines[:200]]
            self._reply(200, {"items": items})
            return

        if self.path == "/kb/search":
            payload = self._read_json()
            query = payload.get("query") if isinstance(payload, dict) else ""
            if not isinstance(query, str) or not query.strip():
                self._reply(400, {"error": "query 不能为空"})
                return
            try:
                top_k = int(payload.get("topK", DEFAULT_TOP_K))
            except (TypeError, ValueError):
                top_k = DEFAULT_TOP_K
            query = query.strip()[:120]
            hits = KB.search(query, top_k)
            self._reply(200, {"query": query, "total": len(hits), "items": hits})
            return

        if self.path == "/kb/ask":
            payload = self._read_json()
            question = payload.get("question") if isinstance(payload, dict) else ""
            if not isinstance(question, str) or not question.strip():
                self._reply(400, {"error": "question 不能为空"})
                return
            self._reply(200, kb_ask(question.strip()[:200]))
            return

        if self.path == "/kb/reload":
            KB.build()
            self._reply(200, {"reloaded": True, "docs": len(KB.docs), "chunks": len(KB.chunks)})
            return

        self._reply(404, {"error": "接口不存在"})


def main():
    port = int(sys.argv[1]) if len(sys.argv) > 1 else int(os.environ.get("AI_PORT", "7072"))
    if hasattr(sys.stdout, "reconfigure"):
        sys.stdout.reconfigure(encoding="utf-8")
        sys.stderr.reconfigure(encoding="utf-8")
    server = ThreadingHTTPServer(("127.0.0.1", port), Handler)
    print(
        f"[ai] semantic service listening on 127.0.0.1:{port} model={MODEL} "
        f"kb={len(KB.docs)}docs/{len(KB.chunks)}chunks",
        flush=True,
    )
    try:
        server.serve_forever()
    except KeyboardInterrupt:
        pass
    finally:
        server.server_close()


if __name__ == "__main__":
    main()

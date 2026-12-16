// 校园舆情 · 文本规则引擎（C++）
// 职责：敏感词 DFA 匹配、SimHash 去重指纹、热度计算，通过本地 HTTP 暴露给 Node 业务层。
#define WIN32_LEAN_AND_MEAN
#define NOMINMAX
#include <winsock2.h>
#include <ws2tcpip.h>

#include <algorithm>
#include <cctype>
#include <cmath>
#include <cstdint>
#include <cstdio>
#include <cstdlib>
#include <cstring>
#include <ctime>
#include <fstream>
#include <map>
#include <memory>
#include <mutex>
#include <set>
#include <shared_mutex>
#include <sstream>
#include <string>
#include <thread>
#include <vector>

struct Rule {
  std::string word;
  std::string category;
  std::string severity;
  std::string action;
};

static std::string trim(const std::string& s) {
  size_t b = 0;
  size_t e = s.size();
  while (b < e && (s[b] == ' ' || s[b] == '\t' || s[b] == '\r' || s[b] == '\n')) ++b;
  while (e > b && (s[e - 1] == ' ' || s[e - 1] == '\t' || s[e - 1] == '\r' || s[e - 1] == '\n')) --e;
  return s.substr(b, e - b);
}

static int utf8Len(unsigned char c) {
  if (c < 0x80) return 1;
  if ((c >> 5) == 0x6) return 2;
  if ((c >> 4) == 0xE) return 3;
  if ((c >> 3) == 0x1E) return 4;
  return 1;
}

static uint32_t decodeUtf8(const std::string& cp) {
  unsigned char c = (unsigned char)cp[0];
  if (cp.size() == 1) return c;
  if (cp.size() == 2) return ((c & 0x1F) << 6) | ((unsigned char)cp[1] & 0x3F);
  if (cp.size() == 3)
    return ((c & 0x0F) << 12) | (((unsigned char)cp[1] & 0x3F) << 6) | ((unsigned char)cp[2] & 0x3F);
  return ((c & 0x07) << 18) | (((unsigned char)cp[1] & 0x3F) << 12) |
         (((unsigned char)cp[2] & 0x3F) << 6) | ((unsigned char)cp[3] & 0x3F);
}

static int charCount(const std::string& s, size_t from, size_t to) {
  int n = 0;
  for (size_t i = from; i < to && i < s.size();) {
    i += (size_t)utf8Len((unsigned char)s[i]);
    ++n;
  }
  return n;
}

static std::string jsonEscape(const std::string& s) {
  std::string out;
  out.reserve(s.size() + 8);
  for (unsigned char c : s) {
    switch (c) {
      case '"': out += "\\\""; break;
      case '\\': out += "\\\\"; break;
      case '\n': out += "\\n"; break;
      case '\r': out += "\\r"; break;
      case '\t': out += "\\t"; break;
      default:
        if (c < 0x20) {
          char buf[8];
          std::snprintf(buf, sizeof(buf), "\\u%04x", c);
          out += buf;
        } else {
          out += (char)c;
        }
    }
  }
  return out;
}

// ---------------- Aho-Corasick ----------------
struct Hit {
  int wordIndex = -1;
  int startByte = 0;
  int endByte = 0;
};

class Engine {
 public:
  struct Node {
    std::vector<int> next;
    int fail = 0;
    std::vector<int> out;
    Node() : next(256, -1) {}
  };

  std::vector<Node> nodes;
  std::vector<Rule> rules;

  void build(std::vector<Rule> input) {
    rules = std::move(input);
    nodes.clear();
    nodes.push_back(Node());

    for (int i = 0; i < (int)rules.size(); ++i) {
      int cur = 0;
      const std::string& w = rules[i].word;
      for (unsigned char ch : w) {
        int nx = nodes[cur].next[ch];
        if (nx == -1) {
          nx = (int)nodes.size();
          nodes.push_back(Node());
          nodes[cur].next[ch] = nx;
        }
        cur = nx;
      }
      nodes[cur].out.push_back(i);
    }

    std::vector<int> queue;
    for (int c = 0; c < 256; ++c) {
      int nx = nodes[0].next[c];
      if (nx != -1) {
        nodes[nx].fail = 0;
        queue.push_back(nx);
      } else {
        nodes[0].next[c] = 0;
      }
    }

    for (size_t head = 0; head < queue.size(); ++head) {
      int u = queue[head];
      for (int c = 0; c < 256; ++c) {
        int v = nodes[u].next[c];
        if (v != -1) {
          nodes[v].fail = nodes[nodes[u].fail].next[c];
          const std::vector<int>& inherited = nodes[nodes[v].fail].out;
          nodes[v].out.insert(nodes[v].out.end(), inherited.begin(), inherited.end());
          queue.push_back(v);
        } else {
          nodes[u].next[c] = nodes[nodes[u].fail].next[c];
        }
      }
    }
  }

  void search(const std::string& text, std::vector<Hit>& hits) const {
    if (nodes.empty()) return;
    int cur = 0;
    for (int i = 0; i < (int)text.size(); ++i) {
      cur = nodes[cur].next[(unsigned char)text[i]];
      for (int idx : nodes[cur].out) {
        int len = (int)rules[idx].word.size();
        Hit h;
        h.wordIndex = idx;
        h.startByte = i - len + 1;
        h.endByte = i + 1;
        hits.push_back(h);
      }
    }
  }
};

// ---------------- SimHash ----------------
static uint64_t fnv1a(const std::string& s) {
  uint64_t h = 1469598103934665603ULL;
  for (unsigned char c : s) {
    h ^= c;
    h *= 1099511628211ULL;
  }
  return h;
}

static std::vector<std::string> tokenize(const std::string& text) {
  std::vector<std::string> tokens;
  std::vector<std::string> cjk;
  std::string ascii;

  auto flushAscii = [&]() {
    if (!ascii.empty()) {
      tokens.push_back(ascii);
      ascii.clear();
    }
  };
  auto flushCjk = [&]() {
    for (size_t i = 0; i < cjk.size(); ++i) {
      tokens.push_back(cjk[i]);
      if (i + 1 < cjk.size()) tokens.push_back(cjk[i] + cjk[i + 1]);
    }
    cjk.clear();
  };

  for (size_t i = 0; i < text.size();) {
    unsigned char c = (unsigned char)text[i];
    if (c < 0x80) {
      if (std::isalnum(c)) {
        ascii.push_back((char)std::tolower(c));
        ++i;
      } else {
        flushAscii();
        flushCjk();
        ++i;
      }
      continue;
    }
    int len = utf8Len(c);
    if (i + (size_t)len > text.size()) break;
    std::string cp = text.substr(i, (size_t)len);
    flushAscii();
    uint32_t code = decodeUtf8(cp);
    if (code >= 0x4E00 && code <= 0x9FFF) {
      cjk.push_back(cp);
    } else {
      flushCjk();
      tokens.push_back(cp);
    }
    i += (size_t)len;
  }
  flushAscii();
  flushCjk();
  return tokens;
}

static uint64_t simhash(const std::string& text) {
  std::vector<std::string> tokens = tokenize(text);
  if (tokens.empty()) return 0;
  int bits[64] = {0};
  for (const std::string& t : tokens) {
    uint64_t h = fnv1a(t);
    for (int b = 0; b < 64; ++b) bits[b] += ((h >> b) & 1ULL) ? 1 : -1;
  }
  uint64_t out = 0;
  for (int b = 0; b < 64; ++b) {
    if (bits[b] > 0) out |= (1ULL << b);
  }
  return out;
}

static std::string hex64(uint64_t v) {
  char buf[32];
  std::snprintf(buf, sizeof(buf), "%016llx", (unsigned long long)v);
  return std::string(buf);
}

// ---------------- 情绪分析 ----------------
static const std::vector<std::string> kPositive = {
    "治愈", "感谢", "谢谢", "开心", "快乐", "喜欢", "推荐", "划算", "不错", "好评",
    "温暖", "顺利", "加油", "坚持", "进步", "舒服", "方便", "贴心", "惊喜", "满意",
    "好看", "好吃", "实惠", "靠谱", "厉害", "优秀", "值得", "期待", "幸福", "好用",
    "赞", "值了", "真香"};

static const std::vector<std::string> kNegative = {
    "投诉", "垃圾", "坑人", "停了", "停水", "停电", "断网", "没热水", "洗不了", "没人管",
    "太差", "很差", "差评", "生气", "不满", "恶心", "失望", "糟糕", "难吃", "崩溃",
    "无语", "离谱", "敷衍", "拖延", "报修", "抱怨", "骗", "宰客", "异味", "吵闹",
    "拥挤", "闷热", "冷得", "冰凉", "贵了", "太贵", "变贵", "涨价", "不作为", "烦"};

struct EmotionResult {
  std::string sentiment = "neutral";
  double score = 0.0;
  std::vector<std::string> positive;
  std::vector<std::string> negative;
};

static int countOccurrences(const std::string& text, const std::string& word) {
  int n = 0;
  size_t pos = 0;
  while ((pos = text.find(word, pos)) != std::string::npos) {
    ++n;
    pos += word.size();
  }
  return n;
}

static EmotionResult analyzeEmotion(const std::string& raw) {
  EmotionResult result;
  // 「求推荐」是求助语义，先剔除避免被正面词「推荐」误判
  std::string text = raw;
  size_t q = 0;
  while ((q = text.find("求推荐", q)) != std::string::npos) text.erase(q, 9);

  int pos = 0;
  int neg = 0;
  for (const std::string& w : kPositive) {
    int c = countOccurrences(text, w);
    if (c > 0) {
      pos += c;
      result.positive.push_back(w);
    }
  }
  for (const std::string& w : kNegative) {
    int c = countOccurrences(text, w);
    if (c > 0) {
      neg += c;
      result.negative.push_back(w);
    }
  }

  int exclaim = countOccurrences(text, "！") + countOccurrences(text, "!");
  if (exclaim > 0) {
    if (neg > pos) neg += std::min(exclaim, 3);
    else if (pos > neg) pos += std::min(exclaim, 3);
  }

  double rawScore = (double)pos - (double)neg;
  result.score = rawScore / ((double)(pos + neg) + 1.0);
  if (result.score >= 0.2) result.sentiment = "positive";
  else if (result.score <= -0.2) result.sentiment = "negative";
  else result.sentiment = "neutral";
  return result;
}

// ---------------- 话题词抽取 ----------------
static bool isCjkCode(uint32_t code) { return code >= 0x4E00 && code <= 0x9FFF; }

static std::vector<std::string> splitUtf8(const std::string& s) {
  std::vector<std::string> out;
  for (size_t i = 0; i < s.size();) {
    int len = utf8Len((unsigned char)s[i]);
    if (len <= 0 || i + (size_t)len > s.size()) break;
    out.push_back(s.substr(i, (size_t)len));
    i += (size_t)len;
  }
  return out;
}

static const std::set<uint32_t>& stopChars() {
  static const std::set<uint32_t> set = [] {
    const char* raw =
        "的了是在和就都而及与着或一个我你他她它们这那哪什么怎吗呢吧啊呀哦嗯好不也很还又再才只"
        "被把给让对从到向于为以因所但却如若虽且并之其此该每各些多少大小来去说想看要做会能可得"
        "地过太更最第次点件条有没";
    std::set<uint32_t> out;
    for (const std::string& cp : splitUtf8(raw)) out.insert(decodeUtf8(cp));
    return out;
  }();
  return set;
}

static bool hasStopChar(const std::vector<std::string>& cps) {
  const std::set<uint32_t>& stop = stopChars();
  for (const std::string& cp : cps) {
    if (stop.count(decodeUtf8(cp))) return true;
  }
  return false;
}

// 长词只过滤首字：像「晚上十点」这类以功能字收尾的完整词不应被切碎
static bool hasLeadingStopChar(const std::vector<std::string>& cps) {
  return !cps.empty() && stopChars().count(decodeUtf8(cps.front())) > 0;
}

struct KeywordStat {
  int tf = 0;
  int df = 0;
};

// 输入：每行一条动态文本。输出：按 df / tf / 词长综合评分的话题词。
static std::string keywordsJson(const std::string& body, int limit) {
  std::map<std::string, KeywordStat> stats;
  std::istringstream in(body);
  std::string line;

  while (std::getline(in, line)) {
    std::string text = trim(line);
    if (text.empty()) continue;

    std::vector<std::vector<std::string>> runs;
    std::vector<std::string> current;
    std::vector<std::string> ascii;
    std::string buffer;

    for (size_t i = 0; i < text.size();) {
      unsigned char c = (unsigned char)text[i];
      if (c < 0x80) {
        if (std::isalnum(c)) {
          buffer.push_back((char)std::tolower(c));
        } else {
          if (buffer.size() >= 2) ascii.push_back(buffer);
          buffer.clear();
          if (!current.empty()) {
            runs.push_back(current);
            current.clear();
          }
        }
        ++i;
        continue;
      }
      int len = utf8Len(c);
      if (i + (size_t)len > text.size()) break;
      std::string cp = text.substr(i, (size_t)len);
      if (isCjkCode(decodeUtf8(cp))) {
        current.push_back(cp);
      } else if (!current.empty()) {
        runs.push_back(current);
        current.clear();
      }
      i += (size_t)len;
    }
    if (buffer.size() >= 2) ascii.push_back(buffer);
    if (!current.empty()) runs.push_back(current);

    std::set<std::string> lineWords;
    for (const std::vector<std::string>& run : runs) {
      for (size_t n = 2; n <= 4 && n <= run.size(); ++n) {
        for (size_t i = 0; i + n <= run.size(); ++i) {
          std::vector<std::string> grams(run.begin() + i, run.begin() + i + n);
          if (n == 2 ? hasStopChar(grams) : hasLeadingStopChar(grams)) continue;
          std::string word;
          for (const std::string& g : grams) word += g;
          stats[word].tf += 1;
          lineWords.insert(word);
        }
      }
    }
    for (const std::string& w : ascii) {
      stats[w].tf += 1;
      lineWords.insert(w);
    }
    for (const std::string& w : lineWords) stats[w].df += 1;
  }

  struct Candidate {
    std::string word;
    int tf = 0;
    int df = 0;
    double score = 0;
    int cps = 0;
  };

  std::vector<Candidate> candidates;
  for (const auto& entry : stats) {
    if (entry.second.df < 2 || entry.second.tf < 2) continue;
    Candidate c;
    c.word = entry.first;
    c.tf = entry.second.tf;
    c.df = entry.second.df;
    c.cps = charCount(entry.first, 0, entry.first.size());
    // 纯 ASCII 词至少 3 个字符，避免 "ab" 这类噪声
    if ((unsigned char)entry.first[0] < 0x80 && entry.first.size() < 3) continue;
    c.score = entry.second.df * 6.0 + std::log((double)entry.second.tf) * 3.0 + c.cps * 0.8;
    candidates.push_back(c);
  }

  std::sort(candidates.begin(), candidates.end(), [](const Candidate& a, const Candidate& b) {
    if (a.score != b.score) return a.score > b.score;
    return a.cps > b.cps;
  });

  // 同一话题的碎片化变体合并：高分的父串覆盖低分的子串
  std::vector<Candidate> kept;
  for (const Candidate& c : candidates) {
    bool covered = false;
    for (const Candidate& k : kept) {
      bool related = k.word.find(c.word) != std::string::npos || c.word.find(k.word) != std::string::npos;
      if (related && k.df >= c.df) {
        covered = true;
        break;
      }
    }
    if (!covered) kept.push_back(c);
  }

  if ((int)kept.size() > limit) kept.resize((size_t)limit);

  std::ostringstream os;
  os << "[";
  for (size_t i = 0; i < kept.size(); ++i) {
    if (i) os << ",";
    char buf[32];
    std::snprintf(buf, sizeof(buf), "%.2f", kept[i].score);
    os << "{\"word\":\"" << jsonEscape(kept[i].word) << "\",\"tf\":" << kept[i].tf
       << ",\"df\":" << kept[i].df << ",\"score\":" << buf << "}";
  }
  os << "]";
  return os.str();
}

// ---------------- 规则与判定 ----------------
static std::vector<Rule> loadRules(const std::string& path, std::string& error) {
  std::vector<Rule> rules;
  std::ifstream in(path, std::ios::binary);
  if (!in) {
    error = "无法打开规则文件：" + path;
    return rules;
  }
  std::string line;
  int lineNo = 0;
  while (std::getline(in, line)) {
    ++lineNo;
    std::string t = trim(line);
    if (t.empty() || t[0] == '#') continue;
    std::vector<std::string> parts;
    std::stringstream ss(t);
    std::string item;
    while (std::getline(ss, item, '|')) parts.push_back(trim(item));
    if (parts.size() < 4 || parts[0].empty()) {
      error += "第 " + std::to_string(lineNo) + " 行格式不合法；";
      continue;
    }
    Rule r;
    r.word = parts[0];
    r.category = parts[1];
    r.severity = parts[2];
    r.action = parts[3];
    rules.push_back(r);
  }
  return rules;
}

static int actionRank(const std::string& action) {
  if (action == "block") return 3;
  if (action == "review") return 2;
  if (action == "flag") return 1;
  return 0;
}

static int severityWeight(const std::string& severity) {
  if (severity == "high") return 55;
  if (severity == "medium") return 25;
  if (severity == "low") return 10;
  return 10;
}

struct ModerateResult {
  std::string action = "pass";
  int riskScore = 0;
  std::string level = "none";
  std::string simhashHex;
  int textLength = 0;
  std::string hitsJson = "[]";
  std::string reasonsJson = "[]";
};

static ModerateResult moderate(const Engine& engine, const std::string& text) {
  ModerateResult result;
  result.textLength = charCount(text, 0, text.size());
  result.simhashHex = hex64(simhash(text));

  std::vector<Hit> raw;
  engine.search(text, raw);

  std::vector<Hit> hits;
  std::set<std::pair<int, int>> seen;
  for (const Hit& h : raw) {
    if (seen.insert({h.wordIndex, h.startByte}).second) hits.push_back(h);
  }
  std::sort(hits.begin(), hits.end(),
            [](const Hit& a, const Hit& b) { return a.startByte < b.startByte; });

  std::ostringstream hitsOut;
  std::ostringstream reasonsOut;
  hitsOut << "[";
  reasonsOut << "[";

  std::set<int> uniqueWords;
  int topRank = 0;
  int reasonCount = 0;

  for (size_t i = 0; i < hits.size(); ++i) {
    const Hit& h = hits[i];
    const Rule& r = engine.rules[h.wordIndex];
    if (uniqueWords.insert(h.wordIndex).second) {
      result.riskScore += severityWeight(r.severity);
    }
    topRank = std::max(topRank, actionRank(r.action));

    if (i) hitsOut << ",";
    hitsOut << "{\"word\":\"" << jsonEscape(r.word) << "\",\"category\":\"" << jsonEscape(r.category)
            << "\",\"severity\":\"" << jsonEscape(r.severity) << "\",\"action\":\""
            << jsonEscape(r.action) << "\",\"start\":" << charCount(text, 0, (size_t)h.startByte)
            << ",\"length\":" << charCount(text, (size_t)h.startByte, (size_t)h.endByte) << "}";

    if (reasonCount < 5) {
      if (reasonCount) reasonsOut << ",";
      reasonsOut << "\"命中「" << jsonEscape(r.word) << "」（" << jsonEscape(r.category) << "）\"";
      ++reasonCount;
    }
  }
  hitsOut << "]";

  // 隐私信息：手机号 / 身份证号
  for (size_t i = 0; i < text.size();) {
    if (std::isdigit((unsigned char)text[i])) {
      size_t j = i;
      while (j < text.size() && std::isdigit((unsigned char)text[j])) ++j;
      size_t len = j - i;
      if (len == 11 && text[i] == '1') {
        result.riskScore += 25;
        topRank = std::max(topRank, 2);
        if (reasonCount < 5) {
          if (reasonCount) reasonsOut << ",";
          reasonsOut << "\"疑似手机号\"";
          ++reasonCount;
        }
      } else if (len == 18) {
        result.riskScore += 40;
        topRank = std::max(topRank, 2);
        if (reasonCount < 5) {
          if (reasonCount) reasonsOut << ",";
          reasonsOut << "\"疑似身份证号\"";
          ++reasonCount;
        }
      }
      i = j;
    } else {
      i += (size_t)utf8Len((unsigned char)text[i]);
    }
  }

  reasonsOut << "]";
  result.hitsJson = hitsOut.str();
  result.reasonsJson = reasonsOut.str();
  result.riskScore = std::min(100, result.riskScore);

  if (topRank >= 3) result.action = "block";
  else if (topRank == 2) result.action = "review";
  else if (topRank == 1) result.action = "flag";

  if (result.riskScore >= 60) result.level = "high";
  else if (result.riskScore >= 30) result.level = "medium";
  else if (result.riskScore > 0) result.level = "low";
  else result.level = "none";

  return result;
}

// ---------------- HTTP ----------------
static std::shared_ptr<Engine> g_engine;
static std::shared_mutex g_engineMutex;
static std::string g_rulesPath = "rules/rules.txt";

static bool reloadRules(std::string& error) {
  std::vector<Rule> rules = loadRules(g_rulesPath, error);
  auto fresh = std::make_shared<Engine>();
  fresh->build(rules);
  {
    std::unique_lock<std::shared_mutex> lock(g_engineMutex);
    g_engine = fresh;
  }
  return true;
}

struct Request {
  std::string method;
  std::string path;
  std::string body;
};

static bool readRequest(SOCKET client, Request& req) {
  std::string buffer;
  char tmp[8192];
  size_t headerEnd = std::string::npos;

  while (true) {
    int n = recv(client, tmp, sizeof(tmp), 0);
    if (n <= 0) return false;
    buffer.append(tmp, (size_t)n);
    headerEnd = buffer.find("\r\n\r\n");
    if (headerEnd != std::string::npos) break;
    if (buffer.size() > 131072) return false;
  }

  std::string head = buffer.substr(0, headerEnd);
  size_t sp1 = head.find(' ');
  if (sp1 == std::string::npos) return false;
  size_t sp2 = head.find(' ', sp1 + 1);
  req.method = head.substr(0, sp1);
  req.path = sp2 == std::string::npos ? head.substr(sp1 + 1) : head.substr(sp1 + 1, sp2 - sp1 - 1);
  size_t q = req.path.find('?');
  if (q != std::string::npos) req.path = req.path.substr(0, q);

  long long contentLength = 0;
  std::string lower = head;
  std::transform(lower.begin(), lower.end(), lower.begin(),
                 [](unsigned char c) { return (char)std::tolower(c); });
  size_t cl = lower.find("content-length:");
  if (cl != std::string::npos) contentLength = std::atoll(head.c_str() + cl + 15);

  req.body = buffer.substr(headerEnd + 4);
  while ((long long)req.body.size() < contentLength) {
    int n = recv(client, tmp, sizeof(tmp), 0);
    if (n <= 0) break;
    req.body.append(tmp, (size_t)n);
  }
  if ((long long)req.body.size() > contentLength) req.body.resize((size_t)contentLength);
  return true;
}

static void respond(SOCKET client, int code, const std::string& body) {
  const char* reason = "OK";
  if (code == 400) reason = "Bad Request";
  else if (code == 404) reason = "Not Found";
  else if (code == 405) reason = "Method Not Allowed";
  else if (code == 500) reason = "Internal Server Error";

  std::ostringstream os;
  os << "HTTP/1.1 " << code << " " << reason << "\r\n"
     << "Content-Type: application/json; charset=utf-8\r\n"
     << "Content-Length: " << body.size() << "\r\n"
     << "Connection: close\r\n\r\n"
     << body;
  std::string out = os.str();
  send(client, out.data(), (int)out.size(), 0);
}

static void handleClient(SOCKET client) {
  Request req;
  if (!readRequest(client, req)) {
    closesocket(client);
    return;
  }

  if (req.path == "/health") {
    std::shared_lock<std::shared_mutex> lock(g_engineMutex);
    std::ostringstream os;
    os << "{\"status\":\"ok\",\"engine\":\"cpp\",\"rules\":" << g_engine->rules.size()
       << ",\"nodes\":" << g_engine->nodes.size() << "}";
    respond(client, 200, os.str());
  } else if (req.path == "/moderate" && req.method == "POST") {
    std::shared_ptr<Engine> engine;
    {
      std::shared_lock<std::shared_mutex> lock(g_engineMutex);
      engine = g_engine;
    }
    ModerateResult r = moderate(*engine, req.body);
    std::ostringstream os;
    os << "{\"action\":\"" << r.action << "\",\"riskScore\":" << r.riskScore << ",\"level\":\""
       << r.level << "\",\"simhash\":\"" << r.simhashHex << "\",\"textLength\":" << r.textLength
       << ",\"hits\":" << r.hitsJson << ",\"reasons\":" << r.reasonsJson << "}";
    respond(client, 200, os.str());
  } else if (req.path == "/simhash" && req.method == "POST") {
    respond(client, 200, "{\"hash\":\"" + hex64(simhash(req.body)) + "\"}");
  } else if (req.path == "/hotness" && req.method == "POST") {
    std::istringstream in(req.body);
    std::string line;
    std::ostringstream os;
    os << "[";
    bool first = true;
    while (std::getline(in, line)) {
      std::string t = trim(line);
      if (t.empty()) continue;
      double likes = 0, comments = 0, shares = 0, age = 0;
      if (std::sscanf(t.c_str(), "%lf,%lf,%lf,%lf", &likes, &comments, &shares, &age) != 4) continue;
      double engagement = likes + comments * 3.0 + shares * 5.0;
      double score = (engagement + 1.0) / std::pow(age + 2.0, 0.8);
      if (!first) os << ",";
      first = false;
      char buf[64];
      std::snprintf(buf, sizeof(buf), "%.4f", score);
      os << buf;
    }
    os << "]";
    respond(client, 200, os.str());
  } else if (req.path == "/emotion" && req.method == "POST") {
    EmotionResult r = analyzeEmotion(req.body);
    std::ostringstream os;
    os << "{\"sentiment\":\"" << r.sentiment << "\",\"score\":" << r.score << ",\"positive\":[";
    for (size_t i = 0; i < r.positive.size(); ++i) {
      if (i) os << ",";
      os << "\"" << jsonEscape(r.positive[i]) << "\"";
    }
    os << "],\"negative\":[";
    for (size_t i = 0; i < r.negative.size(); ++i) {
      if (i) os << ",";
      os << "\"" << jsonEscape(r.negative[i]) << "\"";
    }
    os << "],\"positiveCount\":" << r.positive.size() << ",\"negativeCount\":" << r.negative.size()
       << "}";
    respond(client, 200, os.str());
  } else if (req.path == "/keywords" && req.method == "POST") {
    respond(client, 200, keywordsJson(req.body, 12));
  } else if (req.path == "/reload" && req.method == "POST") {
    std::string error;
    reloadRules(error);
    std::shared_lock<std::shared_mutex> lock(g_engineMutex);
    std::ostringstream os;
    os << "{\"status\":\"reloaded\",\"rules\":" << g_engine->rules.size() << ",\"warning\":\""
       << jsonEscape(error) << "\"}";
    respond(client, 200, os.str());
  } else {
    respond(client, 404, "{\"error\":\"not found\"}");
  }

  closesocket(client);
}

int main(int argc, char** argv) {
  int port = 7071;
  if (const char* env = std::getenv("CAMPUS_ENGINE_PORT")) port = std::atoi(env);
  if (argc > 1) port = std::atoi(argv[1]);
  if (argc > 2) g_rulesPath = argv[2];

  std::string error;
  reloadRules(error);
  if (!error.empty()) std::fprintf(stderr, "[rules] %s\n", error.c_str());

  WSADATA wsa;
  if (WSAStartup(MAKEWORD(2, 2), &wsa) != 0) {
    std::fprintf(stderr, "[engine] WSAStartup failed\n");
    return 1;
  }

  SOCKET server = socket(AF_INET, SOCK_STREAM, IPPROTO_TCP);
  if (server == INVALID_SOCKET) {
    std::fprintf(stderr, "[engine] socket failed\n");
    return 1;
  }
  BOOL yes = TRUE;
  setsockopt(server, SOL_SOCKET, SO_REUSEADDR, (const char*)&yes, sizeof(yes));

  sockaddr_in addr;
  std::memset(&addr, 0, sizeof(addr));
  addr.sin_family = AF_INET;
  addr.sin_port = htons((u_short)port);
  inet_pton(AF_INET, "127.0.0.1", &addr.sin_addr);

  if (bind(server, (sockaddr*)&addr, sizeof(addr)) == SOCKET_ERROR) {
    std::fprintf(stderr, "[engine] bind 127.0.0.1:%d failed (%d)\n", port, WSAGetLastError());
    return 1;
  }
  if (listen(server, 128) == SOCKET_ERROR) {
    std::fprintf(stderr, "[engine] listen failed\n");
    return 1;
  }

  {
    std::shared_lock<std::shared_mutex> lock(g_engineMutex);
    std::printf("engine listening on 127.0.0.1:%d rules=%d\n", port, (int)g_engine->rules.size());
    std::fflush(stdout);
  }

  while (true) {
    SOCKET client = accept(server, nullptr, nullptr);
    if (client == INVALID_SOCKET) continue;
    std::thread(handleClient, client).detach();
  }
}

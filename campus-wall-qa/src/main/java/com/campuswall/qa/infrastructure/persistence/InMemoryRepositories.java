package com.campuswall.qa.infrastructure.persistence;

import com.campuswall.qa.domain.model.Answer;
import com.campuswall.qa.domain.model.Chunk;
import com.campuswall.qa.domain.model.FaqEntry;
import com.campuswall.qa.domain.model.Feedback;
import com.campuswall.qa.domain.model.KnowledgeEntry;
import com.campuswall.qa.domain.model.Message;
import com.campuswall.qa.domain.model.QaConfig;
import com.campuswall.qa.domain.model.Session;
import com.campuswall.qa.domain.repository.ChunkRepository;
import com.campuswall.qa.domain.repository.FeedbackRepository;
import com.campuswall.qa.domain.repository.KnowledgeRepository;
import com.campuswall.qa.domain.repository.MessageRepository;
import com.campuswall.qa.domain.repository.QaConfigRepository;
import com.campuswall.qa.domain.repository.RuleRepository;
import com.campuswall.qa.domain.repository.SessionRepository;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * 内存版仓储实现（骨架阶段的本地替身，生产环境替换为 PostgreSQL / pgvector 实现）。
 * 对应数据存储 D1 用户与会话表、D2 对话消息表、D3 知识库与向量索引、D4 规则、D5 反馈。
 */
public final class InMemoryRepositories {

    private InMemoryRepositories() {
    }

    /** D1 用户与会话表。 */
    public static class InMemorySessionRepository implements SessionRepository {

        private final Map<String, Session> sessions = new ConcurrentHashMap<>();
        private final Map<String, List<Message>> history = new ConcurrentHashMap<>();

        @Override
        public Optional<Session> findById(String sessionId) {
            return Optional.ofNullable(sessions.get(sessionId));
        }

        @Override
        public Session save(Session session) {
            sessions.put(session.getSessionId(), session);
            return session;
        }

        @Override
        public List<Message> loadHistory(String sessionId, int limit) {
            List<Message> all = history.getOrDefault(sessionId, List.of());
            int from = Math.max(0, all.size() - limit);
            return new ArrayList<>(all.subList(from, all.size()));
        }

        @Override
        public void touch(String sessionId) {
            // TODO 更新 D1 最近活跃时间
        }

        public void append(String sessionId, Message message) {
            history.computeIfAbsent(sessionId, key -> new CopyOnWriteArrayList<>()).add(message);
        }
    }

    /** D2 对话消息表。 */
    public static class InMemoryMessageRepository implements MessageRepository {

        private final Map<String, Message> messages = new ConcurrentHashMap<>();
        private final Map<String, Answer> answers = new ConcurrentHashMap<>();
        /** 提问热度：归一化文本 → 出现次数 / 展示原文。 */
        private final Map<String, Integer> questionCounts = new ConcurrentHashMap<>();
        private final Map<String, String> questionTexts = new ConcurrentHashMap<>();

        @Override
        public Message save(Message message) {
            messages.put(message.getMsgId(), message);
            return message;
        }

        @Override
        public void saveAnswerWithCitations(Answer answer) {
            messages.put(answer.getMsgId(), answer);
            answers.put(answer.getMsgId(), answer);
        }

        @Override
        public Optional<Answer> findByMsgId(String msgId) {
            return Optional.ofNullable(answers.get(msgId));
        }

        @Override
        public List<Answer> listAnswers() {
            return new ArrayList<>(answers.values());
        }

        @Override
        public Message saveQuestion(Message question) {
            messages.put(question.getMsgId(), question);
            String key = normalizeQuestion(question.getContent());
            if (!key.isEmpty()) {
                questionCounts.merge(key, 1, Integer::sum);
                String text = question.getContent() == null ? "" : question.getContent().trim();
                questionTexts.putIfAbsent(key, text);
            }
            return question;
        }

        @Override
        public List<String> listHotQuestions(int limit) {
            List<Map.Entry<String, Integer>> entries = new ArrayList<>(questionCounts.entrySet());
            entries.sort((a, b) -> b.getValue() - a.getValue());
            List<String> hot = new ArrayList<>();
            for (Map.Entry<String, Integer> entry : entries) {
                if (hot.size() >= Math.max(1, limit)) {
                    break;
                }
                hot.add(questionTexts.getOrDefault(entry.getKey(), entry.getKey()));
            }
            return hot;
        }

        /** 热度聚合键：去除空白与常见标点，避免同一问题因标点不同被拆分。 */
        private static String normalizeQuestion(String text) {
            if (text == null) {
                return "";
            }
            return text.replaceAll("[\\s？?。！!，,、~]+", "");
        }
    }

    /** D3 知识库与向量索引。 */
    public static class InMemoryChunkRepository implements ChunkRepository {

        /** 启动时播种的基础语料（校园墙公开内容）。 */
        private final List<Chunk> chunks = new CopyOnWriteArrayList<>();
        /** 管理端维护的文档切片（文档新增 / 编辑 / 下架时整体替换）。 */
        private final List<Chunk> managed = new CopyOnWriteArrayList<>();

        @Override
        public List<Chunk> searchByVector(float[] queryVector, int topK) {
            // TODO 骨架阶段不做向量计算，返回空集触发兜底分支便于联调
            return List.of();
        }

        @Override
        public List<Chunk> searchByKeyword(String rewrittenText, int topK) {
            if (rewrittenText == null || rewrittenText.isBlank()) {
                return List.of();
            }
            List<Chunk> hits = new ArrayList<>();
            java.util.Set<Character> queryChars = new java.util.HashSet<>();
            for (char c : rewrittenText.toCharArray()) {
                if (!Character.isWhitespace(c)) {
                    queryChars.add(c);
                }
            }
            for (Chunk chunk : findAll()) {
                String text = chunk.getText();
                if (text == null || text.isEmpty()) {
                    continue;
                }
                int overlap = 0;
                for (Character c : queryChars) {
                    if (text.indexOf(c) >= 0) {
                        overlap++;
                    }
                }
                if (overlap > 0) {
                    float score = (float) overlap / queryChars.size();
                    chunk.setScore(score);
                    hits.add(chunk);
                }
            }
            hits.sort((a, b) -> Float.compare(value(b), value(a)));
            return hits.size() > topK ? new ArrayList<>(hits.subList(0, topK)) : hits;
        }

        private float value(Chunk c) {
            return c.getScore() == null ? 0f : c.getScore();
        }

        @Override
        public void saveAll(List<Chunk> chunks) {
            this.chunks.addAll(chunks);
        }

        @Override
        public void replaceManaged(List<Chunk> chunks) {
            managed.clear();
            if (chunks != null) {
                managed.addAll(chunks);
            }
        }

        @Override
        public List<Chunk> findAll() {
            List<Chunk> all = new ArrayList<>(chunks);
            all.addAll(managed);
            return all;
        }

        @Override
        public long countByIndexVersion(String indexVersion) {
            return findAll().stream()
                    .filter(chunk -> indexVersion != null && indexVersion.equals(chunk.getDocId()))
                    .count();
        }
    }

    /** D5 反馈与未解决问答。 */
    public static class InMemoryFeedbackRepository implements FeedbackRepository {

        private final Map<String, Feedback> feedbacks = new ConcurrentHashMap<>();
        private final Map<String, String> unsolved = new LinkedHashMap<>();

        @Override
        public void save(Feedback feedback) {
            feedbacks.put(feedback.getFeedbackId(), feedback);
        }

        @Override
        public void saveUnsolved(String msgId, String question, String reason) {
            unsolved.put(msgId, question + " | " + reason);
        }

        @Override
        public List<Feedback> listUnsolved(int page, int size) {
            return new ArrayList<>(feedbacks.values());
        }

        @Override
        public boolean updateUnsolvedStatus(String feedbackId, String status) {
            return unsolved.remove(feedbackId) != null;
        }
    }

    /** D4 审核与敏感词规则。 */
    public static class InMemoryRuleRepository implements RuleRepository {

        private final List<SensitiveRule> rules = new CopyOnWriteArrayList<>();

        @Override
        public List<String> matchSensitiveWords(String text) {
            return rules.stream()
                    .filter(SensitiveRule::enabled)
                    .map(SensitiveRule::word)
                    .filter(word -> text != null && text.contains(word))
                    .toList();
        }

        @Override
        public int hotUpdate(List<SensitiveRule> rules) {
            this.rules.clear();
            this.rules.addAll(rules);
            return rules.size();
        }

        @Override
        public List<SensitiveRule> list() {
            return List.copyOf(rules);
        }

        @Override
        public SensitiveRule save(SensitiveRule rule) {
            String key = rule.ruleId() == null || rule.ruleId().isBlank() ? rule.word() : rule.ruleId();
            SensitiveRule saved = new SensitiveRule(key, rule.word(), rule.category(), rule.action(),
                    rule.severity(), rule.enabled());
            rules.removeIf(existing -> existing.ruleId().equals(key));
            rules.add(saved);
            return saved;
        }

        @Override
        public boolean remove(String ruleId) {
            return rules.removeIf(existing -> existing.ruleId().equals(ruleId));
        }
    }

    /** D3 知识库管理视图（FAQ + 文档）的内存实现，供测试与联调使用。 */
    public static class InMemoryKnowledgeRepository implements KnowledgeRepository {

        private final Map<String, FaqEntry> faqs = new LinkedHashMap<>();
        private final Map<String, KnowledgeEntry> docs = new LinkedHashMap<>();
        private int seq = 0;

        @Override
        public List<FaqEntry> listFaqs() {
            return new ArrayList<>(faqs.values());
        }

        @Override
        public synchronized FaqEntry saveFaq(FaqEntry entry) {
            String id = entry.faqId() == null || entry.faqId().isBlank() ? "faq-" + (++seq) : entry.faqId();
            FaqEntry saved = new FaqEntry(id, entry.question(), entry.answer(), entry.category(),
                    entry.effectiveAt(), entry.enabled());
            faqs.put(id, saved);
            return saved;
        }

        @Override
        public boolean removeFaq(String faqId) {
            return faqs.remove(faqId) != null;
        }

        @Override
        public List<KnowledgeEntry> listDocs() {
            return new ArrayList<>(docs.values());
        }

        @Override
        public synchronized KnowledgeEntry saveDoc(KnowledgeEntry entry) {
            String id = entry.docId() == null || entry.docId().isBlank() ? "doc-" + (++seq) : entry.docId();
            KnowledgeEntry saved = new KnowledgeEntry(id, entry.title(), entry.category(), entry.sourceType(),
                    entry.fileName(), entry.sourceUrl(), entry.content(), entry.effectiveAt(), entry.enabled());
            docs.put(id, saved);
            return saved;
        }

        @Override
        public boolean removeDoc(String docId) {
            return docs.remove(docId) != null;
        }
    }

    /** 问答配置的内存实现（配置文件缺失或测试场景使用）。 */
    public static class InMemoryQaConfigRepository implements QaConfigRepository {

        private volatile QaConfig config = QaConfig.defaults();

        @Override
        public QaConfig load() {
            return config;
        }

        @Override
        public QaConfig save(QaConfig config) {
            this.config = (config == null ? QaConfig.defaults() : config).normalized();
            return this.config;
        }
    }
}

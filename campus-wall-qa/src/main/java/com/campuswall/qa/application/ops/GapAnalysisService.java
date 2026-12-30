package com.campuswall.qa.application.ops;

import com.campuswall.qa.common.TextSimilarity;
import com.campuswall.qa.domain.model.Answer;
import com.campuswall.qa.domain.model.AuditStatus;
import com.campuswall.qa.domain.model.KnowledgeGap;
import com.campuswall.qa.domain.model.NegativeFeedback;
import com.campuswall.qa.domain.repository.FeedbackRepository;
import com.campuswall.qa.domain.repository.MessageRepository;

import java.time.Duration;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 知识缺口分析（B1 缺口看板）。
 * <p>信号来源：兜底回答（0.6）、低置信（0.5）、转人工复核（0.4）、用户负反馈（0.7）；
 * 审核拦截（REJECT）不计入缺口。信号按归一化 bigram 相似度聚类（阈值 0.72），
 * 少于 3 条的簇不展示，结果缓存 5 分钟，避免每次打开看板都重算。</p>
 * <p>缺口不落盘：直接基于既有仓储实时计算，避免与问答主链路产生一致性负担。</p>
 */
public class GapAnalysisService {

    /** 聚类相似度阈值：低于该值视为不同问题。 */
    private static final double SIMILARITY_THRESHOLD = 0.72;
    /** 少于该条数的簇不展示（隐私与统计意义）。 */
    private static final int MIN_CLUSTER_SIZE = 3;
    /** 单次分析最多读取的信号条数。 */
    private static final int SIGNAL_LIMIT = 500;
    /** 看板返回条数上限。 */
    private static final int MAX_LIMIT = 100;
    /** 分析结果缓存时长：5 分钟。 */
    private static final long CACHE_TTL_MILLIS = 5 * 60 * 1000L;
    /** 信号权重：兜底回答。 */
    private static final double WEIGHT_FALLBACK = 0.6;
    /** 信号权重：低置信回答。 */
    private static final double WEIGHT_LOW_CONFIDENCE = 0.5;
    /** 信号权重：转人工复核。 */
    private static final double WEIGHT_REVIEW = 0.4;
    /** 信号权重：用户负反馈。 */
    private static final double WEIGHT_NEGATIVE = 0.7;
    /** 低置信阈值：低于该值视为回答不可靠。 */
    private static final float LOW_CONFIDENCE = 0.45f;
    /** 时间衰减半衰期（天）。 */
    private static final double DECAY_DAYS = 7.0;
    /** 最近出现时间的展示格式。 */
    private static final DateTimeFormatter LAST_SEEN_FORMAT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm");
    /** 分类建议关键词表（顺序即优先级）。 */
    private static final Map<String, List<String>> CATEGORY_HINTS = new LinkedHashMap<>();

    static {
        CATEGORY_HINTS.put("图书馆", List.of("图书馆", "借书", "还书", "自习", "阅览", "馆藏", "开馆", "闭馆"));
        CATEGORY_HINTS.put("教务", List.of("选课", "课表", "考试", "成绩", "学分", "教务", "请假", "转专业", "重修"));
        CATEGORY_HINTS.put("奖助", List.of("奖学金", "助学金", "贷款", "补助", "资助", "勤工"));
        CATEGORY_HINTS.put("校园墙规则", List.of("校园墙", "匿名", "发帖", "投稿", "举报", "审核"));
        CATEGORY_HINTS.put("后勤", List.of("宿舍", "食堂", "浴室", "热水", "校车", "停电", "维修", "网络", "快递", "校园卡"));
    }

    private MessageRepository messageRepository;
    private FeedbackRepository feedbackRepository;
    /** 分析结果缓存：时间窗（天）→ 结果快照。 */
    private final Map<Integer, CachedGaps> cache = new ConcurrentHashMap<>();

    /**
     * 缺口簇列表（按排序分降序）。
     *
     * @param days  统计窗口（天），非法值按 7 天，最大 30 天
     * @param limit 返回条数，非法值按 20 条，最大 100 条
     */
    public List<KnowledgeGap> listGaps(int days, int limit) {
        int window = days <= 0 ? 7 : Math.min(days, 30);
        int max = limit <= 0 ? 20 : Math.min(limit, MAX_LIMIT);
        long now = System.currentTimeMillis();
        CachedGaps cached = cache.get(window);
        List<KnowledgeGap> all;
        if (cached != null && now - cached.atMillis() < CACHE_TTL_MILLIS) {
            all = cached.gaps();
        } else {
            all = compute(window);
            cache.put(window, new CachedGaps(all, now));
        }
        return all.size() <= max ? all : new ArrayList<>(all.subList(0, max));
    }

    /** 缺口簇总数（不受展示条数限制）。 */
    public int countGaps(int days) {
        return listGaps(days, MAX_LIMIT).size();
    }

    /** 失效缓存：负反馈或知识库变更后立即重算。 */
    public void invalidate() {
        cache.clear();
    }

    /** 按问法关键词给出建议分类（供缺口一键生成 FAQ 预填）。 */
    public static String suggestCategory(String question) {
        String text = TextSimilarity.normalize(question);
        for (Map.Entry<String, List<String>> entry : CATEGORY_HINTS.entrySet()) {
            for (String keyword : entry.getValue()) {
                if (text.contains(keyword)) {
                    return entry.getKey();
                }
            }
        }
        return "其他";
    }

    // ---------------------------------------------------------------- 计算

    /** 按时间窗重算缺口簇：收集信号 → 聚类 → 过滤 → 排序。 */
    private List<KnowledgeGap> compute(int windowDays) {
        LocalDateTime now = LocalDateTime.now();
        LocalDateTime from = now.minusDays(windowDays);
        List<Signal> signals = collectSignals(from);
        List<Cluster> ranked = new ArrayList<>();
        int maxCount = 1;
        for (Cluster cluster : cluster(signals)) {
            if (cluster.count >= MIN_CLUSTER_SIZE) {
                ranked.add(cluster);
                maxCount = Math.max(maxCount, cluster.count);
            }
        }
        int maxFreq = maxCount;
        ranked.sort((a, b) -> {
            int byScore = Double.compare(scoreOf(b, maxFreq, now), scoreOf(a, maxFreq, now));
            if (byScore != 0) {
                return byScore;
            }
            int byCount = Integer.compare(b.count, a.count);
            return byCount != 0 ? byCount : Double.compare(b.strength, a.strength);
        });
        List<KnowledgeGap> gaps = new ArrayList<>();
        for (Cluster cluster : ranked) {
            gaps.add(toGap(cluster, scoreOf(cluster, maxFreq, now)));
        }
        return List.copyOf(gaps);
    }

    /** 排序分：0.6×频次归一 + 0.3×负反馈率 + 0.1×时间衰减。 */
    private double scoreOf(Cluster cluster, int maxCount, LocalDateTime now) {
        double freqNorm = (double) cluster.count / Math.max(1, maxCount);
        double negativeRate = cluster.count == 0 ? 0.0 : (double) cluster.negativeCount / cluster.count;
        double recency = 1.0;
        if (cluster.lastSeen != null) {
            double days = Math.max(0.0, Duration.between(cluster.lastSeen, now).toMinutes() / 1440.0);
            recency = Math.exp(-days / DECAY_DAYS);
        }
        double score = 0.6 * freqNorm + 0.3 * negativeRate + 0.1 * recency;
        return Math.round(score * 1000.0) / 1000.0;
    }

    /** 收集信号：同一 msgId 的多种信号合并计一条，避免重复放大。 */
    private List<Signal> collectSignals(LocalDateTime from) {
        Map<String, Signal> merged = new LinkedHashMap<>();
        if (messageRepository != null) {
            for (Answer answer : messageRepository.listAnswers()) {
                if (answer.getAuditStatus() == AuditStatus.REJECT) {
                    continue;
                }
                if (answer.getCreatedAt() != null && answer.getCreatedAt().isBefore(from)) {
                    continue;
                }
                double weight = weightOf(answer);
                if (weight <= 0) {
                    continue;
                }
                String question = messageRepository.findQuestionByAnswer(answer.getMsgId()).orElse("");
                if (question.isBlank()) {
                    continue;
                }
                String key = "answer:" + answer.getMsgId();
                Signal signal = merged.computeIfAbsent(key,
                        ignored -> new Signal(question, answer.getCreatedAt()));
                signal.add(weight, false, answer.getCreatedAt());
            }
        }
        if (feedbackRepository != null) {
            for (NegativeFeedback item : feedbackRepository.pendingNegatives()) {
                LocalDateTime at = item.createdAtTime();
                if (at != null && at.isBefore(from)) {
                    continue;
                }
                String key = item.msgId() == null || item.msgId().isBlank()
                        ? "negative:" + item.feedbackId() : "answer:" + item.msgId();
                Signal signal = merged.get(key);
                if (signal == null) {
                    if (item.question() == null || item.question().isBlank()) {
                        continue;
                    }
                    signal = new Signal(item.question(), at);
                    merged.put(key, signal);
                }
                signal.add(WEIGHT_NEGATIVE, true, at);
            }
        }
        List<Signal> signals = new ArrayList<>(merged.values());
        return signals.size() > SIGNAL_LIMIT ? new ArrayList<>(signals.subList(0, SIGNAL_LIMIT)) : signals;
    }

    /** 单个回答的信号权重：兜底 / 低置信 / 转人工可叠加，最高按 1 计。 */
    private double weightOf(Answer answer) {
        double weight = 0.0;
        if (Boolean.TRUE.equals(answer.getIsFallback())) {
            weight += WEIGHT_FALLBACK;
        }
        Float confidence = answer.getConfidence();
        if (confidence != null && confidence < LOW_CONFIDENCE) {
            weight += WEIGHT_LOW_CONFIDENCE;
        }
        if (answer.getAuditStatus() == AuditStatus.REVIEW) {
            weight += WEIGHT_REVIEW;
        }
        return Math.min(weight, 1.0);
    }

    /** 贪心聚类：与已有簇锚点相似度达阈值即并入，否则新建簇。 */
    private List<Cluster> cluster(List<Signal> signals) {
        List<Cluster> clusters = new ArrayList<>();
        for (Signal signal : signals) {
            String normalized = TextSimilarity.normalize(signal.question);
            if (normalized.isEmpty()) {
                continue;
            }
            Cluster target = null;
            for (Cluster cluster : clusters) {
                if (TextSimilarity.similarity(cluster.anchor, normalized) >= SIMILARITY_THRESHOLD) {
                    target = cluster;
                    break;
                }
            }
            if (target == null) {
                target = new Cluster(normalized);
                clusters.add(target);
            }
            target.add(signal);
        }
        return clusters;
    }

    /** 簇 → 缺口视图（展示字段与已算好的排序分）。 */
    private KnowledgeGap toGap(Cluster cluster, double score) {
        String question = cluster.representative();
        return new KnowledgeGap("gap-" + Integer.toUnsignedString(TextSimilarity.normalize(question).hashCode(), 36),
                question, cluster.count, cluster.negativeCount,
                cluster.lastSeen == null ? "" : cluster.lastSeen.format(LAST_SEEN_FORMAT),
                List.copyOf(cluster.samples), suggestCategory(question), score);
    }

    public void setMessageRepository(MessageRepository messageRepository) {
        this.messageRepository = messageRepository;
    }

    public void setFeedbackRepository(FeedbackRepository feedbackRepository) {
        this.feedbackRepository = feedbackRepository;
    }

    // ---------------------------------------------------------------- 内部结构

    /** 缺口信号：一条提问对应的聚合权重。 */
    private static final class Signal {

        private final String question;
        private double weight;
        private boolean negative;
        private LocalDateTime lastSeen;

        private Signal(String question, LocalDateTime lastSeen) {
            this.question = question;
            this.lastSeen = lastSeen;
        }

        private void add(double extra, boolean disliked, LocalDateTime at) {
            this.weight = Math.min(1.0, this.weight + extra);
            this.negative = this.negative || disliked;
            if (at != null && (this.lastSeen == null || at.isAfter(this.lastSeen))) {
                this.lastSeen = at;
            }
        }
    }

    /** 缺口簇：保留归一化频次、示例与最近出现时间。 */
    private static final class Cluster {

        private final String anchor;
        private final Map<String, Integer> normalizedCounts = new LinkedHashMap<>();
        private final Map<String, String> rawByNormalized = new LinkedHashMap<>();
        private final List<String> samples = new ArrayList<>();
        private int count;
        private int negativeCount;
        private double strength;
        private LocalDateTime lastSeen;

        private Cluster(String anchor) {
            this.anchor = anchor;
        }

        private void add(Signal signal) {
            count++;
            strength += signal.weight;
            if (signal.negative) {
                negativeCount++;
            }
            if (signal.lastSeen != null && (lastSeen == null || signal.lastSeen.isAfter(lastSeen))) {
                lastSeen = signal.lastSeen;
            }
            String normalized = TextSimilarity.normalize(signal.question);
            normalizedCounts.merge(normalized, 1, Integer::sum);
            rawByNormalized.putIfAbsent(normalized, signal.question);
            String sample = sampleOf(signal.question);
            if (samples.size() < 3 && !samples.contains(sample)) {
                samples.add(sample);
            }
        }

        /** 代表问法：簇内出现频次最高且长度最短的问题。 */
        private String representative() {
            String best = anchor;
            int bestCount = -1;
            for (Map.Entry<String, Integer> entry : normalizedCounts.entrySet()) {
                int value = entry.getValue();
                if (value > bestCount || (value == bestCount && entry.getKey().length() < best.length())) {
                    best = entry.getKey();
                    bestCount = value;
                }
            }
            return rawByNormalized.getOrDefault(best, anchor);
        }

        /** 示例问法：单行化并截断，避免看板出现超长文本。 */
        private static String sampleOf(String question) {
            String value = question == null ? "" : question.replace('\n', ' ').replace('\r', ' ').trim();
            return value.length() <= 40 ? value : value.substring(0, 40) + "…";
        }
    }

    /** 分析结果缓存快照。 */
    private record CachedGaps(List<KnowledgeGap> gaps, long atMillis) {
    }
}

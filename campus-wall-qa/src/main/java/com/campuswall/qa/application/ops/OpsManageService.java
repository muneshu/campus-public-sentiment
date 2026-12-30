package com.campuswall.qa.application.ops;

import com.campuswall.qa.domain.model.Answer;
import com.campuswall.qa.domain.model.AuditStatus;
import com.campuswall.qa.domain.model.Feedback;
import com.campuswall.qa.domain.model.HotQuestion;
import com.campuswall.qa.domain.model.KnowledgeGap;
import com.campuswall.qa.domain.model.NegativeFeedback;
import com.campuswall.qa.domain.model.OperationLog;
import com.campuswall.qa.domain.model.ReviewItem;
import com.campuswall.qa.domain.repository.FeedbackRepository;
import com.campuswall.qa.domain.repository.MessageRepository;
import com.campuswall.qa.domain.repository.OperationLogRepository;
import com.campuswall.qa.domain.repository.ReviewRepository;
import com.campuswall.qa.domain.repository.RuleRepository;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * 运营管理模块（SC 模块 2.4 / HIPO IPO-2.4）。
 * 职责：规则维护、未解决问答处理、运营统计，并写审计日志（F19 → D6）。
 */
public class OpsManageService {

    private RuleRepository ruleRepository;
    private FeedbackRepository feedbackRepository;
    private MessageRepository messageRepository;
    private OperationLogRepository operationLogRepository;
    private ReviewRepository reviewRepository;
    private GapAnalysisService gapAnalysisService;

    /** UC-06：敏感词与拦截动作热更新，返回生效条数。 */
    public int hotUpdateRules(List<RuleRepository.SensitiveRule> rules) {
        int affected = ruleRepository.hotUpdate(rules);
        recordOperation("RULE_HOT_UPDATE", "敏感词库全量热更新", "生效 " + affected + " 条");
        return affected;
    }

    /** UC-06：违禁词库全量列表（管理端可视化维护使用）。 */
    public List<RuleRepository.SensitiveRule> listRules() {
        return ruleRepository == null ? List.of() : ruleRepository.list();
    }

    /** UC-06：新增或更新词条（按旧词条定位，词条内容变更即重命名）。 */
    public RuleRepository.SensitiveRule saveRule(RuleRepository.SensitiveRule rule) {
        if (ruleRepository == null) {
            throw new IllegalStateException("规则仓储未装配");
        }
        return ruleRepository.save(rule);
    }

    /** UC-06：删除词条。 */
    public boolean removeRule(String ruleId) {
        return ruleRepository != null && ruleRepository.remove(ruleId);
    }

    /** UC-06：待发布词条的命中预览，返回命中的词条内容。 */
    public List<String> matchWords(String text) {
        return ruleRepository == null ? List.of() : ruleRepository.matchSensitiveWords(text);
    }

    /** UC-05：未解决问答分页查询。 */
    public List<Feedback> listUnsolved(int page, int size) {
        return feedbackRepository.listUnsolved(page, size);
    }

    /** UC-05：补充知识或标记忽略后更新状态。 */
    public boolean handleUnsolved(String feedbackId, String status) {
        return feedbackRepository.updateUnsolvedStatus(feedbackId, status);
    }

    /** 热门问题：按 D2 提问原文的累计次数降序取 Top N。 */
    public List<String> hotQuestions(int limit) {
        if (messageRepository == null) {
            return List.of();
        }
        return messageRepository.listHotQuestions(limit);
    }

    /** 热门问题排行榜：问题 + 提问次数，供问答控制台与运营统计展示。 */
    public List<HotQuestion> hotRanking(int limit) {
        if (messageRepository == null) {
            return List.of();
        }
        return messageRepository.listHotQuestionRanking(limit);
    }

    /** 追加一条管理操作日志（未装配日志仓储时静默跳过）。 */
    public void recordOperation(String action, String target, String result) {
        if (operationLogRepository != null) {
            operationLogRepository.append(OperationLog.admin(action, target, result));
        }
    }

    /** 日志分页查询：按时间倒序，支持类型与关键词过滤。 */
    public List<OperationLog> listLogs(int page, int size, String category, String keyword) {
        if (operationLogRepository == null) {
            return List.of();
        }
        return operationLogRepository.list(page, size, category, keyword);
    }

    /** 日志总数：用于管理页分页展示。 */
    public int countLogs(String category, String keyword) {
        return operationLogRepository == null ? 0 : operationLogRepository.count(category, keyword);
    }

    /** 内容审核：复核队列分页查询。 */
    public List<ReviewItem> listReviews(int page, int size, String status, String keyword) {
        return reviewRepository == null ? List.of() : reviewRepository.list(page, size, status, keyword);
    }

    /** 内容审核：满足筛选条件的复核条目总数。 */
    public int countReviews(String status, String keyword) {
        return reviewRepository == null ? 0 : reviewRepository.count(status, keyword);
    }

    /** 内容审核：按 reviewId 定位复核条目。 */
    public Optional<ReviewItem> findReview(String reviewId) {
        return reviewRepository == null ? Optional.empty() : reviewRepository.find(reviewId);
    }

    /** 内容审核：更新复核处置状态。 */
    public boolean updateReviewStatus(String reviewId, String status, String note) {
        return reviewRepository != null && reviewRepository.updateStatus(reviewId, status, note);
    }

    /** 知识缺口：按时间窗取缺口簇（未装配分析服务时返回空列表）。 */
    public List<KnowledgeGap> listGaps(int days, int limit) {
        return gapAnalysisService == null ? List.of() : gapAnalysisService.listGaps(days, limit);
    }

    /** 知识缺口：缺口簇总数。 */
    public int countGaps(int days) {
        return gapAnalysisService == null ? 0 : gapAnalysisService.countGaps(days);
    }

    /** 负反馈：分页列表。 */
    public List<NegativeFeedback> listNegative(int page, int size) {
        return feedbackRepository == null ? List.of() : feedbackRepository.listNegative(page, size);
    }

    /** 负反馈：总数。 */
    public int countNegative() {
        return feedbackRepository == null ? 0 : feedbackRepository.countNegative();
    }

    /** 负反馈：按反馈标识查询。 */
    public Optional<NegativeFeedback> findNegative(String feedbackId) {
        return feedbackRepository == null ? Optional.empty() : feedbackRepository.findNegative(feedbackId);
    }

    /** 负反馈：处置状态更新（FIXED 已修正 / IGNORED 已关闭）。 */
    public boolean updateNegativeStatus(String feedbackId, String status) {
        return feedbackRepository != null && feedbackRepository.updateNegativeStatus(feedbackId, status);
    }

    /** C3 埋点：推荐追问被点击后直接提问（用于统计点击率）。 */
    public void recordFollowUpClick(String question, String userId) {
        if (operationLogRepository == null) {
            return;
        }
        operationLogRepository.append(OperationLog.qa(question,
                "点击推荐追问并直接提问", userId, "FOLLOWUP_CLICK", 0));
    }

    /**
     * 运营统计：提问量、兜底率、审核拦截率、平均时延。
     * <p>数据源 D2 对话消息表：以已落库回答为统计口径；
     * 拦截回答计入拦截率，不重复计入知识不足兜底率（BR-03 / BR-04）。</p>
     */
    public Map<String, Object> statistics() {
        List<Answer> answers = messageRepository == null ? List.of() : messageRepository.listAnswers();
        int total = answers.size();
        int fallback = 0;
        int blocked = 0;
        long latencySum = 0L;
        int latencySamples = 0;
        for (Answer answer : answers) {
            boolean isBlocked = answer.getAuditStatus() == AuditStatus.REJECT;
            if (isBlocked) {
                blocked++;
            } else if (Boolean.TRUE.equals(answer.getIsFallback())) {
                fallback++;
            }
            Integer latency = answer.getLatencyMs();
            if (latency != null) {
                latencySum += latency;
                latencySamples++;
            }
        }
        Map<String, Object> report = new LinkedHashMap<>();
        report.put("askCount", total);
        report.put("fallbackRate", rate(fallback, total));
        report.put("blockRate", rate(blocked, total));
        report.put("avgLatencyMs", latencySamples == 0 ? 0 : (int) (latencySum / latencySamples));
        report.put("hotRanking", hotRankingView());
        return report;
    }

    /** 热榜视图：排名 / 问题 / 次数，直接可序列化为 JSON。 */
    private List<Map<String, Object>> hotRankingView() {
        List<Map<String, Object>> items = new ArrayList<>();
        int rank = 1;
        for (HotQuestion item : hotRanking(10)) {
            Map<String, Object> view = new LinkedHashMap<>();
            view.put("rank", rank++);
            view.put("question", item.question());
            view.put("count", item.count());
            items.add(view);
        }
        return items;
    }

    /** 占比计算，保留四位小数；分母为 0 时返回 0.0。 */
    private double rate(int part, int total) {
        if (total == 0) {
            return 0.0;
        }
        return Math.round(part * 10000.0 / total) / 10000.0;
    }

    public void setMessageRepository(MessageRepository messageRepository) {
        this.messageRepository = messageRepository;
    }

    public void setRuleRepository(RuleRepository ruleRepository) {
        this.ruleRepository = ruleRepository;
    }

    public void setFeedbackRepository(FeedbackRepository feedbackRepository) {
        this.feedbackRepository = feedbackRepository;
    }

    public void setOperationLogRepository(OperationLogRepository operationLogRepository) {
        this.operationLogRepository = operationLogRepository;
    }

    public void setReviewRepository(ReviewRepository reviewRepository) {
        this.reviewRepository = reviewRepository;
    }

    /** 注入知识缺口分析服务（缺口看板）。 */
    public void setGapAnalysisService(GapAnalysisService gapAnalysisService) {
        this.gapAnalysisService = gapAnalysisService;
    }
}

package com.campuswall.qa.application.qa;

import com.campuswall.qa.common.TextSimilarity;
import com.campuswall.qa.domain.model.Answer;
import com.campuswall.qa.domain.model.AuditStatus;
import com.campuswall.qa.domain.model.FaqEntry;
import com.campuswall.qa.domain.model.HotQuestion;
import com.campuswall.qa.domain.repository.KnowledgeRepository;
import com.campuswall.qa.domain.repository.MessageRepository;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * 推荐追问（C3）。
 * <p>来源：与当前问题字面相似的 FAQ 问法（最多 2 条，相似度 ≥ 0.3）+ 热榜 Top 1；
 * 去重并排除当前问题，最多 3 条。仅对审核通过且非兜底的回答推荐，拦截与兜底不推荐。</p>
 */
public class FollowUpService {

    /** 追问与当前问题的最低相似度。 */
    private static final double SIMILARITY_THRESHOLD = 0.3;
    /** 单次推荐的条数上限。 */
    private static final int MAX_SUGGESTIONS = 3;
    /** FAQ 来源最多取几条。 */
    private static final int FAQ_LIMIT = 2;

    private KnowledgeRepository knowledgeRepository;
    private MessageRepository messageRepository;

    /**
     * 生成推荐追问。
     *
     * @param question 当前提问原文
     * @param answer   当前回答（用于判断是否推荐）
     * @return 推荐问法列表，最多 3 条；不满足推荐条件时返回空列表
     */
    public List<String> suggest(String question, Answer answer) {
        if (answer == null || Boolean.TRUE.equals(answer.getIsFallback())
                || answer.getAuditStatus() != AuditStatus.PASS) {
            return List.of();
        }
        String base = question == null ? "" : question;
        String baseKey = TextSimilarity.normalize(base);
        Set<String> picked = new LinkedHashSet<>();
        List<Candidate> candidates = new ArrayList<>();
        if (knowledgeRepository != null) {
            for (FaqEntry entry : knowledgeRepository.listFaqs()) {
                if (!entry.activeOn(LocalDate.now())) {
                    continue;
                }
                for (String title : entry.questions()) {
                    if (TextSimilarity.normalize(title).equals(baseKey)) {
                        continue;
                    }
                    double score = TextSimilarity.similarity(base, title);
                    if (score >= SIMILARITY_THRESHOLD) {
                        candidates.add(new Candidate(title, score));
                    }
                }
            }
        }
        candidates.sort((a, b) -> Double.compare(b.score, a.score));
        for (Candidate candidate : candidates) {
            if (picked.size() >= FAQ_LIMIT) {
                break;
            }
            picked.add(candidate.text);
        }
        if (messageRepository != null && picked.size() < MAX_SUGGESTIONS) {
            for (HotQuestion hot : messageRepository.listHotQuestionRanking(10)) {
                if (picked.size() >= MAX_SUGGESTIONS) {
                    break;
                }
                String text = hot.question();
                if (text == null || text.isBlank() || TextSimilarity.normalize(text).equals(baseKey)) {
                    continue;
                }
                picked.add(text);
            }
        }
        List<String> result = new ArrayList<>();
        for (String text : picked) {
            if (result.size() >= MAX_SUGGESTIONS) {
                break;
            }
            result.add(text);
        }
        return result;
    }

    public void setKnowledgeRepository(KnowledgeRepository knowledgeRepository) {
        this.knowledgeRepository = knowledgeRepository;
    }

    public void setMessageRepository(MessageRepository messageRepository) {
        this.messageRepository = messageRepository;
    }

    /** 候选追问（问法 + 相似度）。 */
    private static final class Candidate {

        private final String text;
        private final double score;

        private Candidate(String text, double score) {
            this.text = text;
            this.score = score;
        }
    }
}

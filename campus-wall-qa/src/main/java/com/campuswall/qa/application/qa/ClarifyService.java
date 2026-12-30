package com.campuswall.qa.application.qa;

import com.campuswall.qa.common.TextSimilarity;
import com.campuswall.qa.domain.model.Chunk;
import com.campuswall.qa.domain.model.Clarify;
import com.campuswall.qa.domain.model.ClarifyOption;
import com.campuswall.qa.domain.model.FaqEntry;
import com.campuswall.qa.domain.model.HotQuestion;
import com.campuswall.qa.domain.repository.KnowledgeRepository;
import com.campuswall.qa.domain.repository.MessageRepository;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;

/**
 * 澄清追问（C2）。
 *
 * <p>触发条件（满足任一且存在可用候选）：</p>
 * <ul>
 *   <li>检索最高分低于阈值且前两名候选分差 &lt; 0.1（知识区分度不足）；</li>
 *   <li>问题少于 4 个字且未命中 FAQ（如只说了「食堂」）。</li>
 * </ul>
 *
 * <p>候选来自生效中的 FAQ 问法与热榜问题，按字面相似度排序，去重后最多 4 条；
 * 用户点击候选即以该问法重新提问，不消耗回答次数。</p>
 */
public class ClarifyService {

    /** 兜底回答改写为澄清引导语时使用的文案。 */
    public static final String GUIDANCE = "我不太确定你想问的是哪一个，可以从下面选择，或补充地点、时间等信息后再问我。";
    /** 候选条数上限。 */
    private static final int MAX_OPTIONS = 4;
    /** 少于该字数视为问题过短。 */
    private static final int MIN_QUESTION_LENGTH = 4;
    /** 检索最高分低于该值视为匹配偏弱。 */
    private static final float LOW_TOP_SCORE = 0.45f;
    /** 前两名候选分差小于该值视为区分度不足。 */
    private static final float SCORE_GAP = 0.1f;
    /** 候选与当前问法的最低相似度。 */
    private static final double OPTION_MIN_SIMILARITY = 0.12;

    private KnowledgeRepository knowledgeRepository;
    private MessageRepository messageRepository;

    /**
     * 计算澄清候选。
     *
     * @param question   用户提问原文
     * @param candidates 本次检索候选（可为空）
     * @param faqHit     是否已命中 FAQ 标准答案（命中则不澄清）
     * @return 澄清对象；无需澄清或没有候选时返回 {@code null}
     */
    public Clarify suggest(String question, List<Chunk> candidates, boolean faqHit) {
        if (faqHit) {
            return null;
        }
        String text = question == null ? "" : question.trim();
        if (text.isEmpty()) {
            return null;
        }
        boolean tooShort = TextSimilarity.normalize(text).length() < MIN_QUESTION_LENGTH;
        if (!tooShort && !ambiguous(candidates)) {
            return null;
        }
        List<ClarifyOption> options = options(text);
        if (options.isEmpty()) {
            return null;
        }
        return new Clarify("你想问的是下面哪个问题？", options, true);
    }

    /** 候选知识区分度不足：最高分偏低且前两名分差很小。 */
    private static boolean ambiguous(List<Chunk> candidates) {
        if (candidates == null || candidates.isEmpty()) {
            return false;
        }
        float top = 0f;
        float second = 0f;
        for (Chunk chunk : candidates) {
            float score = chunk.getScore() == null ? 0f : chunk.getScore();
            if (score > top) {
                second = top;
                top = score;
            } else if (score > second) {
                second = score;
            }
        }
        return top < LOW_TOP_SCORE && top - second < SCORE_GAP;
    }

    /** 候选问法：FAQ 问法按相似度优先，不足 4 条时用热榜补齐，统一去重。 */
    private List<ClarifyOption> options(String question) {
        List<Candidate> candidates = new ArrayList<>();
        String questionKey = TextSimilarity.normalize(question);
        LinkedHashSet<String> seen = new LinkedHashSet<>();
        seen.add(questionKey);
        if (knowledgeRepository != null) {
            LocalDate today = LocalDate.now();
            for (FaqEntry entry : knowledgeRepository.listFaqs()) {
                if (!entry.activeOn(today)) {
                    continue;
                }
                for (String title : entry.questions()) {
                    String key = TextSimilarity.normalize(title);
                    if (key.isEmpty() || !seen.add(key)) {
                        continue;
                    }
                    double score = TextSimilarity.similarity(question, title);
                    // 短问题（如「食堂」）长度差超过 2 倍时相似度为 0，此时用包含关系兜底
                    if (score < OPTION_MIN_SIMILARITY && questionKey.length() >= 2 && key.contains(questionKey)) {
                        score = OPTION_MIN_SIMILARITY;
                    }
                    if (score >= OPTION_MIN_SIMILARITY) {
                        candidates.add(new Candidate(title, score));
                    }
                }
            }
        }
        candidates.sort((a, b) -> Double.compare(b.score, a.score));
        List<ClarifyOption> options = new ArrayList<>();
        for (Candidate candidate : candidates) {
            if (options.size() >= MAX_OPTIONS) {
                break;
            }
            options.add(ClarifyOption.of(candidate.text));
        }
        if (options.size() < MAX_OPTIONS && messageRepository != null) {
            for (HotQuestion hot : messageRepository.listHotQuestionRanking(10)) {
                if (options.size() >= MAX_OPTIONS) {
                    break;
                }
                String value = hot.question();
                if (value == null || value.isBlank() || !seen.add(TextSimilarity.normalize(value))) {
                    continue;
                }
                options.add(ClarifyOption.of(value));
            }
        }
        return options;
    }

    public void setKnowledgeRepository(KnowledgeRepository knowledgeRepository) {
        this.knowledgeRepository = knowledgeRepository;
    }

    public void setMessageRepository(MessageRepository messageRepository) {
        this.messageRepository = messageRepository;
    }

    /** 候选问法（问法 + 相似度）。 */
    private static final class Candidate {

        private final String text;
        private final double score;

        private Candidate(String text, double score) {
            this.text = text;
            this.score = score;
        }
    }
}

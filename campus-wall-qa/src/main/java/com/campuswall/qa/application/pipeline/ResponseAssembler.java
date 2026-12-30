package com.campuswall.qa.application.pipeline;

import com.campuswall.qa.api.dto.AnswerResp;
import com.campuswall.qa.api.dto.CitationDto;
import com.campuswall.qa.domain.model.Answer;
import com.campuswall.qa.domain.model.AuditStatus;
import com.campuswall.qa.domain.model.Citation;
import com.campuswall.qa.domain.model.Clarify;
import com.campuswall.qa.domain.model.IntentType;
import com.campuswall.qa.domain.model.Question;

import java.util.ArrayList;
import java.util.List;

/**
 * 响应封装返回（SC 模块 3 / HIPO IPO-3）。
 * 职责：统一响应结构、引用卡片映射、脱敏与压缩；扩展推荐追问、回答类型与澄清候选。
 */
public class ResponseAssembler {

    /** FAQ 直出的引用标识（由 AnswerTask 命中 FAQ 时写入）。 */
    private static final String FAQ_POST_ID = "FAQ";

    /**
     * 将领域对象组装为对外响应（F2 回答 + 引用出处）。
     *
     * @param question 提问（提供 intent_type）
     * @param answer   回答（可能为兜底 / 拦截话术）
     */
    public AnswerResp assemble(Question question, Answer answer) {
        return assemble(question, answer, List.of(), null);
    }

    /**
     * 将领域对象组装为对外响应，并附带推荐追问。
     *
     * @param followUps 推荐追问（通常最多 3 条；为空表示不推荐）
     */
    public AnswerResp assemble(Question question, Answer answer, List<String> followUps) {
        return assemble(question, answer, followUps, null);
    }

    /**
     * 将领域对象组装为对外响应，并附带推荐追问与澄清候选。
     *
     * @param followUps 推荐追问（通常最多 3 条；为空表示不推荐）
     * @param clarify   澄清候选（C2）；为空表示无需澄清
     */
    public AnswerResp assemble(Question question, Answer answer, List<String> followUps, Clarify clarify) {
        List<String> suggestions = followUps == null ? List.of() : List.copyOf(followUps);
        if (answer == null) {
            return new AnswerResp(null, IntentType.OTHER, "", List.of(), AuditStatus.REVIEW, 0, true,
                    suggestions, "REVIEW", clarify);
        }

        List<CitationDto> citations = new ArrayList<>();
        for (Citation citation : answer.citations()) {
            citations.add(toDto(citation));
        }

        return new AnswerResp(
                answer.getMsgId(),
                question == null ? IntentType.OTHER : question.getIntent(),
                truncate(answer.getContent()),
                citations,
                answer.getAuditStatus() == null ? AuditStatus.PASS : answer.getAuditStatus(),
                answer.getLatencyMs(),
                answer.getIsFallback(),
                suggestions,
                answerType(answer, clarify),
                clarify);
    }

    /** 回答类型：REJECT / REVIEW / CLARIFY / FALLBACK / FAQ / RAG。 */
    private String answerType(Answer answer, Clarify clarify) {
        if (answer.getAuditStatus() == AuditStatus.REJECT) {
            return "REJECT";
        }
        if (answer.getAuditStatus() == AuditStatus.REVIEW) {
            return "REVIEW";
        }
        if (clarify != null && clarify.hasOptions()) {
            return "CLARIFY";
        }
        if (Boolean.TRUE.equals(answer.getIsFallback())) {
            return "FALLBACK";
        }
        for (Citation citation : answer.citations()) {
            if (FAQ_POST_ID.equals(citation.getPostId())) {
                return "FAQ";
            }
        }
        return "RAG";
    }

    private CitationDto toDto(Citation citation) {
        String postId = citation.getPostId();
        String title = citation.getTitle() != null && !citation.getTitle().isEmpty()
                ? citation.getTitle()
                : (postId == null ? "校园墙公开内容" : "知识条目 #" + postId);
        String snippet = citation.getSnippet() != null && !citation.getSnippet().isEmpty()
                ? citation.getSnippet()
                : "引用自校园墙公开内容";
        return new CitationDto(
                postId,
                postId,
                citation.getPostUrl(),
                title,
                snippet,
                citation.getScore()
        );
    }

    /** BR-02：回答字数 ≤ 2000。 */
    private String truncate(String text) {
        if (text == null) {
            return "";
        }
        return text.length() <= 2000 ? text : text.substring(0, 2000);
    }
}

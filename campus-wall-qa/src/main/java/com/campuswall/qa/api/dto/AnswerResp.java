package com.campuswall.qa.api.dto;

import com.campuswall.qa.domain.model.AuditStatus;
import com.campuswall.qa.domain.model.Clarify;
import com.campuswall.qa.domain.model.IntentType;

import java.util.List;

/**
 * 回答响应（数据流 F2 回答 + 引用出处，P5 → E1）。
 * 对应数据结构 AnswerResp：msg_id + intent_type + answer_text + citation_list + audit_status + latency_ms + is_fallback；
 * 扩展字段 followUps（推荐追问）、answerType（回答类型）与 clarify（澄清候选）为只增字段，旧客户端忽略即可。
 */
public record AnswerResp(
        String msgId,
        IntentType intentType,
        /** answer_text，≤2000 字（BR-02）。 */
        String answerText,
        List<CitationDto> citationList,
        AuditStatus auditStatus,
        /** 端到端时延（毫秒，BR-03 P95 ≤ 4s）。 */
        Integer latencyMs,
        /** 是否兜底话术（R4）。 */
        Boolean isFallback,
        /** 推荐追问（最多 3 条，仅 PASS 且非兜底回答返回）。 */
        List<String> followUps,
        /** 回答类型：FAQ / RAG / FALLBACK / REVIEW / REJECT / CLARIFY，便于前端区分展示。 */
        String answerType,
        /** 澄清候选（C2）：非空时 answerText 为引导语，前端渲染候选卡片；否则为 null。 */
        Clarify clarify) {
}

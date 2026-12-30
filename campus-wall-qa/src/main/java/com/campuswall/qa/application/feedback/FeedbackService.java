package com.campuswall.qa.application.feedback;

import com.campuswall.qa.api.dto.FeedbackReq;
import com.campuswall.qa.domain.model.Answer;
import com.campuswall.qa.domain.model.Feedback;
import com.campuswall.qa.domain.model.FeedbackType;
import com.campuswall.qa.domain.model.NegativeFeedback;
import com.campuswall.qa.domain.repository.FeedbackRepository;
import com.campuswall.qa.domain.repository.MessageRepository;

import java.util.Optional;
import java.util.UUID;

/**
 * 反馈处理（SC 模块 2.3 / HIPO IPO-2.3 / DFD 加工 P2.3 段）。
 * 职责：校验、归档、未解决问答转办（D5）；负反馈（点踩 / 低评分）额外沉淀为待处理记录，
 * 供知识缺口看板统计与「修正入库」闭环使用。
 * 对应用例 UC-03 评价回答、顺序图消息 15「评价 / 纠错」、16「提交反馈」。
 */
public class FeedbackService {

    private FeedbackRepository feedbackRepository;
    private MessageRepository messageRepository;

    /** 学生提交点赞 / 点踩 / 纠错。 */
    public void submit(FeedbackReq req) {
        Feedback feedback = new Feedback(
                UUID.randomUUID().toString(),
                req.msgId(),
                req.type(),
                req.rating(),
                req.comment());
        feedbackRepository.save(feedback);
        if (!isNegative(req)) {
            return;
        }
        // 负反馈闭环（B5）：按 msgId 关联问题原文与被点踩回答，同一回答只记一次
        String question = questionOf(req.msgId());
        String answer = answerOf(req.msgId());
        feedbackRepository.saveNegative(NegativeFeedback.pending(
                feedback.getFeedbackId(), req.msgId(), question, answer, req.comment()));
    }

    /**
     * 是否负反馈：明确点踩，或评分为负（数据字典 LIKE=1 / DISLIKE=-1）。
     * <p>注意：本项目评分口径为 1 / -1，因此不能用「评分 ≤ 2」判断，否则点赞也会被计入负反馈。</p>
     */
    private static boolean isNegative(FeedbackReq req) {
        return req.type() == FeedbackType.DISLIKE || (req.rating() != null && req.rating() < 0);
    }

    private String questionOf(String msgId) {
        return messageRepository == null ? "" : messageRepository.findQuestionByAnswer(msgId).orElse("");
    }

    private String answerOf(String msgId) {
        if (messageRepository == null) {
            return "";
        }
        Optional<Answer> answer = messageRepository.findByMsgId(msgId);
        return answer.map(Answer::getContent).orElse("");
    }

    public void setFeedbackRepository(FeedbackRepository feedbackRepository) {
        this.feedbackRepository = feedbackRepository;
    }

    /** 注入对话消息仓储（按 msgId 回溯提问与回答，负反馈闭环使用）。 */
    public void setMessageRepository(MessageRepository messageRepository) {
        this.messageRepository = messageRepository;
    }
}

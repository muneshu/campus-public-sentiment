package com.campuswall.qa.domain.repository;

import com.campuswall.qa.domain.model.Feedback;
import com.campuswall.qa.domain.model.NegativeFeedback;

import java.util.List;
import java.util.Optional;

/**
 * D5 反馈与未解决问答 的仓储接口。
 * 对应数据流 F16 反馈 / 未解决记录、加工 P2.3 反馈处理、用例 UC-05 处理未解决问答。
 */
public interface FeedbackRepository {

    void save(Feedback feedback);

    /** R4 知识不足时沉淀未解决问题，进入运营处理队列。 */
    void saveUnsolved(String msgId, String question, String reason);

    List<Feedback> listUnsolved(int page, int size);

    /** 管理员补充知识或标记忽略后更新处理状态。 */
    boolean updateUnsolvedStatus(String feedbackId, String status);

    /** 记录一条负反馈（同一 msgId 只记一次，避免重复计数）。 */
    void saveNegative(NegativeFeedback feedback);

    /** 未处置的负反馈（知识缺口识别使用）。 */
    List<NegativeFeedback> pendingNegatives();

    /** 负反馈分页列表（管理端按时间倒序）。 */
    List<NegativeFeedback> listNegative(int page, int size);

    /** 负反馈总数。 */
    int countNegative();

    /** 按反馈标识查询负反馈。 */
    Optional<NegativeFeedback> findNegative(String feedbackId);

    /** 处置负反馈：FIXED 已修正入库 / IGNORED 已关闭。 */
    boolean updateNegativeStatus(String feedbackId, String status);
}

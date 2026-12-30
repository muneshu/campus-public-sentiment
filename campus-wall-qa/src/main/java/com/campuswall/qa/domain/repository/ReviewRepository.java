package com.campuswall.qa.domain.repository;

import com.campuswall.qa.domain.model.ReviewItem;

import java.util.List;
import java.util.Optional;

/**
 * 内容审核复核队列仓储接口（D5 反馈与人工复核）。
 * <p>仅提供入队、查询与状态流转能力；复核记录仅管理后台页面查看，不提供导出。</p>
 */
public interface ReviewRepository {

    /** 回答进入复核队列；同一 reviewId 重复入队时保留首次记录。 */
    void enqueue(ReviewItem item);

    /** 按 reviewId 查询复核条目。 */
    Optional<ReviewItem> find(String reviewId);

    /** 分页查询，按入队时间倒序；status 为空表示全部。 */
    List<ReviewItem> list(int page, int size, String status, String keyword);

    /** 满足筛选条件的条目总数。 */
    int count(String status, String keyword);

    /** 更新处置状态与备注；条目不存在时返回 false。 */
    boolean updateStatus(String reviewId, String status, String note);
}

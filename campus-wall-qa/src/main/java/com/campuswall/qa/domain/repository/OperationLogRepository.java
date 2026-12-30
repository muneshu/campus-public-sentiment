package com.campuswall.qa.domain.repository;

import com.campuswall.qa.domain.model.OperationLog;

import java.util.List;

/**
 * D6 审计日志仓储接口（数据流 F19 审计日志留痕）。
 * <p>仅提供追加与只读查询能力：日志仅用于管理后台页面查看，不提供导出 / 下载能力。</p>
 */
public interface OperationLogRepository {

    /** 追加一条日志（按时间顺序写入）。 */
    void append(OperationLog log);

    /**
     * 分页查询日志，按时间倒序返回。
     *
     * @param page     页码，从 1 开始
     * @param size     每页条数
     * @param category 类型过滤（空表示全部）
     * @param keyword  关键词过滤（空表示全部）
     */
    List<OperationLog> list(int page, int size, String category, String keyword);

    /** 满足筛选条件的日志总数。 */
    int count(String category, String keyword);

    /** 当前留存的日志条数。 */
    int size();
}

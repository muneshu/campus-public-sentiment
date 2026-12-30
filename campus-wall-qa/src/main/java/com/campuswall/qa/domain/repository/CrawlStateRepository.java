package com.campuswall.qa.domain.repository;

import com.campuswall.qa.domain.model.CrawlState;

import java.util.List;
import java.util.Optional;

/**
 * 抓取状态仓储（B4）：落文件 {@code config/crawl-state.txt}，仅由抓取任务读写。
 */
public interface CrawlStateRepository {

    /** 按来源标识查询抓取状态。 */
    Optional<CrawlState> find(String sourceId);

    /** 保存（覆盖）一个来源的抓取状态。 */
    void save(CrawlState state);

    /** 全量抓取状态。 */
    List<CrawlState> list();
}

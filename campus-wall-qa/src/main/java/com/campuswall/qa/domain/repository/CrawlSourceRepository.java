package com.campuswall.qa.domain.repository;

import com.campuswall.qa.domain.model.CrawlSource;

import java.util.List;
import java.util.Optional;

/**
 * 抓取来源仓储（B4）：落文件 {@code config/crawl-sources.txt}，保存后立即生效。
 */
public interface CrawlSourceRepository {

    /** 全量来源（含停用条目，供管理端维护）。 */
    List<CrawlSource> list();

    /** 按来源标识查询。 */
    Optional<CrawlSource> find(String sourceId);

    /** 新增或更新一个来源（sourceId 为空视为新增），返回落库后的条目。 */
    CrawlSource save(CrawlSource source);

    /** 删除一个来源，返回是否命中。 */
    boolean remove(String sourceId);
}

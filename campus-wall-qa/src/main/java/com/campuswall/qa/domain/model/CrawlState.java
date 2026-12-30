package com.campuswall.qa.domain.model;

/**
 * 抓取状态（B4）：最近抓取时间、结果、失败次数与内容哈希。
 *
 * <p>内容哈希用于比对页面是否变化：无变化时跳过知识更新，避免每天重复重建索引；
 * 连续失败达到 {@link #ALERT_FAILURES} 次时管理端标红提醒。</p>
 *
 * @param sourceId      来源标识
 * @param lastCrawledAt 最近抓取时间（yyyy-MM-dd HH:mm）
 * @param status        结果：OK 已更新 / SKIP 无变化 / FAIL 失败
 * @param failCount     连续失败次数（成功后清零）
 * @param contentHash   上次入库正文的 SHA-256
 */
public record CrawlState(String sourceId, String lastCrawledAt, String status, int failCount, String contentHash) {

    /** 抓取成功并更新知识。 */
    public static final String STATUS_OK = "OK";
    /** 内容无变化，跳过更新。 */
    public static final String STATUS_SKIP = "SKIP";
    /** 抓取失败。 */
    public static final String STATUS_FAIL = "FAIL";
    /** 连续失败告警阈值。 */
    public static final int ALERT_FAILURES = 3;

    /** 初始状态：从未抓取。 */
    public static CrawlState empty(String sourceId) {
        return new CrawlState(sourceId == null ? "" : sourceId, "", "", 0, "");
    }

    /** 是否已连续失败到需要标红。 */
    public boolean alerted() {
        return failCount >= ALERT_FAILURES;
    }
}

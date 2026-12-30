package com.campuswall.qa.domain.model;

/**
 * 官网抓取来源（B4 定时抓取）。
 *
 * <p>落文件 {@code config/crawl-sources.txt}，管理端可视化维护；
 * 仅允许 {@code cumt.edu.cn} 及其子域名，禁止内网与本机地址（SSRF 防护）。</p>
 *
 * @param sourceId 来源标识（留空时由服务按 URL 生成）
 * @param name     来源名称（同时作为知识文档标题）
 * @param url      页面地址（http / https）
 * @param category 知识分类：教务 / 后勤 / 图书馆 / 奖助 / 校园墙规则 / 其他
 * @param marker   正文标记：正文从该文字出现处截取，留空表示使用整页正文
 * @param enabled  是否启用（停用后不参与定时抓取）
 */
public record CrawlSource(String sourceId, String name, String url, String category,
                          String marker, boolean enabled) {

    /** 默认知识分类。 */
    public static final String DEFAULT_CATEGORY = "其他";

    /** 归一化：去首尾空白，分类缺省为其他，marker 缺省为空串。 */
    public CrawlSource normalized() {
        return new CrawlSource(trim(sourceId), trim(name), trim(url),
                category == null || category.isBlank() ? DEFAULT_CATEGORY : category.trim(),
                trim(marker), enabled);
    }

    private static String trim(String text) {
        return text == null ? "" : text.trim();
    }
}

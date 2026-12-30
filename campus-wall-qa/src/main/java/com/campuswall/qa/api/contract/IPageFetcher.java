package com.campuswall.qa.api.contract;

/**
 * 页面抓取能力（B4 定时抓取复用联网检索的抓取与正文清洗逻辑）。
 *
 * <p>与 {@link IWebKnowledge} 的区别：本接口只负责把页面转成纯文本，
 * 不做问题相关性筛选，供抓取任务整页入库。</p>
 */
public interface IPageFetcher {

    /**
     * 抓取页面并清洗为纯文本。
     *
     * @param url 页面地址
     * @return 纯文本正文；网络异常、超时或非 200 时返回空串（由调用方按失败处理）
     */
    String fetchText(String url);
}

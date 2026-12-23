package com.campuswall.qa.api.contract;

import com.campuswall.qa.domain.model.Chunk;

import java.util.List;

/**
 * 联网知识源：知识库未命中时，从互联网抓取公开资料补充上下文。
 *
 * <p>实现方负责抓取、解析与相关性筛选；问答编排只消费返回的知识片段，
 * 片段携带来源 URL 与标题，用于回答中的引用标注。</p>
 */
public interface IWebKnowledge {

    /**
     * 按问题检索公开网页内容。
     *
     * @param question 用户问题（改写后）
     * @return 相关片段（含来源 URL / 标题）；网络不可用、超时或无相关段落时返回空列表，不抛异常
     */
    List<Chunk> lookup(String question);
}

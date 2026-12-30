package com.campuswall.qa.domain.model;

/**
 * 热门问题排行项。
 * <p>对应加工 P6 热门问题聚合：同一语义的问题归一化空白与标点后累计提问次数，
 * 供问答控制台热榜与运营数据统计展示。</p>
 *
 * @param question 问题原文（首次出现的展示文本）
 * @param count    归一化后的累计提问次数
 */
public record HotQuestion(String question, int count) {
}

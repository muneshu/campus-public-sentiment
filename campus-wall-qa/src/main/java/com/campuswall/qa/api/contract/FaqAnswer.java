package com.campuswall.qa.api.contract;

/**
 * FAQ 强命中结果（值对象）。
 *
 * @param question 规则主问法
 * @param answer   标准答案
 * @param url      出处链接
 */
public record FaqAnswer(String question, String answer, String url) {
}

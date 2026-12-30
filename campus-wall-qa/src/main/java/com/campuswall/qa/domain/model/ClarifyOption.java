package com.campuswall.qa.domain.model;

/**
 * 澄清候选（C2 澄清追问）。
 *
 * @param label 候选展示文案（点击前的提示文字）
 * @param value 点击后用于重新提问的问法
 */
public record ClarifyOption(String label, String value) {

    /** 按同一问法生成候选：展示与取值一致。 */
    public static ClarifyOption of(String question) {
        return new ClarifyOption(question, question);
    }
}

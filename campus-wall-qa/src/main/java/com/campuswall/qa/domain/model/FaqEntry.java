package com.campuswall.qa.domain.model;

import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.List;

/**
 * 知识库 FAQ 问答对（管理后台「知识库管理」维护的单条标准问答）。
 *
 * <p>FAQ 属于「精准命中」知识：问法归一化后与用户问题完全一致时直接返回标准答案，
 * 跳过向量检索与大模型生成，从源头上减少幻觉（对应检索策略 faq-first）。</p>
 *
 * @param faqId       问答对标识（新增时由仓储生成）
 * @param question    标准问法，多个别名用 {@code ;} 或 {@code ；} 分隔
 * @param answer      标准答案
 * @param category    分类：教务 / 后勤 / 图书馆 / 奖助 / 校园墙规则 / 其他
 * @param effectiveAt 生效时间（yyyy-MM-dd，空表示立即生效）
 * @param enabled     是否启用（停用等同下架，不再参与命中）
 */
public record FaqEntry(String faqId, String question, String answer, String category,
                       String effectiveAt, boolean enabled) {

    /** 分类缺省值。 */
    public static final String DEFAULT_CATEGORY = "其他";

    /** 管理端分类字典（与需求「教务｜后勤｜图书馆｜奖助｜校园墙规则｜其他」一致）。 */
    public static final List<String> CATEGORIES = List.of("教务", "后勤", "图书馆", "奖助", "校园墙规则", "其他");

    /** 问答对是否在指定日期生效：已启用、生效时间已到、问法与答案均非空。 */
    public boolean activeOn(LocalDate today) {
        if (!enabled || question == null || question.isBlank() || answer == null || answer.isBlank()) {
            return false;
        }
        return reached(effectiveAt, today);
    }

    /** 待生效：已启用且生效时间在今天之后（页面展示为「待生效」）。 */
    public boolean pendingOn(LocalDate today) {
        if (!enabled || reached(effectiveAt, today)) {
            return false;
        }
        return parse(effectiveAt) != null;
    }

    /** 全部问法（含别名），已去除空白项。 */
    public List<String> questions() {
        List<String> list = new ArrayList<>();
        if (question == null) {
            return list;
        }
        for (String part : question.split("[;；]")) {
            String text = part.trim();
            if (!text.isEmpty()) {
                list.add(text);
            }
        }
        return list;
    }

    /** 是否已到生效时间（空或非法日期按已生效处理，避免配置失误导致知识不可用）。 */
    static boolean reached(String effectiveAt, LocalDate today) {
        LocalDate date = parse(effectiveAt);
        return date == null || !date.isAfter(today);
    }

    /** 解析 yyyy-MM-dd 日期，空串或非法格式返回 {@code null}。 */
    static LocalDate parse(String effectiveAt) {
        if (effectiveAt == null || effectiveAt.isBlank()) {
            return null;
        }
        try {
            return LocalDate.parse(effectiveAt.trim());
        } catch (DateTimeParseException ex) {
            return null;
        }
    }
}

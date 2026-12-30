package com.campuswall.qa.domain.model;

import java.time.LocalDate;

/**
 * 知识库文档条目（管理后台「知识库管理 → 文档与校历」维护的一份资料）。
 *
 * <p>支持两类录入方式：</p>
 * <ul>
 *   <li>{@code manual} 手动录入：直接在页面粘贴制度条款、通知正文；</li>
 *   <li>{@code file} 文件登记：学生手册 / 通知 PDF / 制度 Word 仅登记元数据（文件名、分类、生效时间），
 *       正文由管理员粘贴入库；txt / md / csv 由页面直接读取文本填入正文。</li>
 * </ul>
 *
 * <p>启用且有正文的条目会切片写入检索索引（见 KnowledgeManageService），
 * 停用或下架后切片随之移除，问答链路不再命中。</p>
 *
 * @param docId       文档标识
 * @param title       标题
 * @param category    分类：教务 / 后勤 / 图书馆 / 奖助 / 校园墙规则 / 其他
 * @param sourceType  录入方式：manual 手动录入 / file 文件登记
 * @param fileName    原始文件名（手动录入可为空）
 * @param sourceUrl   来源链接（学校官网 / 通知原文，用于回答出处标注，可空）
 * @param content     正文（PDF / Word 仅登记时可暂为空，后续补录）
 * @param effectiveAt 生效时间（yyyy-MM-dd，空表示立即生效）
 * @param enabled     是否启用（停用等同下架）
 */
public record KnowledgeEntry(String docId, String title, String category, String sourceType,
                             String fileName, String sourceUrl, String content,
                             String effectiveAt, boolean enabled) {

    /** 手动录入。 */
    public static final String TYPE_MANUAL = "manual";
    /** 文件登记。 */
    public static final String TYPE_FILE = "file";

    /** 文档是否参与索引：已启用、已到生效时间且正文非空。 */
    public boolean indexableOn(LocalDate today) {
        return enabled && canIndex() && FaqEntry.reached(effectiveAt, today);
    }

    /** 是否有可用于切片的正文。 */
    public boolean canIndex() {
        return content != null && !content.isBlank();
    }
}

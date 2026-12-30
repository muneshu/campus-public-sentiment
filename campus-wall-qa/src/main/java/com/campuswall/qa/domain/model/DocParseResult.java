package com.campuswall.qa.domain.model;

/**
 * 文档解析结果（B3 文档解析增强）。
 *
 * <p>解析只产出正文，由管理端回填到文档编辑器，人工校对后再保存入库；
 * 解析过程不写知识库，避免未校对内容直接影响问答。</p>
 *
 * @param fileName  原始文件名（仅用于展示，不参与任何路径拼接）
 * @param text      抽出的正文
 * @param charCount 正文字数
 * @param parser    实际使用的解析器：docx / pdf
 */
public record DocParseResult(String fileName, String text, int charCount, String parser) {

    /** 按正文长度生成解析结果。 */
    public static DocParseResult of(String fileName, String text, String parser) {
        String value = text == null ? "" : text;
        return new DocParseResult(fileName, value, value.length(), parser);
    }
}

package com.campuswall.qa.application.knowledge;

import com.campuswall.qa.api.contract.IDocTextExtractor;
import com.campuswall.qa.domain.model.DocParseResult;

import java.util.List;
import java.util.Locale;

/**
 * 文档解析服务（B3 文档解析增强）。
 *
 * <p>职责：校验上传文件（后缀白名单、5 MB 上限），按扩展名分派给
 * {@link IDocTextExtractor} 抽取正文，返回 {@link DocParseResult} 由管理端回填编辑器。</p>
 *
 * <p>安全约束：只按扩展名选择解析器，文件名仅用于展示，不参与任何路径拼接；
 * 解析结果不直接入库，保留人工校对环节。</p>
 */
public class DocParseService {

    /** 单文件大小上限：5 MB。 */
    public static final int MAX_BYTES = 5 * 1024 * 1024;
    /** 允许自动解析的扩展名。 */
    public static final List<String> ALLOWED_EXTENSIONS = List.of("docx", "pdf");

    private List<IDocTextExtractor> extractors = List.of();

    /**
     * 解析上传文件。
     *
     * @param fileName 原始文件名（仅用于展示与后缀判断）
     * @param content  文件内容
     * @return 解析结果（正文 + 字数 + 解析器）
     * @throws IllegalArgumentException 文件为空、超限、后缀不支持或未解析到正文
     * @throws com.campuswall.qa.api.contract.DocParseException 解析器内部失败（文件损坏、工具缺失）
     */
    public DocParseResult parse(String fileName, byte[] content) {
        String name = fileName == null ? "" : fileName.trim();
        if (name.isEmpty()) {
            throw new IllegalArgumentException("请上传需要解析的文件");
        }
        if (content == null || content.length == 0) {
            throw new IllegalArgumentException("文件内容为空，请重新选择文件");
        }
        if (content.length > MAX_BYTES) {
            throw new IllegalArgumentException("文件大小超过 5 MB 限制");
        }
        String extension = extensionOf(name);
        if ("doc".equals(extension)) {
            throw new IllegalArgumentException("暂不支持 .doc 自动解析，请另存为 .docx 后重试，或仅登记元数据并手动粘贴正文");
        }
        if (!ALLOWED_EXTENSIONS.contains(extension)) {
            throw new IllegalArgumentException("仅支持 .docx / .pdf 文件解析");
        }
        for (IDocTextExtractor extractor : extractors) {
            if (!extension.equals(extractor.extension())) {
                continue;
            }
            String text = extractor.extract(content);
            String clean = text == null ? "" : text.trim();
            if (clean.isEmpty()) {
                throw new IllegalArgumentException("未解析到正文，请手动粘贴关键条款");
            }
            return DocParseResult.of(name, clean, extractor.extension());
        }
        throw new IllegalArgumentException("未装配 ." + extension + " 的解析器");
    }

    /** 取文件名扩展名（小写、不含点）；无扩展名返回空串。 */
    public static String extensionOf(String fileName) {
        String name = fileName == null ? "" : fileName;
        int dot = name.lastIndexOf('.');
        return dot < 0 ? "" : name.substring(dot + 1).toLowerCase(Locale.ROOT);
    }

    /** 注入解析器（docx / pdf 各一个）。 */
    public void setExtractors(List<IDocTextExtractor> extractors) {
        this.extractors = extractors == null ? List.of() : List.copyOf(extractors);
    }
}

package com.campuswall.qa.api.contract;

/**
 * 文档文本抽取器（B3）：按扩展名从上传文件中抽取正文。
 *
 * <p>实现放在 infrastructure 层（docx 用 JDK 内置 zip，pdf 调用系统 pdftotext），
 * 应用层只依赖本接口；新增格式时注册新的实现即可。</p>
 */
public interface IDocTextExtractor {

    /**
     * 支持的扩展名（小写、不含点）。
     *
     * @return 如 {@code docx} / {@code pdf}
     */
    String extension();

    /**
     * 抽取正文。
     *
     * @param content 上传文件内容
     * @return 纯文本正文（可能为空串，由调用方判断是否解析到内容）
     * @throws DocParseException 文件损坏、解析工具缺失或解析超时
     */
    String extract(byte[] content);
}

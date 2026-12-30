package com.campuswall.qa.infrastructure.doc;

import com.campuswall.qa.api.contract.DocParseException;
import com.campuswall.qa.api.contract.IDocTextExtractor;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * DOCX 文本抽取（B3）：JDK 内置 zip 解压后解析 {@code word/document.xml}。
 *
 * <p>零第三方依赖：按段落标签换行，剥离全部 XML 标签，抽取 {@code <w:t>} 文本并解码实体，
 * 得到可读正文供管理员校对后入库。</p>
 */
public final class DocxTextExtractor implements IDocTextExtractor {

    /** Word 正文在压缩包内的固定路径。 */
    private static final String DOCUMENT_ENTRY = "word/document.xml";
    /** XML 数字字符引用：十进制与十六进制。 */
    private static final Pattern NUMERIC_ENTITY = Pattern.compile("&#(\\d+);|&#x([0-9a-fA-F]+);");

    @Override
    public String extension() {
        return "docx";
    }

    @Override
    public String extract(byte[] content) {
        if (content == null || content.length == 0) {
            throw new DocParseException("docx 文件内容为空");
        }
        try (ZipInputStream zip = new ZipInputStream(new ByteArrayInputStream(content))) {
            ZipEntry entry;
            while ((entry = zip.getNextEntry()) != null) {
                if (DOCUMENT_ENTRY.equals(entry.getName())) {
                    return toText(new String(zip.readAllBytes(), StandardCharsets.UTF_8));
                }
            }
        } catch (IOException ex) {
            throw new DocParseException("docx 解析失败：文件可能已损坏（" + ex.getMessage() + "）");
        }
        throw new DocParseException("docx 文件缺少 word/document.xml，请确认文件完整后重试");
    }

    /** 从 document.xml 抽取正文：段落换行、制表转空格，剥离标签并解码实体。 */
    private static String toText(String xml) {
        String text = xml.replace("</w:p>", "\n")
                .replace("<w:br/>", "\n").replace("<w:br />", "\n")
                .replace("<w:tab/>", " ").replace("<w:tab />", " ")
                .replaceAll("<[^>]+>", "");
        text = decodeEntities(text);
        text = text.replace("\r\n", "\n").replace('\r', '\n');
        text = text.replaceAll("[\\t\\x0B\\f]", " ").replaceAll(" {2,}", " ");
        text = text.replaceAll("\\n{3,}", "\n\n");
        return text.trim();
    }

    /** 解码 XML 实体：命名实体与数字字符引用。 */
    private static String decodeEntities(String text) {
        String value = text.replace("&lt;", "<").replace("&gt;", ">")
                .replace("&quot;", "\"").replace("&apos;", "'").replace("&amp;", "&");
        Matcher matcher = NUMERIC_ENTITY.matcher(value);
        if (!matcher.find()) {
            return value;
        }
        StringBuilder sb = new StringBuilder();
        int last = 0;
        do {
            sb.append(value, last, matcher.start());
            try {
                int code = matcher.group(1) != null
                        ? Integer.parseInt(matcher.group(1)) : Integer.parseInt(matcher.group(2), 16);
                sb.appendCodePoint(code);
            } catch (NumberFormatException ex) {
                sb.append(matcher.group());
            }
            last = matcher.end();
        } while (matcher.find());
        sb.append(value, last, value.length());
        return sb.toString();
    }
}

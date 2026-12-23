package com.campuswall.qa.infrastructure.persistence;

import java.util.ArrayList;
import java.util.List;

/**
 * 单行记录的字段编解码（管理端知识文件使用）。
 *
 * <p>一条记录占一行，字段以 {@code |} 分隔；字段内的竖线、反斜杠与换行分别转义为
 * {@code \|}、{@code \\}、{@code \n}，保证正文可直接写入文本文件且人工可读。</p>
 */
final class RecordCodec {

    private RecordCodec() {
    }

    /** 编码单个字段：去首尾空白，换行转义为 {@code \n}。 */
    static String escape(String text) {
        if (text == null) {
            return "";
        }
        return text.trim()
                .replace("\r", "")
                .replace("\\", "\\\\")
                .replace("|", "\\|")
                .replace("\n", "\\n");
    }

    /** 解码单个字段（不切分竖线）。 */
    static String unescape(String text) {
        List<String> fields = decode(text == null ? "" : text, false);
        return fields.isEmpty() ? "" : fields.get(0);
    }

    /** 按未转义的 {@code |} 切分并解码字段。 */
    static List<String> split(String line) {
        return decode(line == null ? "" : line, true);
    }

    private static List<String> decode(String line, boolean splitPipe) {
        List<String> fields = new ArrayList<>();
        StringBuilder current = new StringBuilder();
        boolean escaped = false;
        for (int i = 0; i < line.length(); i++) {
            char ch = line.charAt(i);
            if (escaped) {
                switch (ch) {
                    case 'n' -> current.append('\n');
                    case 'r' -> current.append('\r');
                    case 't' -> current.append('\t');
                    default -> current.append(ch);
                }
                escaped = false;
            } else if (ch == '\\') {
                escaped = true;
            } else if (ch == '|' && splitPipe) {
                fields.add(current.toString());
                current.setLength(0);
            } else {
                current.append(ch);
            }
        }
        if (escaped) {
            current.append('\\');
        }
        fields.add(current.toString());
        return fields;
    }
}

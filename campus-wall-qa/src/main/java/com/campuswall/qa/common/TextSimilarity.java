package com.campuswall.qa.common;

import java.util.HashSet;
import java.util.Locale;
import java.util.Set;

/**
 * 中文短文本相似度工具（零第三方依赖）。
 * <p>用于知识缺口聚类与推荐追问：先归一化（去空白、标点、统一小写，保留中文与数字），
 * 再按字符 bigram 计算 Jaccard 相似度；长度相差超过 2 倍直接判定不相似。</p>
 */
public final class TextSimilarity {

    private TextSimilarity() {
    }

    /** 需要剔除的空白、中英文标点与符号。 */
    private static final String NOISE = "[\\s\\p{Punct}，。！？；：、“”‘’「」『』（）《》〈〉【】…—·～]+";

    /** 归一化：去空白与标点后转小写，保留中文、字母与数字。 */
    public static String normalize(String text) {
        if (text == null) {
            return "";
        }
        return text.replaceAll(NOISE, "").toLowerCase(Locale.ROOT);
    }

    /** 字符 bigram 集合；单字文本退化为 unigram，保证短问题也有可比对特征。 */
    public static Set<String> bigrams(String normalized) {
        Set<String> grams = new HashSet<>();
        if (normalized == null || normalized.isEmpty()) {
            return grams;
        }
        if (normalized.length() == 1) {
            grams.add(normalized);
            return grams;
        }
        for (int i = 0; i + 1 < normalized.length(); i++) {
            grams.add(normalized.substring(i, i + 2));
        }
        return grams;
    }

    /** 相似度：bigram Jaccard；长度差超过 2 倍或任一为空返回 0。 */
    public static double similarity(String left, String right) {
        String a = normalize(left);
        String b = normalize(right);
        if (a.isEmpty() || b.isEmpty()) {
            return 0.0;
        }
        if (a.length() > b.length() * 2 || b.length() > a.length() * 2) {
            return 0.0;
        }
        if (a.equals(b)) {
            return 1.0;
        }
        Set<String> ga = bigrams(a);
        Set<String> gb = bigrams(b);
        int overlap = 0;
        for (String gram : ga) {
            if (gb.contains(gram)) {
                overlap++;
            }
        }
        int union = ga.size() + gb.size() - overlap;
        return union == 0 ? 0.0 : (double) overlap / union;
    }
}

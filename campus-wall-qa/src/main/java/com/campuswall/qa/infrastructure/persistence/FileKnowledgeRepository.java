package com.campuswall.qa.infrastructure.persistence;

import com.campuswall.qa.domain.model.FaqEntry;
import com.campuswall.qa.domain.model.KnowledgeEntry;
import com.campuswall.qa.domain.repository.KnowledgeRepository;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 知识库文件实现：FAQ 问答对 {@code config/faq-library.txt} + 知识文档 {@code config/knowledge-docs.txt}。
 *
 * <p>面向管理后台的可视化维护：一类知识一个文件，一条记录一行、字段以 {@code |} 分隔，
 * 保存后替换内存快照并回写文件，问答主链路下一次提问即生效，无需重启。</p>
 *
 * <p>文件缺失时按空知识库处理；首次保存自动创建文件（含表头注释）。</p>
 */
public class FileKnowledgeRepository implements KnowledgeRepository {

    /** FAQ 文件候选路径。 */
    private static final List<String> FAQ_CANDIDATES = List.of(
            "config/faq-library.txt",
            "../config/faq-library.txt",
            "campus-wall-qa/config/faq-library.txt"
    );

    /** 文档文件候选路径。 */
    private static final List<String> DOC_CANDIDATES = List.of(
            "config/knowledge-docs.txt",
            "../config/knowledge-docs.txt",
            "campus-wall-qa/config/knowledge-docs.txt"
    );

    private static final List<String> FAQ_HEADER = List.of(
            "# 校园墙 AI 问答 · FAQ 问答对（管理后台「知识库管理」维护）",
            "# 由 /admin 页面或 /api/admin/faq 接口读写，保存后立即生效，无需重启。",
            "# 格式：编号|问法|标准答案|分类|生效时间|启用",
            "#   问法：多个别名用 ; 分隔；匹配时去空白与标点后精确比对",
            "#   分类：教务 / 后勤 / 图书馆 / 奖助 / 校园墙规则 / 其他",
            "#   生效时间：yyyy-MM-dd，留空表示立即生效",
            "#   启用：true / false（false 等同下架，不再参与命中）"
    );

    private static final List<String> DOC_HEADER = List.of(
            "# 校园墙 AI 问答 · 知识文档（管理后台「知识库管理 → 文档与校历」维护）",
            "# 由 /admin 页面或 /api/admin/docs 接口读写，保存后触发索引重建，立即生效。",
            "# 格式：编号|标题|分类|录入方式|文件名|来源链接|生效时间|启用|正文",
            "#   录入方式：manual 手动录入 / file 文件登记（PDF、Word 仅登记元数据，正文另行粘贴）",
            "#   来源链接：学校官网 / 通知原文地址，回答引用时作为出处展示，可留空",
            "#   正文：换行写作 \\n，竖线写作 \\|",
            "#   停用或删除后切片即刻移除，问答不再命中该文档"
    );

    private final Path explicitFaqPath;
    private final Path explicitDocPath;
    private final AtomicInteger sequence = new AtomicInteger();

    private volatile List<FaqEntry> faqs = List.of();
    private volatile List<KnowledgeEntry> docs = List.of();
    private volatile Path faqPath;
    private volatile Path docPath;

    public FileKnowledgeRepository() {
        this(null, null);
    }

    /**
     * 指定知识文件构造（便于测试与私有部署）。
     *
     * @param faqPath FAQ 文件路径；{@code null} 表示按候选路径自动探测
     * @param docPath 文档文件路径；{@code null} 表示按候选路径自动探测
     */
    public FileKnowledgeRepository(Path faqPath, Path docPath) {
        this.explicitFaqPath = faqPath;
        this.explicitDocPath = docPath;
    }

    // ---------------------------------------------------------------- FAQ

    @Override
    public List<FaqEntry> listFaqs() {
        if (faqPath == null && faqs.isEmpty()) {
            loadFaqs();
        }
        return faqs;
    }

    @Override
    public synchronized FaqEntry saveFaq(FaqEntry entry) {
        if (entry == null) {
            throw new IllegalArgumentException("FAQ 内容不能为空");
        }
        String question = entry.question() == null ? "" : entry.question().trim();
        if (question.isEmpty()) {
            throw new IllegalArgumentException("问法不能为空");
        }
        String answer = entry.answer() == null ? "" : entry.answer().trim();
        if (answer.isEmpty()) {
            throw new IllegalArgumentException("标准答案不能为空");
        }
        String id = entry.faqId() == null ? "" : entry.faqId().trim();
        List<String> keys = keysOf(question);
        List<FaqEntry> next = new ArrayList<>(listFaqs());
        for (FaqEntry existing : next) {
            if (existing.faqId().equals(id)) {
                continue;
            }
            for (String oldKey : keysOf(existing.question())) {
                if (keys.contains(oldKey)) {
                    throw new IllegalArgumentException("该问法已存在：" + question);
                }
            }
        }
        String savedId = id.isEmpty() ? newId("faq") : id;
        FaqEntry saved = new FaqEntry(savedId, question, answer,
                categoryOf(entry.category()), normalizeDate(entry.effectiveAt()), entry.enabled());
        boolean replaced = false;
        for (int i = 0; i < next.size(); i++) {
            if (next.get(i).faqId().equals(savedId)) {
                next.set(i, saved);
                replaced = true;
                break;
            }
        }
        if (!replaced) {
            next.add(saved);
        }
        this.faqs = List.copyOf(next);
        persistFaqs();
        return saved;
    }

    @Override
    public synchronized boolean removeFaq(String faqId) {
        if (faqId == null || faqId.isBlank()) {
            return false;
        }
        List<FaqEntry> next = new ArrayList<>(listFaqs());
        boolean removed = next.removeIf(entry -> entry.faqId().equals(faqId.trim()));
        if (!removed) {
            return false;
        }
        this.faqs = List.copyOf(next);
        persistFaqs();
        return true;
    }

    // ---------------------------------------------------------------- 文档

    @Override
    public List<KnowledgeEntry> listDocs() {
        if (docPath == null && docs.isEmpty()) {
            loadDocs();
        }
        return docs;
    }

    @Override
    public synchronized KnowledgeEntry saveDoc(KnowledgeEntry entry) {
        if (entry == null) {
            throw new IllegalArgumentException("文档内容不能为空");
        }
        String title = entry.title() == null ? "" : entry.title().trim();
        if (title.isEmpty()) {
            throw new IllegalArgumentException("文档标题不能为空");
        }
        String id = entry.docId() == null ? "" : entry.docId().trim();
        String savedId = id.isEmpty() ? newId("doc") : id;
        KnowledgeEntry saved = new KnowledgeEntry(savedId, title, categoryOf(entry.category()),
                typeOf(entry.sourceType()), emptyToNull(entry.fileName()), emptyToNull(entry.sourceUrl()),
                emptyToNull(entry.content()), normalizeDate(entry.effectiveAt()), entry.enabled());
        List<KnowledgeEntry> next = new ArrayList<>(listDocs());
        boolean replaced = false;
        for (int i = 0; i < next.size(); i++) {
            if (next.get(i).docId().equals(savedId)) {
                next.set(i, saved);
                replaced = true;
                break;
            }
        }
        if (!replaced) {
            next.add(saved);
        }
        this.docs = List.copyOf(next);
        persistDocs();
        return saved;
    }

    @Override
    public synchronized boolean removeDoc(String docId) {
        if (docId == null || docId.isBlank()) {
            return false;
        }
        List<KnowledgeEntry> next = new ArrayList<>(listDocs());
        boolean removed = next.removeIf(entry -> entry.docId().equals(docId.trim()));
        if (!removed) {
            return false;
        }
        this.docs = List.copyOf(next);
        persistDocs();
        return true;
    }

    // ---------------------------------------------------------------- 来源

    /** FAQ 文件绝对路径；未定位到文件时为 {@code EMPTY}。 */
    public String faqSource() {
        listFaqs();
        Path path = faqPath;
        return path == null ? "EMPTY" : path.toString();
    }

    /** 文档文件绝对路径；未定位到文件时为 {@code EMPTY}。 */
    public String docSource() {
        listDocs();
        Path path = docPath;
        return path == null ? "EMPTY" : path.toString();
    }

    // ---------------------------------------------------------------- 加载与落盘

    private synchronized void loadFaqs() {
        if (faqPath != null) {
            return;
        }
        Path path = resolve(explicitFaqPath, "qa.faq.file", "QA_FAQ_FILE", FAQ_CANDIDATES);
        List<FaqEntry> parsed = new ArrayList<>();
        if (Files.exists(path)) {
            try {
                for (String line : Files.readAllLines(path, StandardCharsets.UTF_8)) {
                    FaqEntry entry = parseFaq(line);
                    if (entry != null) {
                        parsed.add(entry);
                    }
                }
            } catch (IOException ex) {
                parsed = new ArrayList<>();
            }
            faqPath = path.toAbsolutePath();
        }
        faqs = List.copyOf(parsed);
    }

    private synchronized void loadDocs() {
        if (docPath != null) {
            return;
        }
        Path path = resolve(explicitDocPath, "qa.docs.file", "QA_DOCS_FILE", DOC_CANDIDATES);
        List<KnowledgeEntry> parsed = new ArrayList<>();
        if (Files.exists(path)) {
            try {
                for (String line : Files.readAllLines(path, StandardCharsets.UTF_8)) {
                    KnowledgeEntry entry = parseDoc(line);
                    if (entry != null) {
                        parsed.add(entry);
                    }
                }
            } catch (IOException ex) {
                parsed = new ArrayList<>();
            }
            docPath = path.toAbsolutePath();
        }
        docs = List.copyOf(parsed);
    }

    /** 解析一行 FAQ：编号|问法|标准答案|分类|生效时间|启用。 */
    private static FaqEntry parseFaq(String line) {
        String text = line == null ? "" : line.trim();
        if (text.isEmpty() || text.startsWith("#")) {
            return null;
        }
        List<String> fields = RecordCodec.split(text);
        if (fields.size() < 6) {
            return null;
        }
        String id = fields.get(0).trim();
        String question = fields.get(1).trim();
        String answer = fields.get(2).trim();
        if (id.isEmpty() || question.isEmpty() || answer.isEmpty()) {
            return null;
        }
        return new FaqEntry(id, question, answer, categoryOf(fields.get(3)),
                fields.get(4).trim(), Boolean.parseBoolean(fields.get(5).trim()));
    }

    /** 解析一行文档：编号|标题|分类|录入方式|文件名|来源链接|生效时间|启用|正文。 */
    private static KnowledgeEntry parseDoc(String line) {
        String text = line == null ? "" : line.trim();
        if (text.isEmpty() || text.startsWith("#")) {
            return null;
        }
        List<String> fields = RecordCodec.split(text);
        if (fields.size() < 9) {
            return null;
        }
        String id = fields.get(0).trim();
        String title = fields.get(1).trim();
        if (id.isEmpty() || title.isEmpty()) {
            return null;
        }
        return new KnowledgeEntry(id, title, categoryOf(fields.get(2)), typeOf(fields.get(3)),
                emptyToNull(fields.get(4)), emptyToNull(fields.get(5)), emptyToNull(fields.get(8)),
                fields.get(6).trim(), Boolean.parseBoolean(fields.get(7).trim()));
    }

    /** 回写 FAQ 文件（UTF-8、LF、表头注释）。 */
    private void persistFaqs() {
        Path path = faqPath != null ? faqPath : resolve(explicitFaqPath, "qa.faq.file", "QA_FAQ_FILE", FAQ_CANDIDATES);
        faqPath = path.toAbsolutePath();
        StringBuilder sb = new StringBuilder();
        for (String line : FAQ_HEADER) {
            sb.append(line).append('\n');
        }
        for (FaqEntry entry : faqs) {
            sb.append(entry.faqId()).append('|')
                    .append(RecordCodec.escape(entry.question())).append('|')
                    .append(RecordCodec.escape(entry.answer())).append('|')
                    .append(entry.category()).append('|')
                    .append(entry.effectiveAt()).append('|')
                    .append(entry.enabled()).append('\n');
        }
        write(path, sb.toString(), "FAQ 库");
    }

    /** 回写文档文件（UTF-8、LF、表头注释）。 */
    private void persistDocs() {
        Path path = docPath != null ? docPath : resolve(explicitDocPath, "qa.docs.file", "QA_DOCS_FILE", DOC_CANDIDATES);
        docPath = path.toAbsolutePath();
        StringBuilder sb = new StringBuilder();
        for (String line : DOC_HEADER) {
            sb.append(line).append('\n');
        }
        for (KnowledgeEntry entry : docs) {
            sb.append(entry.docId()).append('|')
                    .append(RecordCodec.escape(entry.title())).append('|')
                    .append(entry.category()).append('|')
                    .append(entry.sourceType()).append('|')
                    .append(RecordCodec.escape(entry.fileName())).append('|')
                    .append(RecordCodec.escape(entry.sourceUrl())).append('|')
                    .append(entry.effectiveAt()).append('|')
                    .append(entry.enabled()).append('|')
                    .append(RecordCodec.escape(entry.content())).append('\n');
        }
        write(path, sb.toString(), "知识文档");
    }

    private void write(Path path, String content, String label) {
        try {
            Path parent = path.getParent();
            if (parent != null) {
                Files.createDirectories(parent);
            }
            Files.writeString(path, content, StandardCharsets.UTF_8);
        } catch (IOException ex) {
            throw new IllegalStateException(label + "写入失败：" + path, ex);
        }
    }

    /** 定位文件：显式路径 → 系统属性 → 环境变量 → 候选路径。 */
    private static Path resolve(Path explicit, String property, String env, List<String> candidates) {
        if (explicit != null) {
            return explicit;
        }
        String configured = System.getProperty(property);
        if (configured == null || configured.isEmpty()) {
            configured = System.getenv(env);
        }
        if (configured != null && !configured.isEmpty()) {
            return Paths.get(configured);
        }
        for (String candidate : candidates) {
            Path path = Paths.get(candidate);
            if (Files.exists(path)) {
                return path;
            }
        }
        return Paths.get(candidates.get(0));
    }

    // ---------------------------------------------------------------- 归一化

    /** 问法归一化键：去空白与常见标点、统一小写，用于重复校验。 */
    private static List<String> keysOf(String questions) {
        List<String> keys = new ArrayList<>();
        for (String part : questions.split("[;；]")) {
            String key = part.replaceAll("[\\s？?。！!，,、~:：\"'（）()\\[\\]]+", "").toLowerCase(Locale.ROOT);
            if (!key.isEmpty() && !keys.contains(key)) {
                keys.add(key);
            }
        }
        return keys;
    }

    private static String categoryOf(String category) {
        return category == null || category.isBlank() ? FaqEntry.DEFAULT_CATEGORY : category.trim();
    }

    private static String typeOf(String sourceType) {
        return KnowledgeEntry.TYPE_FILE.equalsIgnoreCase(sourceType == null ? "" : sourceType.trim())
                ? KnowledgeEntry.TYPE_FILE : KnowledgeEntry.TYPE_MANUAL;
    }

    /** 生效时间校验：空串或 yyyy-MM-dd。 */
    private static String normalizeDate(String effectiveAt) {
        String text = effectiveAt == null ? "" : effectiveAt.trim();
        if (text.isEmpty()) {
            return "";
        }
        try {
            return LocalDate.parse(text).toString();
        } catch (DateTimeParseException ex) {
            throw new IllegalArgumentException("生效时间格式应为 yyyy-MM-dd：" + text);
        }
    }

    private static String emptyToNull(String text) {
        return text == null || text.isBlank() ? null : text.trim();
    }

    private String newId(String prefix) {
        return prefix + "-" + Long.toString(System.currentTimeMillis(), 36) + "-" + sequence.incrementAndGet();
    }
}

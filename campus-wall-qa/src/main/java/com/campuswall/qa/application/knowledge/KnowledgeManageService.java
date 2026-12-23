package com.campuswall.qa.application.knowledge;

import com.campuswall.qa.domain.model.Chunk;
import com.campuswall.qa.domain.model.FaqEntry;
import com.campuswall.qa.domain.model.KnowledgeEntry;
import com.campuswall.qa.domain.repository.ChunkIndex;
import com.campuswall.qa.domain.repository.ChunkRepository;
import com.campuswall.qa.domain.repository.KnowledgeRepository;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

/**
 * 知识库管理服务（SC 模块 2.2 知识索引 + 管理后台「知识库管理」）。
 *
 * <p>职责：FAQ 与知识文档的增删改查、文档变更后的检索索引重建。
 * 文档切片写入 {@link ChunkRepository} 的「管理端维护」分区，并整体重建向量索引，
 * 保证新增通知即时可检索、下架的旧通知不再命中。</p>
 */
public class KnowledgeManageService {

    /** 单个切片的目标长度（字符）：兼顾检索精度与 Prompt 注入量。 */
    private static final int CHUNK_SIZE = 400;

    private KnowledgeRepository repository;
    private ChunkRepository chunkRepository;
    private ChunkIndex chunkIndex;

    // ---------------------------------------------------------------- FAQ

    /** FAQ 全量列表（含停用与待生效）。 */
    public List<FaqEntry> listFaqs() {
        return repository == null ? List.of() : repository.listFaqs();
    }

    /** 新增或更新一条 FAQ（保存即命中，无需重建索引）。 */
    public FaqEntry saveFaq(FaqEntry entry) {
        if (repository == null) {
            throw new IllegalStateException("知识库仓储未装配");
        }
        return repository.saveFaq(entry);
    }

    /** 删除一条 FAQ。 */
    public boolean removeFaq(String faqId) {
        return repository != null && repository.removeFaq(faqId);
    }

    // ---------------------------------------------------------------- 文档

    /** 知识文档全量列表（含停用与待生效）。 */
    public List<KnowledgeEntry> listDocs() {
        return repository == null ? List.of() : repository.listDocs();
    }

    /** 新增或更新一份文档，保存后立即重建索引。 */
    public KnowledgeEntry saveDoc(KnowledgeEntry entry) {
        if (repository == null) {
            throw new IllegalStateException("知识库仓储未装配");
        }
        KnowledgeEntry saved = repository.saveDoc(entry);
        rebuildIndex();
        return saved;
    }

    /** 下架（删除）一份文档，删除后立即重建索引。 */
    public boolean removeDoc(String docId) {
        if (repository == null || !repository.removeDoc(docId)) {
            return false;
        }
        rebuildIndex();
        return true;
    }

    // ---------------------------------------------------------------- 索引

    /**
     * 重建管理端维护的知识切片并刷新向量索引。
     *
     * @return 重建结果摘要（含切片条数），供管理端与启动日志展示
     */
    public String rebuildIndex() {
        if (chunkRepository == null) {
            return "索引重建跳过：切片仓储未装配";
        }
        List<Chunk> chunks = buildChunks(listDocs());
        chunkRepository.replaceManaged(chunks);
        if (chunkIndex != null) {
            chunkIndex.upsert(chunkRepository.findAll());
        }
        return "索引重建完成：新增 / 更新切片 " + chunks.size() + " 条";
    }

    /** 当前管理端维护的切片条数（页面展示用）。 */
    public int managedChunkCount() {
        return buildChunks(listDocs()).size();
    }

    /** 文档 → 切片：仅启用、已生效且有正文的文档参与索引。 */
    private List<Chunk> buildChunks(List<KnowledgeEntry> docs) {
        LocalDate today = LocalDate.now();
        List<Chunk> chunks = new ArrayList<>();
        for (KnowledgeEntry doc : docs) {
            if (!doc.indexableOn(today)) {
                continue;
            }
            List<String> pieces = split(doc.content());
            for (int i = 0; i < pieces.size(); i++) {
                String chunkId = doc.docId() + "#" + (i + 1);
                Chunk chunk = new Chunk(chunkId, chunkId, pieces.get(i), null);
                chunk.setTitle(doc.title());
                chunk.setSourceType("KNOWLEDGE");
                chunk.setSourceUrl(doc.sourceUrl() == null || doc.sourceUrl().isBlank()
                        ? "campus-knowledge/" + doc.docId() : doc.sourceUrl());
                chunks.add(chunk);
            }
        }
        return chunks;
    }

    /** 按行聚合切分：优先整行入片，超长行再按长度硬切，避免切片跨段落丢语义。 */
    private static List<String> split(String content) {
        List<String> pieces = new ArrayList<>();
        StringBuilder current = new StringBuilder();
        for (String raw : content.split("\n")) {
            String line = raw.trim();
            if (line.isEmpty()) {
                continue;
            }
            while (line.length() > CHUNK_SIZE) {
                if (current.length() > 0) {
                    pieces.add(current.toString());
                    current.setLength(0);
                }
                pieces.add(line.substring(0, CHUNK_SIZE));
                line = line.substring(CHUNK_SIZE);
            }
            if (line.isEmpty()) {
                continue;
            }
            if (current.length() > 0 && current.length() + line.length() + 1 > CHUNK_SIZE) {
                pieces.add(current.toString());
                current.setLength(0);
            }
            if (current.length() > 0) {
                current.append('\n');
            }
            current.append(line);
        }
        if (current.length() > 0) {
            pieces.add(current.toString());
        }
        return pieces;
    }

    public void setRepository(KnowledgeRepository repository) {
        this.repository = repository;
    }

    public void setChunkRepository(ChunkRepository chunkRepository) {
        this.chunkRepository = chunkRepository;
    }

    public void setChunkIndex(ChunkIndex chunkIndex) {
        this.chunkIndex = chunkIndex;
    }
}

package com.campuswall.qa.domain.repository;

import com.campuswall.qa.domain.model.Chunk;

import java.util.List;

/**
 * D3 知识库与向量索引 的仓储接口（PostgreSQL + pgvector）。
 * 对应数据流 F11 检索请求、F12 候选文档集。
 */
public interface ChunkRepository {

    /** 向量召回 Top-2K（P3.3 混合检索的向量支路）。 */
    List<Chunk> searchByVector(float[] queryVector, int topK);

    /** 关键词召回 Top-K（P3.3 混合检索的关键词支路）。 */
    List<Chunk> searchByKeyword(String rewrittenText, int topK);

    void saveAll(List<Chunk> chunks);

    /**
     * 全量替换「管理端维护」的知识切片（启动时播种的基础语料不受影响）。
     * <p>文档新增 / 编辑 / 下架后由应用层调用，保证检索视图与知识库一致。</p>
     */
    void replaceManaged(List<Chunk> chunks);

    /** 当前全部切片（基础语料 + 管理端维护），用于整体重建向量索引。 */
    List<Chunk> findAll();

    long countByIndexVersion(String indexVersion);
}

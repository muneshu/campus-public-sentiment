package com.campuswall.qa.domain.repository;

import com.campuswall.qa.domain.model.Chunk;

import java.util.List;

/**
 * 向量索引写入端口（DFD 加工 P4 建索引）。
 *
 * <p>应用层重建知识索引时只依赖本端口，由基础设施层的向量索引实现（VectorIndex）承接，
 * 保持 api → application → domain 不反向依赖 infrastructure（CS-09）。</p>
 */
public interface ChunkIndex {

    /** 写入切片向量；传入空列表表示清空索引。 */
    void upsert(List<Chunk> chunks);
}

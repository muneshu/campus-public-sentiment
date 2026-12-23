package com.campuswall.qa.domain.repository;

import com.campuswall.qa.domain.model.FaqEntry;
import com.campuswall.qa.domain.model.KnowledgeEntry;

import java.util.List;

/**
 * 知识库仓储（D3 知识库的管理视图）。
 *
 * <p>承载管理后台维护的两类知识：FAQ 问答对与知识文档。数据落文件（{@code config/faq-library.txt}
 * 与 {@code config/knowledge-docs.txt}），保存即生效；文档变更后由应用层重建检索索引。</p>
 */
public interface KnowledgeRepository {

    /** FAQ 全量列表（含停用与待生效条目，供管理端维护）。 */
    List<FaqEntry> listFaqs();

    /** 新增或更新一条 FAQ（faqId 为空视为新增），返回落库后的条目。 */
    FaqEntry saveFaq(FaqEntry entry);

    /** 删除一条 FAQ，返回是否命中。 */
    boolean removeFaq(String faqId);

    /** 知识文档全量列表（含停用与待生效条目）。 */
    List<KnowledgeEntry> listDocs();

    /** 新增或更新一份文档（docId 为空视为新增），返回落库后的条目。 */
    KnowledgeEntry saveDoc(KnowledgeEntry entry);

    /** 删除一份文档（下架），返回是否命中。 */
    boolean removeDoc(String docId);
}

package com.campuswall.qa.domain.model;

import java.util.List;

/**
 * 知识缺口（运营看板聚合结果，实时计算不落盘）。
 * <p>由兜底回答、低置信、转人工与用户点踩等信号聚类而来，用于指导 FAQ 补充。</p>
 *
 * @param clusterId     聚类标识（按代表问法归一化文本生成，便于页面定位）
 * @param question      代表问法（簇内出现频次最高且长度最短的原始问法）
 * @param count         簇内信号条数（同一问答只计一次）
 * @param negativeCount 其中来自用户负反馈的条数
 * @param lastSeen      最近一次出现时间（yyyy-MM-dd HH:mm）
 * @param samples       示例问法（去重后最多 3 条，用于人工判断聚类是否合理）
 * @param category      建议知识分类（教务 / 后勤 / 图书馆 / 奖助 / 校园墙规则 / 其他）
 * @param score         排序分：0.6×频次归一 + 0.3×负反馈率 + 0.1×时间衰减
 */
public record KnowledgeGap(
        String clusterId,
        String question,
        int count,
        int negativeCount,
        String lastSeen,
        List<String> samples,
        String category,
        double score) {
}

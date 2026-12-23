package com.campuswall.qa.application.pipeline;

import com.campuswall.qa.domain.model.Chunk;
import com.campuswall.qa.domain.model.Message;
import com.campuswall.qa.domain.model.Question;

import java.util.List;

/**
 * Prompt 组装（SC 2.1.3 / HIPO IPO-2.1.3 / DFD 加工 P3.4、数据流 F9）。
 * 职责：截断候选切片、拼接历史上下文、注入引用模板与安全约束。
 */
public class PromptAssembler {

    /** 引用模板标识（类图 PromptBuilder.templateId）。 */
    private final String templateId;

    public PromptAssembler(String templateId) {
        this.templateId = templateId;
    }

    /**
     * 组装最终 Prompt。
     *
     * @param question 改写后的问题
     * @param chunks   候选切片（F12）
     * @param history  历史上下文（F4）
     */
    public String build(Question question, List<Chunk> chunks, List<Message> history) {
        StringBuilder prompt = new StringBuilder(1024);
        // TODO P3.4：按 token 预算截断 chunks 与 history
        prompt.append("[安全约束] 优先依据下列校园墙公开内容作答；片段不足时可补充公开常识，")
                .append("但须单独说明“以下为通用说明，非校园墙资料”，且不得编造学校精确数据。\n");
        prompt.append("[引用模板] ").append(templateId).append("：每条结论后标注 [post_id]\n");

        prompt.append("[对话历史]\n");
        for (Message message : history) {
            prompt.append(message.render()).append('\n');
        }

        prompt.append("[知识片段]\n");
        for (Chunk chunk : chunks) {
            prompt.append('<').append(chunk.getChunkId()).append("> ")
                    .append(chunk.getText()).append('\n');
        }

        prompt.append("[问题] ").append(question.getRewritten());
        return prompt.toString();
    }

    /**
     * 组装「知识库未命中」时的通用 Prompt：不带知识片段，允许模型基于公开常识作答，
     * 但要求对学校具体数据与规定保守表述，输出由编排层标注“仅供参考”。
     *
     * @param question 改写后的问题
     * @param history  历史上下文（F4）
     */
    public String buildGeneral(Question question, List<Message> history) {
        StringBuilder prompt = new StringBuilder(512);
        prompt.append("[无知识库依据] 校园墙公开资料未收录该问题。\n");
        prompt.append("[安全约束] 可基于公开常识简要回答；涉及学校具体规定、金额、时间、面积等，")
                .append("用“约”“以学校官方发布为准”表述，不得编造精确数据。\n");
        prompt.append("[对话历史]\n");
        for (Message message : history) {
            prompt.append(message.render()).append('\n');
        }
        prompt.append("[问题] ").append(question.getRewritten());
        return prompt.toString();
    }

    public String getTemplateId() {
        return templateId;
    }
}

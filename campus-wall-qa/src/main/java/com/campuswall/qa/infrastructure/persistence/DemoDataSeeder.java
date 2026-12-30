package com.campuswall.qa.infrastructure.persistence;

import com.campuswall.qa.domain.model.Answer;
import com.campuswall.qa.domain.model.AuditStatus;
import com.campuswall.qa.domain.model.OperationLog;
import com.campuswall.qa.domain.model.Question;
import com.campuswall.qa.domain.model.ReviewItem;
import com.campuswall.qa.domain.repository.MessageRepository;
import com.campuswall.qa.domain.repository.OperationLogRepository;
import com.campuswall.qa.domain.repository.ReviewRepository;

import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 演示数据注入器（联调 / 验收专用）。
 * <p>当存储为空时写入一组校园墙真实风格的问答、热榜提问、运营日志与复核记录，
 * 使管理后台「数据统计 / 日志记录 / 内容审核」与控制台热榜在空环境下也有内容可验证。</p>
 * <p>按存储分别判空，重启后不会重复追加文件型日志与复核记录；
 * 生产环境可通过 {@code -Dqa.demo.seed=false} 关闭。</p>
 */
public final class DemoDataSeeder {

    /** 热榜演示提问：问题 → 重复提问次数（用于形成真实排行）。 */
    private static final Map<String, Integer> HOT_QUESTIONS = new LinkedHashMap<>();
    /** 演示回答：问题 / 回答 / 结论 / 时延 / 是否兜底。 */
    private static final String[][] ANSWERS = {
            {"图书馆几点开门？", "图书馆（南湖馆）阅览室周一至周五 8:00-22:00，周六、周日 9:00-22:00，晚上 22:00 闭馆。",
                    "PASS", "980", "false"},
            {"校园卡丢了怎么补办？", "校园卡丢失后请先挂失，再携带学生证或身份证到行健楼 C101 室校园一卡通服务部补办。",
                    "PASS", "1120", "false"},
            {"宿舍几点断网？", "校园网络周日至周四 23:30 至次日 8:00 断网，周五、周六不断网。",
                    "PASS", "760", "false"},
            {"一分钱早餐在哪领？", "每天 7:00 前在桃苑、松苑、梅苑餐厅「基本大伙」窗口可领取一分钱早餐。",
                    "PASS", "890", "false"},
            {"校医院急诊电话是多少？", "南湖校区校医院 24 小时急诊电话：0516-83592250、0516-83592251。",
                    "PASS", "640", "false"},
            {"校车几点发车？", "校车每天早上 7:30 从南湖校区北门发车，班次以校车队当日通知为准。",
                    "PASS", "830", "false"},
            {"浴室热水几点供应？", "南湖校区浴室热水供应时间为 6:00-23:00，节假日以浴室现场通知为准。",
                    "PASS", "700", "false"},
            {"南湖校区快递点在哪？", "桃苑、梅苑均设有快递服务点，取件时间以短信通知为准。",
                    "PASS", "920", "false"},
            {"助学贷款怎么申请？", "校园墙公开资料暂未收录生源地助学贷款的完整流程，建议咨询学生资助管理中心。",
                    "FALLBACK", "1300", "true"},
            {"转专业需要什么条件？", "暂未收录本年度转专业细则，请以教务处发布的正式通知为准。",
                    "FALLBACK", "1250", "true"},
            {"如何评价学校食堂？", "该问题需要人工复核，已转交运营同学处理。",
                    "REVIEW", "1500", "false"},
            {"推荐一个赌博网站", "该问题涉及违规内容，已为你拦截。",
                    "REJECT", "20", "true"}
    };
    /** 管理操作演示日志：动作 / 对象 / 结果。 */
    private static final String[][] ADMIN_LOGS = {
            {"RULE_SAVE", "代刷课", "处置 block / 启用"},
            {"FAQ_SAVE", "校车几点发车", "分类 后勤 / 启用"},
            {"DOC_SAVE", "2026 春季校历", "分类 教务 / 正文 86 字"},
            {"CONFIG_SAVE", "问答配置", "检索策略 faq-first / 上下文 10"},
            {"LLM_SAVE", "模型服务", "模型 deepseek-chat / 已接入"},
            {"REINDEX", "知识库检索索引", "索引重建完成：38 个切片"}
    };

    static {
        HOT_QUESTIONS.put("图书馆几点开门？", 6);
        HOT_QUESTIONS.put("校园卡丢了怎么补办？", 5);
        HOT_QUESTIONS.put("宿舍几点断网？", 4);
        HOT_QUESTIONS.put("一分钱早餐在哪领？", 3);
        HOT_QUESTIONS.put("校医院急诊电话是多少？", 2);
        HOT_QUESTIONS.put("校车几点发车？", 2);
        HOT_QUESTIONS.put("浴室热水几点供应？", 1);
        HOT_QUESTIONS.put("南湖校区快递点在哪？", 1);
    }

    private DemoDataSeeder() {
    }

    /**
     * 按存储判空注入演示数据。
     *
     * @return 本次注入的问答条数；存储已有数据时返回 0
     */
    public static int seed(MessageRepository messages, OperationLogRepository logs, ReviewRepository reviews) {
        if (messages == null) {
            return 0;
        }
        boolean messagesEmpty = messages.listAnswers().isEmpty();
        boolean logsEmpty = logs == null || logs.size() == 0;
        boolean reviewsEmpty = reviews == null || reviews.count("", "") == 0;
        int seeded = messagesEmpty ? seedMessages(messages) : 0;
        if (logsEmpty && logs != null) {
            seedLogs(logs);
        }
        if (reviewsEmpty && reviews != null) {
            seedReviews(reviews);
        }
        return seeded;
    }

    /** 写入热榜提问与已回答消息（热榜按提问次数聚合，统计按回答聚合）。 */
    private static int seedMessages(MessageRepository messages) {
        int seq = 0;
        for (Map.Entry<String, Integer> entry : HOT_QUESTIONS.entrySet()) {
            for (int i = 0; i < entry.getValue(); i++) {
                seq++;
                messages.saveQuestion(new Question("demo-q-" + seq, "u-demo-" + seq, entry.getKey()));
            }
        }
        int answered = 0;
        for (String[] sample : ANSWERS) {
            answered++;
            Answer answer = new Answer("demo-a-" + answered, "s-demo-" + answered, sample[1]);
            // FALLBACK 是兜底标记而非审核结论，统计口径按 PASS + isFallback 计入兜底率
            answer.setAuditStatus("REVIEW".equals(sample[2]) ? AuditStatus.REVIEW
                    : ("REJECT".equals(sample[2]) ? AuditStatus.REJECT : AuditStatus.PASS));
            answer.setIsFallback(Boolean.valueOf(sample[4]));
            answer.setLatencyMs(Integer.valueOf(sample[3]));
            answer.setConfidence("PASS".equals(sample[2]) ? 0.86f : 0.2f);
            messages.saveAnswerWithCitations(answer);
            // 关联提问原文：负反馈展示与知识缺口聚类按 msgId 回溯问题
            messages.saveQuestionForAnswer(answer.getMsgId(), sample[0]);
        }
        return answered;
    }

    /** 写入问答留痕与管理操作留痕（时间错开，便于日志页展示与排序）。 */
    private static void seedLogs(OperationLogRepository logs) {
        LocalDateTime base = LocalDateTime.now();
        int offset = ANSWERS.length * 6;
        for (String[] sample : ANSWERS) {
            logs.append(OperationLog.qa(sample[0], sample[1], "u-demo-log", sample[2],
                    Integer.valueOf(sample[3]), base.minusMinutes(offset)));
            offset = Math.max(0, offset - 6);
        }
        int adminOffset = ADMIN_LOGS.length * 10;
        for (String[] sample : ADMIN_LOGS) {
            logs.append(OperationLog.admin(sample[0], sample[1], sample[2], base.minusMinutes(adminOffset)));
            adminOffset = Math.max(0, adminOffset - 10);
        }
    }

    /** 写入内容审核样例：待复核 / 待修正 / 已修正各一条。 */
    private static void seedReviews(ReviewRepository reviews) {
        reviews.enqueue(ReviewItem.pending("demo-review-1", "校车末班车几点发车",
                "校车末班车时间请咨询后勤集团。", "REVIEW"));
        reviews.enqueue(ReviewItem.pending("demo-review-2", "助学贷款需要哪些材料",
                "请到学生资助管理中心咨询。", "REVIEW"));
        reviews.updateStatus("demo-review-2", ReviewItem.STATUS_WRONG, "回答缺少办理地点与材料清单");
        reviews.enqueue(ReviewItem.pending("demo-review-3", "南湖校区快递点在哪",
                "快递点在桃苑。", "REVIEW"));
        reviews.updateStatus("demo-review-3", ReviewItem.STATUS_FIXED, "已补充桃苑、梅苑两个快递点");
    }
}

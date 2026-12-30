package com.campuswall.qa.application.qa;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 多轮会话上下文（C1 基础多轮）。
 * <p>按 sessionId 维护最近 6 轮问答（问题原文 + 回答摘要），30 分钟无交互自动过期；
 * 上下文仅用于指代补全后的检索与提示词，<b>不改变审核口径</b>，每次提问仍独立审核。</p>
 * <p>一期采用进程内存储，重启丢失可接受；后续可替换为持久化会话仓储。</p>
 */
public class ConversationService {

    /** 保留的最近轮数。 */
    public static final int MAX_TURNS = 6;
    /** 会话过期时间：30 分钟。 */
    public static final long TTL_MILLIS = 30L * 60 * 1000;
    /** 回答摘要保留字数。 */
    private static final int ANSWER_SUMMARY_LIMIT = 200;
    /** 短问题阈值：不超过该长度视为追问（如「在哪」「几点」），更长的完整问句不拼接上一轮。 */
    private static final int SHORT_QUESTION_LENGTH = 4;
    /** 指代词：命中即认为需要拼接上一轮问题。 */
    private static final List<String> ANAPHORA = List.of(
            "它", "这个", "那个", "那里", "这里", "这儿", "刚才", "上面", "前面", "那么", "呢");

    /** sessionId → 最近若干轮问答。 */
    private final Map<String, List<Turn>> sessions = new ConcurrentHashMap<>();

    /**
     * 指代补全：命中指代词或问题过短时，把上一轮问题拼到检索问句前。
     *
     * @return 用于检索与提示词的问题文本；无上下文或无需补全时原样返回
     */
    public String contextualQuery(String sessionId, String question) {
        if (sessionId == null || question == null || question.isBlank() || !needsContext(question)) {
            return question;
        }
        Turn last = lastTurn(sessionId);
        if (last == null) {
            return question;
        }
        return last.question() + " " + question.trim();
    }

    /** 记录一轮问答（回答只保留摘要，控制内存占用）。 */
    public void remember(String sessionId, String question, String answer) {
        if (sessionId == null || question == null || question.isBlank()) {
            return;
        }
        List<Turn> turns = sessions.computeIfAbsent(sessionId, key -> new ArrayList<>());
        synchronized (turns) {
            prune(turns);
            turns.add(new Turn(question.trim(), summaryOf(answer), System.currentTimeMillis()));
            while (turns.size() > MAX_TURNS) {
                turns.remove(0);
            }
        }
    }

    /** 清空会话上下文（测试与隐私清理使用）。 */
    public void clear(String sessionId) {
        if (sessionId != null) {
            sessions.remove(sessionId);
        }
    }

    /** 当前有效轮数（超过 30 分钟的轮次已剔除）。 */
    public int turnCount(String sessionId) {
        List<Turn> turns = sessionId == null ? null : sessions.get(sessionId);
        if (turns == null) {
            return 0;
        }
        synchronized (turns) {
            prune(turns);
            return turns.size();
        }
    }

    /** 是否需要上下文补全：命中指代词或问题过短。 */
    public static boolean needsContext(String question) {
        if (question == null) {
            return false;
        }
        String text = question.trim();
        if (text.isEmpty()) {
            return false;
        }
        for (String word : ANAPHORA) {
            if (text.contains(word)) {
                return true;
            }
        }
        return text.length() <= SHORT_QUESTION_LENGTH;
    }

    private Turn lastTurn(String sessionId) {
        List<Turn> turns = sessions.get(sessionId);
        if (turns == null) {
            return null;
        }
        synchronized (turns) {
            prune(turns);
            return turns.isEmpty() ? null : turns.get(turns.size() - 1);
        }
    }

    /** 剔除超过 30 分钟的轮次。 */
    private static void prune(List<Turn> turns) {
        long now = System.currentTimeMillis();
        turns.removeIf(turn -> now - turn.at() > TTL_MILLIS);
    }

    private static String summaryOf(String answer) {
        if (answer == null) {
            return "";
        }
        String text = answer.replace('\n', ' ').replace('\r', ' ').trim();
        return text.length() <= ANSWER_SUMMARY_LIMIT ? text : text.substring(0, ANSWER_SUMMARY_LIMIT);
    }

    /** 单轮问答（提问原文 + 回答摘要 + 时间戳）。 */
    private record Turn(String question, String answer, long at) {
    }
}

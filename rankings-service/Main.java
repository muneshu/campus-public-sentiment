import common.Common;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** 热榜子系统：三档时间窗、话题榜、区域榜和热度分级。 */
public class Main {
    private static final List<Post> POSTS = new ArrayList<>();
    private static final BufferedReader INPUT = new BufferedReader(
            new InputStreamReader(System.in, StandardCharsets.UTF_8));

    private static class Post {
        private final int id;
        private final String zone;
        private final String content;
        private final int likeCount;
        private final int commentCount;
        private final int shareCount;
        private final long createdAt;

        private Post(int id, String zone, String content, int likeCount,
                     int commentCount, int shareCount, long createdAt) {
            this.id = id;
            this.zone = zone;
            this.content = content;
            this.likeCount = likeCount;
            this.commentCount = commentCount;
            this.shareCount = shareCount;
            this.createdAt = createdAt;
        }
    }

    /** 与信息流子系统保持同一热度计算口径。 */
    private static double hotScore(Post post) {
        double ageHours = Math.max(0, (Common.nowMs() - post.createdAt) / 3_600_000.0);
        return (post.likeCount + 3.0 * post.commentCount + 5.0 * post.shareCount + 1.0)
                / Math.pow(ageHours + 2.0, 0.8);
    }

    private static void seed() {
        long now = Common.nowMs();
        String[] zones = {"宿舍区", "教学区", "食堂区", "操场区"};
        for (int i = 1; i <= 25; i++) {
            double ageHours = i <= 5 ? i * 0.2 : (i <= 15 ? i * 2.0 : i * 5.0);
            String content = switch (i % 3) {
                case 0 -> "期末复习图书馆占座讨论";
                case 1 -> "食堂新开窗口试吃反馈";
                default -> "操场夜跑社团招募";
            };
            POSTS.add(new Post(i, zones[i % 4], content,
                    (i * 11) % 80, (i * 5) % 20, (i * 2) % 10,
                    now - (long) (ageHours * 3_600_000)));
        }
    }

    /** 分级同时考虑当前榜单最大值和绝对热度阈值。 */
    private static String levelOf(double score, double maxScore) {
        if (maxScore > 0 && score / maxScore >= 0.8 && score >= 30.0) {
            return "爆";
        }
        if (score >= 15.0) {
            return "热";
        }
        if (score >= 5.0) {
            return "温";
        }
        return "冷";
    }

    private static List<Post> filterByWindow(int windowHours) {
        long since = Common.nowMs() - windowHours * 3_600_000L;
        List<Post> result = new ArrayList<>();
        for (Post post : POSTS) {
            if (post.createdAt >= since) {
                result.add(post);
            }
        }
        return result;
    }

    private static void addTopicHeat(Map<String, Double> topics, String keyword,
                                     String topic, Post post) {
        if (post.content.contains(keyword)) {
            topics.merge(topic, hotScore(post), Double::sum);
        }
    }

    private static void showTopicRanking(List<Post> list) {
        Map<String, Double> topics = new HashMap<>();
        for (Post post : list) {
            addTopicHeat(topics, "图书馆", "图书馆占座", post);
            addTopicHeat(topics, "食堂", "食堂新窗口", post);
            addTopicHeat(topics, "操场", "夜跑社团", post);
        }
        System.out.println("\n【话题榜】");
        printHeatRanking(topics);
    }

    private static void showZoneRanking(List<Post> list) {
        Map<String, Double> zones = new HashMap<>();
        for (Post post : list) {
            zones.merge(post.zone, hotScore(post), Double::sum);
        }
        System.out.println("\n【区域榜】");
        printHeatRanking(zones);
    }

    private static void printHeatRanking(Map<String, Double> heatByName) {
        List<Map.Entry<String, Double>> rows = new ArrayList<>(heatByName.entrySet());
        rows.sort(Map.Entry.<String, Double>comparingByValue(Comparator.reverseOrder()));
        double maxScore = rows.isEmpty() ? 0 : rows.get(0).getValue();
        int rank = 1;
        for (Map.Entry<String, Double> row : rows) {
            System.out.printf("  %d. %s  热度=%.2f  [%s]%n",
                    rank++, row.getKey(), row.getValue(), levelOf(row.getValue(), maxScore));
        }
    }

    private static void showHotPosts(List<Post> list) {
        List<Post> sorted = new ArrayList<>(list);
        sorted.sort(Comparator.comparingDouble(Main::hotScore).reversed());
        int count = Math.min(10, sorted.size());
        double maxScore = sorted.isEmpty() ? 0 : hotScore(sorted.get(0));
        System.out.println("\n【热榜 Top" + count + "】");
        for (int i = 0; i < count; i++) {
            Post post = sorted.get(i);
            double score = hotScore(post);
            System.out.printf("  %d. [#%d] %s  热度=%.2f  [%s]%n    %s%n",
                    i + 1, post.id, post.zone, score, levelOf(score, maxScore), post.content);
        }
    }

    public static void main(String[] args) throws IOException {
        seed();
        System.out.println("===== rankings-service 热榜子系统 =====");
        System.out.println("已载入 " + POSTS.size() + " 条种子动态\n");
        while (true) {
            System.out.print("\n--- 选择时间窗 ---\n"
                    + "1. 近 1 小时\n2. 近 12 小时\n3. 近 24 小时\n0. 退出\n> ");
            String choice = INPUT.readLine();
            if (choice == null || "0".equals(choice)) {
                System.out.println("再见");
                return;
            }
            int window = switch (choice) {
                case "1" -> 1;
                case "2" -> 12;
                case "3" -> 24;
                default -> 0;
            };
            if (window == 0) {
                System.out.println("无效选项");
                continue;
            }
            List<Post> list = filterByWindow(window);
            System.out.println("\n========== 近 " + window + " 小时（共 " + list.size() + " 条）==========");
            showTopicRanking(list);
            showZoneRanking(list);
            showHotPosts(list);
        }
    }
}

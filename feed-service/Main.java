import common.Common;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/** 信息流子系统：双排序、分页、发帖、点赞、评论与分享。 */
public class Main {
    private static final int PAGE_SIZE = 5;
    private static final List<Post> POSTS = new ArrayList<>();
    private static final BufferedReader INPUT = new BufferedReader(
            new InputStreamReader(System.in, StandardCharsets.UTF_8));

    private static class Post {
        private final int id;
        private final String author;
        private final String zone;
        private final String content;
        private int likeCount;
        private int commentCount;
        private int shareCount;
        private final long createdAt;

        private Post(int id, String author, String zone, String content,
                     int likeCount, int commentCount, int shareCount, long createdAt) {
            this.id = id;
            this.author = author;
            this.zone = zone;
            this.content = content;
            this.likeCount = likeCount;
            this.commentCount = commentCount;
            this.shareCount = shareCount;
            this.createdAt = createdAt;
        }
    }

    /** 与热榜子系统保持同一热度计算口径。 */
    private static double hotScore(Post post) {
        double ageHours = Math.max(0, (Common.nowMs() - post.createdAt) / 3_600_000.0);
        return (post.likeCount + 3.0 * post.commentCount + 5.0 * post.shareCount + 1.0)
                / Math.pow(ageHours + 2.0, 0.8);
    }

    private static void seed() {
        long now = Common.nowMs();
        String[] zones = {"宿舍区", "教学区", "食堂区", "操场区"};
        for (int i = 1; i <= 25; i++) {
            POSTS.add(new Post(i, "用户" + i, zones[i % 4],
                    "这是第 " + i + " 条校园动态，用于演示信息流分页与排序。",
                    (i * 7) % 50, (i * 3) % 10, i % 5,
                    now - i * 3_600_000L));
        }
    }

    private static String prompt(String tip) throws IOException {
        System.out.print(tip);
        String line = INPUT.readLine();
        return line == null ? "" : line;
    }

    private static void printPost(Post post) {
        System.out.println("  [#" + post.id + "] " + post.zone + " | " + post.author
                + " | 赞" + post.likeCount + " 评" + post.commentCount + " 享" + post.shareCount
                + " | " + Common.fmtTime(post.createdAt));
        System.out.println("    " + post.content);
    }

    private static void listFeed() throws IOException {
        boolean byHot = "2".equals(prompt("选择排序方式: 1=最新  2=最热 > "));
        List<Post> list = new ArrayList<>(POSTS);
        if (byHot) {
            list.sort(Comparator.comparingDouble(Main::hotScore).reversed());
        } else {
            list.sort(Comparator.comparingLong((Post post) -> post.createdAt).reversed());
        }

        int page = 0;
        int cursor = 0;
        while (true) {
            System.out.println("\n--- 第 " + (page + 1) + " 页 (" + (byHot ? "最热" : "最新") + ") ---");
            int end = Math.min(cursor + PAGE_SIZE, list.size());
            for (int i = cursor; i < end; i++) {
                Post post = list.get(i);
                if (byHot) {
                    System.out.printf("    热度=%.2f%n", hotScore(post));
                }
                printPost(post);
            }
            if (end >= list.size()) {
                System.out.println("[end] 没有更多了");
                return;
            }
            if (!"n".equals(prompt("\n输入 n 下一页 / q 退出 > "))) {
                return;
            }
            cursor = end;
            page++;
        }
    }

    private static void createPost() throws IOException {
        String author = prompt("作者名: ");
        if (author.isEmpty()) {
            author = "匿名同学";
        }
        String zone = prompt("区块 (宿舍区/教学区/食堂区/操场区): ");
        String content = prompt("内容: ");
        if (content.length() < 5) {
            System.out.println("[400] 内容至少 5 个字");
            return;
        }
        if (content.length() > 500) {
            System.out.println("[400] 内容不超过 500 字");
            return;
        }
        int nextId = POSTS.stream().mapToInt(post -> post.id).max().orElse(0) + 1;
        POSTS.add(new Post(nextId, author, zone, content, 0, 0, 0, Common.nowMs()));
        System.out.println("[201] 发帖成功，ID=" + nextId);
    }

    private static Post findPost(int id) {
        return POSTS.stream().filter(post -> post.id == id).findFirst().orElse(null);
    }

    private static void likePost() throws IOException {
        Post post = findPost(Integer.parseInt(prompt("动态 ID: ")));
        if (post == null) {
            System.out.println("[404] 动态不存在");
            return;
        }
        post.likeCount++;
        System.out.println("[200] 点赞成功，当前赞=" + post.likeCount);
    }

    private static void commentPost() throws IOException {
        Post post = findPost(Integer.parseInt(prompt("动态 ID: ")));
        if (post == null) {
            System.out.println("[404] 动态不存在");
            return;
        }
        String content = prompt("评论内容: ");
        if (content.isEmpty() || content.length() > 200) {
            System.out.println("[400] 评论 1-200 字");
            return;
        }
        post.commentCount++;
        System.out.println("[201] 评论成功，当前评论=" + post.commentCount);
    }

    private static void sharePost() throws IOException {
        Post post = findPost(Integer.parseInt(prompt("动态 ID: ")));
        if (post == null) {
            System.out.println("[404] 动态不存在");
            return;
        }
        post.shareCount++;
        System.out.println("[200] 分享成功，当前分享=" + post.shareCount);
    }

    public static void main(String[] args) throws IOException {
        seed();
        System.out.println("===== feed-service 信息流子系统 =====");
        System.out.println("已载入 " + POSTS.size() + " 条种子动态\n");
        while (true) {
            System.out.print("\n--- 菜单 ---\n"
                    + "1. 浏览信息流 (最新/最热)\n2. 发帖\n3. 点赞\n4. 评论\n5. 分享\n0. 退出\n> ");
            String choice = INPUT.readLine();
            if (choice == null || "0".equals(choice)) {
                System.out.println("再见");
                return;
            }
            switch (choice) {
                case "1" -> listFeed();
                case "2" -> createPost();
                case "3" -> likePost();
                case "4" -> commentPost();
                case "5" -> sharePost();
                default -> System.out.println("无效选项");
            }
        }
    }
}

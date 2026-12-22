import common.Common;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/** 登录、修改密码与账号注销冷静期子系统。 */
public class Main {
    private static final int LOCK_THRESHOLD = 5;
    private static final long LOCK_MS = 10L * 60 * 1000;
    private static final long COOLING_MS = 7L * 24 * 60 * 60 * 1000;

    private static final List<User> USERS = new ArrayList<>();
    private static final List<DeletionRequest> DELETIONS = new ArrayList<>();
    private static final BufferedReader INPUT = new BufferedReader(
            new InputStreamReader(System.in, StandardCharsets.UTF_8));
    private static User currentUser;

    private static class User {
        private final int id;
        private final String studentNo;
        private final String name;
        private final String role;
        private String status;
        private String passwordHash;
        private boolean mustChangePassword;
        private int failedCount;
        private long lockedUntil;

        private User(int id, String studentNo, String name, String role, String passwordHash) {
            this.id = id;
            this.studentNo = studentNo;
            this.name = name;
            this.role = role;
            this.status = "active";
            this.passwordHash = passwordHash;
            this.mustChangePassword = true;
        }
    }

    private static class DeletionRequest {
        private final int userId;
        private String status;
        private final long executeAt;

        private DeletionRequest(int userId, long executeAt) {
            this.userId = userId;
            this.status = "pending";
            this.executeAt = executeAt;
        }
    }

    private static void seed() {
        USERS.add(new User(1, "2023010101", "张三", "student",
                Common.hashPassword("init123456")));
        USERS.add(new User(2, "2023020202", "李管理", "manager",
                Common.hashPassword("init123456")));
        USERS.add(new User(3, "2023030303", "王领导", "leader",
                Common.hashPassword("init123456")));
    }

    private static String prompt(String tip) throws IOException {
        System.out.print(tip);
        String line = INPUT.readLine();
        return line == null ? "" : line;
    }

    private static void login() throws IOException {
        String studentNo = prompt("学号: ");
        String password = prompt("密码: ");
        User user = USERS.stream()
                .filter(item -> item.studentNo.equals(studentNo))
                .findFirst()
                .orElse(null);
        long now = Common.nowMs();

        if (user != null && user.lockedUntil > now) {
            System.out.println("[423] 账号已锁定，请 " + (user.lockedUntil - now) / 1000 + " 秒后再试");
            return;
        }
        if (user == null || !"active".equals(user.status)
                || !Common.verifyPassword(password, user.passwordHash)) {
            if (user != null) {
                user.failedCount++;
                if (user.failedCount >= LOCK_THRESHOLD) {
                    user.lockedUntil = now + LOCK_MS;
                    user.failedCount = 0;
                    System.out.println("[423] 连续失败 5 次，账号锁定 10 分钟");
                } else {
                    System.out.println("[401] 学号或密码错误（已失败 " + user.failedCount + " 次）");
                }
            } else {
                System.out.println("[401] 学号或密码错误");
            }
            return;
        }

        user.failedCount = 0;
        user.lockedUntil = 0;
        currentUser = user;
        System.out.println("[200] 登录成功，欢迎 " + user.name + "（角色: " + user.role + "）");
        if (user.mustChangePassword) {
            System.out.println("提示: 首次登录，请尽快修改初始密码。");
        }
    }

    private static void logout() {
        if (!requireLogin()) {
            return;
        }
        System.out.println("[200] 已退出登录（用户: " + currentUser.name + "）");
        currentUser = null;
    }

    private static void changePassword() throws IOException {
        if (!requireLogin()) {
            return;
        }
        String oldPassword = prompt("原密码: ");
        if (!Common.verifyPassword(oldPassword, currentUser.passwordHash)) {
            System.out.println("[401] 原密码错误");
            return;
        }
        String newPassword = prompt("新密码 (>=8 位且含字母与数字): ");
        if (!Common.passwordStrengthOk(newPassword)) {
            System.out.println("[400] 密码强度不足");
            return;
        }
        currentUser.passwordHash = Common.hashPassword(newPassword);
        currentUser.mustChangePassword = false;
        System.out.println("[200] 密码修改成功");
    }

    private static void requestDeletion() throws IOException {
        if (!requireLogin()) {
            return;
        }
        for (DeletionRequest request : DELETIONS) {
            if (request.userId == currentUser.id && "pending".equals(request.status)) {
                System.out.println("[409] 已在冷静期内，执行时间: " + Common.fmtTime(request.executeAt));
                return;
            }
        }
        if (!"YES".equals(prompt("确认注销? 输入 YES 确认: "))) {
            System.out.println("[400] 未确认，已取消");
            return;
        }
        long executeAt = Common.nowMs() + COOLING_MS;
        DELETIONS.add(new DeletionRequest(currentUser.id, executeAt));
        currentUser.status = "deleting";
        System.out.println("[202] 注销申请已提交，冷静期 7 天，执行时间: "
                + Common.fmtTime(executeAt) + "（期间可撤销）");
    }

    private static void cancelDeletion() {
        if (!requireLogin()) {
            return;
        }
        for (DeletionRequest request : DELETIONS) {
            if (request.userId == currentUser.id && "pending".equals(request.status)) {
                request.status = "canceled";
                currentUser.status = "active";
                System.out.println("[200] 已撤销注销申请，账号恢复正常");
                return;
            }
        }
        System.out.println("[404] 没有待执行的注销申请");
    }

    private static void showCurrentUser() {
        if (!requireLogin()) {
            return;
        }
        System.out.println("[200] 当前用户: " + currentUser.name
                + " 学号 " + currentUser.studentNo
                + " 角色 " + currentUser.role
                + " 状态 " + currentUser.status);
    }

    private static boolean requireLogin() {
        if (currentUser == null) {
            System.out.println("[401] 未登录");
            return false;
        }
        return true;
    }

    public static void main(String[] args) throws IOException {
        seed();
        System.out.println("===== auth-service 登录/注销子系统 =====");
        System.out.println("种子账号: 2023010101 / init123456 (student)\n");
        while (true) {
            System.out.print("\n--- 菜单 ---\n"
                    + "1. 登录\n2. 退出登录\n3. 修改密码\n4. 申请注销 (7天冷静期)\n"
                    + "5. 撤销注销\n6. 当前用户\n0. 退出\n> ");
            String choice = INPUT.readLine();
            if (choice == null || "0".equals(choice)) {
                System.out.println("再见");
                return;
            }
            switch (choice) {
                case "1" -> login();
                case "2" -> logout();
                case "3" -> changePassword();
                case "4" -> requestDeletion();
                case "5" -> cancelDeletion();
                case "6" -> showCurrentUser();
                default -> System.out.println("无效选项");
            }
        }
    }
}

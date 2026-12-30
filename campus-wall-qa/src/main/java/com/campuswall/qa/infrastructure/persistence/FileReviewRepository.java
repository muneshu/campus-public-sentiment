package com.campuswall.qa.infrastructure.persistence;

import com.campuswall.qa.domain.model.ReviewItem;
import com.campuswall.qa.domain.repository.ReviewRepository;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * 内容审核复核队列的文件持久化实现（默认 logs/qa-review.log）。
 * <p>每次入队或处置后整体重写文件，保证重启后复核状态不丢失；
 * 写盘失败仅记录诊断日志，不阻断问答主流程。</p>
 */
public class FileReviewRepository implements ReviewRepository {

    private static final Logger LOGGER = Logger.getLogger(FileReviewRepository.class.getName());
    private static final int DEFAULT_CAPACITY = 1000;
    private static final int FIELD_COUNT = 8;
    private static final String DEFAULT_PATH = "logs/qa-review.log";

    private final Path file;
    private final int capacity;
    private final List<ReviewItem> items = new ArrayList<>();
    private final Object lock = new Object();

    /** 默认复核记录文件（logs/qa-review.log）。 */
    public FileReviewRepository() {
        this(Path.of(DEFAULT_PATH), DEFAULT_CAPACITY);
    }

    public FileReviewRepository(Path file) {
        this(file, DEFAULT_CAPACITY);
    }

    public FileReviewRepository(Path file, int capacity) {
        this.file = file;
        this.capacity = capacity <= 0 ? DEFAULT_CAPACITY : capacity;
        load();
    }

    /** 复核记录文件位置（启动日志展示用）。 */
    public String source() {
        return file.toString();
    }

    @Override
    public void enqueue(ReviewItem item) {
        if (item == null || item.reviewId() == null || item.reviewId().isBlank()) {
            return;
        }
        synchronized (lock) {
            if (findLocked(item.reviewId()).isPresent()) {
                return;
            }
            items.add(item);
            trim();
            persist();
        }
    }

    @Override
    public Optional<ReviewItem> find(String reviewId) {
        synchronized (lock) {
            return findLocked(reviewId);
        }
    }

    @Override
    public List<ReviewItem> list(int page, int size, String status, String keyword) {
        synchronized (lock) {
            List<ReviewItem> matched = filter(status, keyword);
            int from = Math.max(0, (page - 1) * size);
            if (from >= matched.size()) {
                return List.of();
            }
            return new ArrayList<>(matched.subList(from, Math.min(matched.size(), from + size)));
        }
    }

    @Override
    public int count(String status, String keyword) {
        synchronized (lock) {
            return filter(status, keyword).size();
        }
    }

    @Override
    public boolean updateStatus(String reviewId, String status, String note) {
        if (reviewId == null || reviewId.isBlank() || status == null || status.isBlank()) {
            return false;
        }
        synchronized (lock) {
            for (int i = 0; i < items.size(); i++) {
                if (items.get(i).reviewId().equals(reviewId)) {
                    items.set(i, items.get(i).handled(status, note));
                    persist();
                    return true;
                }
            }
            return false;
        }
    }

    private Optional<ReviewItem> findLocked(String reviewId) {
        if (reviewId == null) {
            return Optional.empty();
        }
        for (ReviewItem item : items) {
            if (item.reviewId().equals(reviewId)) {
                return Optional.of(item);
            }
        }
        return Optional.empty();
    }

    /** 按入队时间倒序筛选。 */
    private List<ReviewItem> filter(String status, String keyword) {
        List<ReviewItem> matched = new ArrayList<>();
        for (int i = items.size() - 1; i >= 0; i--) {
            ReviewItem item = items.get(i);
            if (item.matches(status, keyword)) {
                matched.add(item);
            }
        }
        return matched;
    }

    private void trim() {
        while (items.size() > capacity) {
            items.remove(0);
        }
    }

    private void persist() {
        StringBuilder sb = new StringBuilder();
        for (ReviewItem item : items) {
            sb.append(line(item)).append('\n');
        }
        try {
            Path parent = file.toAbsolutePath().getParent();
            if (parent != null) {
                Files.createDirectories(parent);
            }
            Files.writeString(file, sb.toString(), StandardCharsets.UTF_8);
        } catch (IOException ex) {
            LOGGER.log(Level.WARNING, "复核记录写入失败：" + ex.getMessage(), ex);
        }
    }

    private void load() {
        if (file == null || !Files.exists(file)) {
            return;
        }
        try {
            List<String> lines = Files.readAllLines(file, StandardCharsets.UTF_8);
            int from = Math.max(0, lines.size() - capacity);
            for (int i = from; i < lines.size(); i++) {
                ReviewItem item = parse(lines.get(i));
                if (item != null) {
                    items.add(item);
                }
            }
        } catch (IOException ex) {
            LOGGER.log(Level.WARNING, "复核记录读取失败：" + ex.getMessage(), ex);
        }
    }

    /** 行格式：reviewId / question / answer / reason / status / note / createdAt / handledAt。 */
    private static String line(ReviewItem item) {
        return String.join("\t", escape(item.reviewId()), escape(item.question()), escape(item.answer()),
                escape(item.reason()), escape(item.status()), escape(item.note()),
                escape(item.createdAt()), escape(item.handledAt()));
    }

    private static ReviewItem parse(String line) {
        String[] parts = line.split("\t", FIELD_COUNT);
        if (parts.length < FIELD_COUNT) {
            return null;
        }
        return new ReviewItem(parts[0], parts[1], parts[2], parts[3], parts[4],
                parts[5], parts[6], parts[7]);
    }

    private static String escape(String value) {
        return value == null ? "" : value.replace('\t', ' ').replace('\n', ' ').replace('\r', ' ');
    }
}

package com.campuswall.qa.infrastructure.persistence;

import com.campuswall.qa.domain.model.OperationLog;
import com.campuswall.qa.domain.repository.OperationLogRepository;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.List;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * 运营日志的文件持久化实现（默认 logs/qa-operation.log）。
 * <p>日志按行追加写入，进程重启后自动恢复最近 {@code capacity} 条；
 * 写入或读取失败仅记录诊断日志，不阻断问答主流程与后台操作。</p>
 */
public class FileOperationLogRepository implements OperationLogRepository {

    private static final Logger LOGGER = Logger.getLogger(FileOperationLogRepository.class.getName());
    private static final int DEFAULT_CAPACITY = 2000;
    private static final int FIELD_COUNT = 9;
    private static final String DEFAULT_PATH = "logs/qa-operation.log";

    private final Path file;
    private final int capacity;
    private final List<OperationLog> logs = new ArrayList<>();
    private final Object lock = new Object();

    /** 默认日志文件位置（logs/qa-operation.log）。 */
    public FileOperationLogRepository() {
        this(Path.of(DEFAULT_PATH), DEFAULT_CAPACITY);
    }

    public FileOperationLogRepository(Path file) {
        this(file, DEFAULT_CAPACITY);
    }

    /**
     * @param file     日志文件
     * @param capacity 内存中保留的最近条数（超出后丢弃最旧记录，文件保留全量）
     */
    public FileOperationLogRepository(Path file, int capacity) {
        this.file = file;
        this.capacity = capacity <= 0 ? DEFAULT_CAPACITY : capacity;
        load();
    }

    /** 日志文件位置（启动日志展示用）。 */
    public String source() {
        return file.toString();
    }

    @Override
    public void append(OperationLog log) {
        if (log == null) {
            return;
        }
        synchronized (lock) {
            logs.add(log);
            while (logs.size() > capacity) {
                logs.remove(0);
            }
            write(line(log));
        }
    }

    @Override
    public List<OperationLog> list(int page, int size, String category, String keyword) {
        synchronized (lock) {
            List<OperationLog> matched = filter(category, keyword);
            int from = Math.max(0, (page - 1) * size);
            if (from >= matched.size()) {
                return List.of();
            }
            return new ArrayList<>(matched.subList(from, Math.min(matched.size(), from + size)));
        }
    }

    @Override
    public int count(String category, String keyword) {
        synchronized (lock) {
            return filter(category, keyword).size();
        }
    }

    @Override
    public int size() {
        synchronized (lock) {
            return logs.size();
        }
    }

    /** 按时间倒序筛选出满足条件的日志。 */
    private List<OperationLog> filter(String category, String keyword) {
        List<OperationLog> matched = new ArrayList<>();
        for (int i = logs.size() - 1; i >= 0; i--) {
            OperationLog log = logs.get(i);
            if (log.matches(category, keyword)) {
                matched.add(log);
            }
        }
        return matched;
    }

    /** 追加落盘；磁盘异常不影响主流程。 */
    private void write(String line) {
        try {
            Path parent = file.toAbsolutePath().getParent();
            if (parent != null) {
                Files.createDirectories(parent);
            }
            Files.writeString(file, line + "\n", StandardCharsets.UTF_8,
                    StandardOpenOption.CREATE, StandardOpenOption.APPEND);
        } catch (IOException ex) {
            LOGGER.log(Level.WARNING, "运营日志写入失败：" + ex.getMessage(), ex);
        }
    }

    /** 启动时恢复最近 capacity 条日志。 */
    private void load() {
        if (file == null || !Files.exists(file)) {
            return;
        }
        try {
            List<String> lines = Files.readAllLines(file, StandardCharsets.UTF_8);
            int from = Math.max(0, lines.size() - capacity);
            for (int i = from; i < lines.size(); i++) {
                OperationLog log = parse(lines.get(i));
                if (log != null) {
                    logs.add(log);
                }
            }
        } catch (IOException ex) {
            LOGGER.log(Level.WARNING, "运营日志读取失败：" + ex.getMessage(), ex);
        }
    }

    /** 行格式：logId / createdAt / category / action / actor / status / latencyMs / question / answer。 */
    private static String line(OperationLog log) {
        return String.join("\t", escape(log.logId()), escape(log.createdAt()), escape(log.category()),
                escape(log.action()), escape(log.actor()), escape(log.status()),
                String.valueOf(log.latencyMs()), escape(log.question()), escape(log.answer()));
    }

    private static OperationLog parse(String line) {
        String[] parts = line.split("\t", FIELD_COUNT);
        if (parts.length < FIELD_COUNT) {
            return null;
        }
        int latency;
        try {
            latency = Integer.parseInt(parts[6]);
        } catch (NumberFormatException ex) {
            latency = 0;
        }
        return new OperationLog(parts[0], parts[2], parts[3], parts[4], parts[7], parts[8],
                parts[5], latency, parts[1]);
    }

    private static String escape(String value) {
        return value == null ? "" : value.replace('\t', ' ').replace('\n', ' ').replace('\r', ' ');
    }
}

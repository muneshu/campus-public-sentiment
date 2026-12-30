package com.campuswall.qa.infrastructure.schedule;

import com.campuswall.qa.application.crawl.CrawlService;

import java.time.LocalTime;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * 官网定时抓取调度（B4）：默认每天 03:00 执行一次，串行抓取全部启用来源。
 *
 * <p>通过 {@code -Dqa.crawl.cron=false} 可整体关闭；单次抓取失败只记录日志，
 * 不影响下一次调度（失败详情写入管理日志 CRAWL_RUN）。</p>
 */
public class ScheduledCrawler {

    /** 调度诊断日志。 */
    private static final Logger LOGGER = Logger.getLogger(ScheduledCrawler.class.getName());
    /** 每日执行时间点。 */
    private static final LocalTime RUN_AT = LocalTime.of(3, 0);
    /** 调度周期：24 小时。 */
    private static final long PERIOD_MILLIS = 24L * 60 * 60 * 1000;

    private CrawlService crawlService;
    private ScheduledExecutorService executor;

    /** 启动调度（重复调用无副作用）。 */
    public synchronized void start() {
        if (executor != null || crawlService == null) {
            return;
        }
        executor = Executors.newSingleThreadScheduledExecutor(runnable -> {
            Thread thread = new Thread(runnable, "qa-crawl-scheduler");
            thread.setDaemon(true);
            return thread;
        });
        long delay = initialDelayMillis(LocalTime.now());
        executor.scheduleAtFixedRate(this::runOnce, delay, PERIOD_MILLIS, TimeUnit.MILLISECONDS);
    }

    /** 停止调度。 */
    public synchronized void stop() {
        if (executor != null) {
            executor.shutdownNow();
            executor = null;
        }
    }

    /** 立即执行一次抓取（供运维手动触发或测试调用）。 */
    public void runOnce() {
        try {
            crawlService.crawlAll();
        } catch (RuntimeException ex) {
            LOGGER.log(Level.WARNING, "定时抓取执行失败：" + ex.getMessage(), ex);
        }
    }

    /**
     * 计算距离下一个执行时间点的毫秒数。
     *
     * @param now 当前时间
     * @return 首次调度延迟（毫秒），保证落在下一个 03:00
     */
    public static long initialDelayMillis(LocalTime now) {
        LocalTime current = now == null ? LocalTime.now() : now;
        long secondsToday = current.toSecondOfDay();
        long target = RUN_AT.toSecondOfDay();
        long delaySeconds = current.isBefore(RUN_AT)
                ? target - secondsToday
                : 24 * 3600L - secondsToday + target;
        return Math.max(1000L, delaySeconds * 1000L);
    }

    public void setCrawlService(CrawlService crawlService) {
        this.crawlService = crawlService;
    }
}

package com.premierhub.push;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.SmartLifecycle;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;
import org.springframework.scheduling.support.CronTrigger;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;

/**
 * Runs the push jobs on threads of their own: "push-detector-1" (detection, and the daily cleanup) and
 * "push-sender-1" (sending). A slow push service then never holds up the detector, and neither push job
 * holds up the existing {@code @Scheduled} jobs (live scores, SSE heartbeat...), which keep Spring Boot's
 * single "scheduling-1" thread and run one after another as before.
 *
 * <p>The two schedulers are deliberately not Spring beans: a {@code TaskScheduler} bean would make Spring Boot
 * drop its default scheduler and move every existing job onto it. Only created when push is enabled.
 */
@Component
@ConditionalOnProperty(name = "premierhub.push.enabled", havingValue = "true")
class PushScheduling implements SmartLifecycle {
    private final PushEventDetector detector;
    private final PushSender sender;
    private final PushCleanup cleanup;
    private final Duration detectInterval, detectInitialDelay, sendInterval, sendInitialDelay;
    private final String cleanupCron;
    private ThreadPoolTaskScheduler detectorThread;
    private ThreadPoolTaskScheduler senderThread;
    private volatile boolean running;

    PushScheduling(PushEventDetector detector, PushSender sender, PushCleanup cleanup,
                   @Value("${premierhub.push.detect-interval-ms:15000}") long detectIntervalMs,
                   @Value("${premierhub.push.detect-initial-delay-ms:20000}") long detectInitialDelayMs,
                   @Value("${premierhub.push.send-interval-ms:2000}") long sendIntervalMs,
                   @Value("${premierhub.push.send-initial-delay-ms:25000}") long sendInitialDelayMs,
                   @Value("${premierhub.push.cleanup-cron:0 40 4 * * *}") String cleanupCron) {
        this.detector = detector;
        this.sender = sender;
        this.cleanup = cleanup;
        this.detectInterval = Duration.ofMillis(detectIntervalMs);
        this.detectInitialDelay = Duration.ofMillis(detectInitialDelayMs);
        this.sendInterval = Duration.ofMillis(sendIntervalMs);
        this.sendInitialDelay = Duration.ofMillis(sendInitialDelayMs);
        this.cleanupCron = cleanupCron;
    }

    @Override
    public synchronized void start() {
        if (running) return;
        detectorThread = scheduler("push-detector-");
        senderThread = scheduler("push-sender-");
        Instant now = Instant.now();
        // Fixed delay: the next run starts only after the previous one ended, never overlapping.
        detectorThread.scheduleWithFixedDelay(detector::scheduledTick, now.plus(detectInitialDelay), detectInterval);
        senderThread.scheduleWithFixedDelay(sender::scheduledTick, now.plus(sendInitialDelay), sendInterval);
        if (!"-".equals(cleanupCron.strip())) {
            detectorThread.schedule(cleanup::scheduledPurge, new CronTrigger(cleanupCron, ZoneId.of("Asia/Ho_Chi_Minh")));
        }
        running = true;
    }

    @Override
    public synchronized void stop() {
        if (!running) return;
        detectorThread.shutdown();
        senderThread.shutdown();
        running = false;
    }

    @Override
    public boolean isRunning() { return running; }

    private static ThreadPoolTaskScheduler scheduler(String prefix) {
        ThreadPoolTaskScheduler scheduler = new ThreadPoolTaskScheduler();
        scheduler.setPoolSize(1);
        scheduler.setThreadNamePrefix(prefix);
        scheduler.setDaemon(true);
        scheduler.setWaitForTasksToCompleteOnShutdown(false);
        scheduler.initialize();
        return scheduler;
    }
}

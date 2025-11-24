package com.dndwithai.service;

import jakarta.annotation.PreDestroy;
import lombok.Getter;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.*;

/**
 * Tracks async chat jobs (editor/item-creator chain) per session and exposes progress snapshots.
 */
@Service
@Slf4j
public class ChatJobService {

    private final ConcurrentHashMap<String, JobState> jobsBySession = new ConcurrentHashMap<>();
    private final ExecutorService workerPool;
    private final ScheduledExecutorService sweeper;
    private final Duration ttl;

    public ChatJobService(
            @Value("${chat.jobs.maxThreads:4}") int maxThreads,
            @Value("${chat.jobs.ttlSeconds:180}") long ttlSeconds
    ) {
        int threads = Math.max(1, maxThreads);
        this.workerPool = Executors.newFixedThreadPool(threads, r -> {
            Thread t = new Thread(r, "chat-job-worker");
            t.setDaemon(true);
            return t;
        });
        this.ttl = Duration.ofSeconds(Math.max(30, ttlSeconds));
        this.sweeper = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, "chat-job-sweeper");
            t.setDaemon(true);
            return t;
        });
        long sweepInterval = Math.min(Math.max(10, ttl.getSeconds() / 3), 60);
        this.sweeper.scheduleAtFixedRate(this::purgeExpiredJobs, sweepInterval, sweepInterval, TimeUnit.SECONDS);
    }

    public enum JobStage {
        NARRATIVE,
        EDITOR,
        ITEMCREATOR,
        DONE
    }

    @FunctionalInterface
    public interface JobRunner {
        void run(JobContext context) throws Exception;
    }

    public record JobSnapshot(String sessionId, String jobId, JobStage stage, boolean done, String resultJson, String error) {}

    public String enqueue(String sessionId, JobRunner runner) {
        if (sessionId == null || sessionId.isBlank()) {
            throw new IllegalArgumentException("sessionId is required");
        }
        JobState state = new JobState(sessionId, UUID.randomUUID().toString());
        JobState previous = jobsBySession.put(sessionId, state);
        log.info("[ChatJob] Enqueued jobId={} sessionId={} previousJob={}", state.jobId, sessionId, previous == null ? "none" : previous.jobId);
        if (previous != null) {
            requestCancel(previous, "superseded");
        }
        Future<?> future = workerPool.submit(() -> executeJob(state, runner));
        state.future = future;
        return state.jobId;
    }

    public Optional<JobSnapshot> getSnapshot(String sessionId) {
        if (sessionId == null || sessionId.isBlank()) {
            return Optional.empty();
        }
        JobState state = jobsBySession.get(sessionId);
        if (state == null) {
            return Optional.empty();
        }
        return Optional.of(state.snapshot());
    }

    public boolean cancel(String sessionId, String jobId) {
        if (sessionId == null || sessionId.isBlank()) {
            return false;
        }
        JobState state = jobsBySession.get(sessionId);
        if (state == null) {
            return false;
        }
        if (jobId != null && !state.jobId.equals(jobId)) {
            return false;
        }
        requestCancel(state, "cancelled");
        return true;
    }

    private void executeJob(JobState state, JobRunner runner) {
        log.info("[ChatJob] Starting jobId={} sessionId={}", state.jobId, state.sessionId);
        JobContext context = new JobContext(state);
        try {
            runner.run(context);
            log.info("[ChatJob] Completed jobId={} sessionId={} stage={}", state.jobId, state.sessionId, state.stage);
        } catch (CancellationException cancelEx) {
            log.debug("Chat job cancelled for session {} (jobId={})", state.sessionId, state.jobId);
            context.cancel("cancelled");
        } catch (Exception ex) {
            log.error("Chat job failed for session {} (jobId={})", state.sessionId, state.jobId, ex);
            context.fail("internal_error");
        }
    }

    private void purgeExpiredJobs() {
        Instant now = Instant.now();
        for (Map.Entry<String, JobState> entry : jobsBySession.entrySet()) {
            JobState state = entry.getValue();
            if (state == null) {
                jobsBySession.remove(entry.getKey());
                continue;
            }
            Duration age = Duration.between(state.updatedAt, now);
            if (age.compareTo(ttl) > 0) {
                requestCancel(state, "expired");
                jobsBySession.remove(entry.getKey());
            }
        }
    }

    private void requestCancel(JobState state, String reason) {
        if (state == null) return;
        state.cancelRequested = true;
        if (!state.done) {
            state.done = true;
            state.stage = JobStage.DONE;
            state.error = reason;
            state.updatedAt = Instant.now();
        }
        Future<?> future = state.future;
        if (future != null) {
            future.cancel(true);
        }
    }

    @PreDestroy
    public void shutdown() {
        workerPool.shutdownNow();
        sweeper.shutdownNow();
    }

    public final class JobContext {
        private final JobState state;

        private JobContext(JobState state) {
            this.state = state;
        }

        public String sessionId() {
            return state.sessionId;
        }

        public String jobId() {
            return state.jobId;
        }

        public boolean isCancellationRequested() {
            return state.cancelRequested;
        }

        public void updateStage(JobStage stage) {
            if (stage == null) {
                return;
            }
            state.stage = stage;
            state.updatedAt = Instant.now();
        }

        public void complete(String resultJson) {
            if (state.cancelRequested) {
                state.done = true;
                state.stage = JobStage.DONE;
                state.updatedAt = Instant.now();
                return;
            }
            state.stage = JobStage.DONE;
            state.done = true;
            state.resultJson = resultJson;
            state.error = null;
            state.updatedAt = Instant.now();
        }

        public void fail(String error) {
            state.stage = JobStage.DONE;
            state.done = true;
            state.error = error == null ? "error" : error;
            state.updatedAt = Instant.now();
        }

        public void cancel(String reason) {
            state.cancelRequested = true;
            fail(reason == null ? "cancelled" : reason);
        }
    }

    @Getter
    private static final class JobState {
        private final String sessionId;
        private final String jobId;
        private volatile JobStage stage = JobStage.NARRATIVE;
        private volatile boolean done = false;
        private volatile String resultJson = null;
        private volatile String error = null;
        private final Instant createdAt = Instant.now();
        private volatile Instant updatedAt = createdAt;
        private volatile boolean cancelRequested = false;
        private volatile Future<?> future;

        private JobState(String sessionId, String jobId) {
            this.sessionId = sessionId;
            this.jobId = jobId;
        }

        private JobSnapshot snapshot() {
            return new JobSnapshot(sessionId, jobId, stage, done, resultJson, error);
        }
    }
}


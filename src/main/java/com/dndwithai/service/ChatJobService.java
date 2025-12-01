package com.dndwithai.service;

import com.dndwithai.websocket.WebSocketSessionRegistry;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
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
import java.util.function.Consumer;

/**
 * Tracks async chat jobs (editor/item-creator chain) per session and exposes progress snapshots.
 * Now with WebSocket support for pushing partial results in real-time.
 */
@Service
@Slf4j
public class ChatJobService {

    private final ConcurrentHashMap<String, JobState> jobsBySession = new ConcurrentHashMap<>();
    private final ExecutorService workerPool;
    private final ScheduledExecutorService sweeper;
    private final Duration ttl;
    private final WebSocketSessionRegistry wsRegistry;
    private final ObjectMapper objectMapper;

    // Callback for creator retry - set by GameService
    private volatile Consumer<CreatorRetryContext> creatorRetryHandler;

    public ChatJobService(
            @Value("${chat.jobs.maxThreads:4}") int maxThreads,
            @Value("${chat.jobs.ttlSeconds:180}") long ttlSeconds,
            WebSocketSessionRegistry wsRegistry,
            ObjectMapper objectMapper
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
        this.wsRegistry = wsRegistry;
        this.objectMapper = objectMapper;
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

    /**
     * Context needed for creator-only retry.
     */
    public record CreatorRetryContext(
        String sessionId,
        String jobId,
        String editorResultJson,
        String furtherEditRequest,
        String updatedPlayerCardJson,
        String shortContext,
        boolean isSessionZero,
        JobContext jobContext
    ) {}

    /**
     * Register a handler for creator retry requests. Called by GameService on startup.
     */
    public void setCreatorRetryHandler(Consumer<CreatorRetryContext> handler) {
        this.creatorRetryHandler = handler;
    }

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
        pushJobCancelled(sessionId, state.jobId);
        return true;
    }

    /**
     * Retry only the creator stage using saved editor state.
     * Returns true if retry was started, false if not possible.
     */
    public boolean retryCreatorStage(String sessionId, String jobId) {
        if (sessionId == null || sessionId.isBlank()) {
            return false;
        }
        JobState state = jobsBySession.get(sessionId);
        if (state == null) {
            log.warn("[ChatJob] Cannot retry creator: no job state for sessionId={}", sessionId);
            return false;
        }
        if (jobId != null && !state.jobId.equals(jobId)) {
            log.warn("[ChatJob] Cannot retry creator: jobId mismatch for sessionId={}", sessionId);
            return false;
        }
        if (state.editorResultJson == null || state.furtherEditRequest == null) {
            log.warn("[ChatJob] Cannot retry creator: no saved editor state for sessionId={}", sessionId);
            return false;
        }
        if (creatorRetryHandler == null) {
            log.error("[ChatJob] Cannot retry creator: no retry handler registered");
            return false;
        }

        // Reset state for retry
        state.done = false;
        state.error = null;
        state.stage = JobStage.ITEMCREATOR;
        state.cancelRequested = false;
        state.updatedAt = Instant.now();

        // Create new job context and submit
        JobContext context = new JobContext(state);
        CreatorRetryContext retryCtx = new CreatorRetryContext(
            state.sessionId,
            state.jobId,
            state.editorResultJson,
            state.furtherEditRequest,
            state.updatedPlayerCardJson,
            state.shortContext,
            state.isSessionZero,
            context
        );

        Future<?> future = workerPool.submit(() -> {
            try {
                creatorRetryHandler.accept(retryCtx);
            } catch (Exception ex) {
                log.error("[ChatJob] Creator retry failed for sessionId={}", sessionId, ex);
                context.fail("creator_retry_failed");
                pushStageFailed(sessionId, state.jobId, "creator", ex.getMessage(), false);
            }
        });
        state.future = future;

        log.info("[ChatJob] Started creator retry for sessionId={}, jobId={}", sessionId, state.jobId);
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

    // --- WebSocket push methods ---

    /**
     * Push editor result to client via WebSocket.
     */
    public void pushEditorResult(String sessionId, String jobId, String resultJson) {
        try {
            ObjectNode msg = objectMapper.createObjectNode();
            msg.put("type", "editorResult");
            msg.put("jobId", jobId);
            msg.set("data", objectMapper.readTree(resultJson));
            wsRegistry.sendMessage(sessionId, objectMapper.writeValueAsString(msg));
            log.debug("[ChatJob] Pushed editorResult to sessionId={}", sessionId);
        } catch (Exception e) {
            log.warn("[ChatJob] Failed to push editorResult to sessionId={}: {}", sessionId, e.getMessage());
        }
    }

    /**
     * Push creator result to client via WebSocket.
     */
    public void pushCreatorResult(String sessionId, String jobId, String resultJson) {
        try {
            ObjectNode msg = objectMapper.createObjectNode();
            msg.put("type", "creatorResult");
            msg.put("jobId", jobId);
            msg.set("data", objectMapper.readTree(resultJson));
            wsRegistry.sendMessage(sessionId, objectMapper.writeValueAsString(msg));
            log.debug("[ChatJob] Pushed creatorResult to sessionId={}", sessionId);
        } catch (Exception e) {
            log.warn("[ChatJob] Failed to push creatorResult to sessionId={}: {}", sessionId, e.getMessage());
        }
    }

    /**
     * Push stage failure to client via WebSocket.
     */
    public void pushStageFailed(String sessionId, String jobId, String stage, String error, boolean canRetry) {
        try {
            ObjectNode msg = objectMapper.createObjectNode();
            msg.put("type", "stageFailed");
            msg.put("jobId", jobId);
            msg.put("stage", stage);
            msg.put("error", error);
            msg.put("canRetry", canRetry);
            wsRegistry.sendMessage(sessionId, objectMapper.writeValueAsString(msg));
            log.debug("[ChatJob] Pushed stageFailed to sessionId={}, stage={}", sessionId, stage);
        } catch (Exception e) {
            log.warn("[ChatJob] Failed to push stageFailed to sessionId={}: {}", sessionId, e.getMessage());
        }
    }

    /**
     * Push job cancelled to client via WebSocket.
     */
    public void pushJobCancelled(String sessionId, String jobId) {
        try {
            ObjectNode msg = objectMapper.createObjectNode();
            msg.put("type", "jobCancelled");
            msg.put("jobId", jobId);
            wsRegistry.sendMessage(sessionId, objectMapper.writeValueAsString(msg));
            log.debug("[ChatJob] Pushed jobCancelled to sessionId={}", sessionId);
        } catch (Exception e) {
            log.warn("[ChatJob] Failed to push jobCancelled to sessionId={}: {}", sessionId, e.getMessage());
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

        /**
         * Save editor result for potential creator retry.
         * Call this after editor completes successfully but before starting creator.
         */
        public void saveEditorState(String editorResultJson, String furtherEditRequest, 
                                     String updatedPlayerCardJson, String shortContext, boolean isSessionZero) {
            state.editorResultJson = editorResultJson;
            state.furtherEditRequest = furtherEditRequest;
            state.updatedPlayerCardJson = updatedPlayerCardJson;
            state.shortContext = shortContext;
            state.isSessionZero = isSessionZero;
            state.updatedAt = Instant.now();
            log.debug("[ChatJob] Saved editor state for jobId={}, fer={}", state.jobId, 
                furtherEditRequest != null ? furtherEditRequest.length() + " chars" : "null");
        }

        /**
         * Push editor result to WebSocket client and save state for retry.
         */
        public void pushEditorResult(String resultJson) {
            ChatJobService.this.pushEditorResult(state.sessionId, state.jobId, resultJson);
        }

        /**
         * Push creator result to WebSocket client.
         */
        public void pushCreatorResult(String resultJson) {
            ChatJobService.this.pushCreatorResult(state.sessionId, state.jobId, resultJson);
        }

        /**
         * Push stage failure to WebSocket client.
         */
        public void pushStageFailed(String stage, String error, boolean canRetry) {
            ChatJobService.this.pushStageFailed(state.sessionId, state.jobId, stage, error, canRetry);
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

        // Saved state for creator retry
        private volatile String editorResultJson = null;
        private volatile String furtherEditRequest = null;
        private volatile String updatedPlayerCardJson = null;
        private volatile String shortContext = null;
        private volatile boolean isSessionZero = false;

        private JobState(String sessionId, String jobId) {
            this.sessionId = sessionId;
            this.jobId = jobId;
        }

        private JobSnapshot snapshot() {
            return new JobSnapshot(sessionId, jobId, stage, done, resultJson, error);
        }
    }
}

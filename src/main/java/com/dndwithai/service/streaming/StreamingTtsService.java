package com.dndwithai.service.streaming;

import com.dndwithai.config.GeminiConfig;
import com.dndwithai.service.TariffService;
import com.dndwithai.service.TextToSpeechService;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;
import okhttp3.OkHttpClient;
import org.springframework.stereotype.Service;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.io.IOException;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Service for streaming TTS using Gemini Live API.
 * 
 * Manages SSE connections to frontend and bridges them with 
 * Gemini Live WebSocket connections for real-time audio streaming.
 */
@Service
@Slf4j
public class StreamingTtsService {

    private final OkHttpClient okHttpClient;
    private final GeminiConfig geminiConfig;
    private final ObjectMapper objectMapper;
    private final TariffService tariffService;
    
    // Track active streaming sessions for cancellation
    private final Map<String, StreamingSession> activeSessions = new ConcurrentHashMap<>();
    
    // SSE timeout (5 minutes max for long texts)
    private static final long SSE_TIMEOUT_MS = 5 * 60 * 1000;
    
    // Token estimation constants for Gemini Live API
    // Input: ~1 token per 4 characters (conservative estimate)
    private static final double CHARS_PER_INPUT_TOKEN = 4.0;
    // Output: 24kHz 16-bit mono = 48,000 bytes/sec, ~600 audio tokens/sec
    // So roughly 80 bytes per audio token
    private static final double BYTES_PER_OUTPUT_TOKEN = 80.0;
    
    public StreamingTtsService(OkHttpClient okHttpClient, GeminiConfig geminiConfig, 
                                ObjectMapper objectMapper, TariffService tariffService) {
        this.okHttpClient = okHttpClient;
        this.geminiConfig = geminiConfig;
        this.objectMapper = objectMapper;
        this.tariffService = tariffService;
    }
    
    /**
     * Represents an active streaming session.
     */
    public record StreamingSession(
        String sessionId,
        SseEmitter emitter,
        GeminiLiveClient client,
        long startTime,
        int textLength  // For token estimation
    ) {}
    
    /**
     * SSE event types sent to frontend.
     */
    public static final String EVENT_STATUS = "status";
    public static final String EVENT_AUDIO = "audio";
    public static final String EVENT_COMPLETE = "complete";
    public static final String EVENT_ERROR = "error";
    
    /**
     * Start streaming TTS and return SSE emitter for the response.
     * 
     * @param sessionId Unique session ID for tracking/cancellation
     * @param text Text to convert to speech
     * @param voice Voice name
     * @param prompt Style prompt
     * @return SseEmitter that will stream audio chunks
     */
    public SseEmitter streamTts(String sessionId, String text, String voice, String prompt) {
        // Validate input
        if (text == null || text.isBlank()) {
            throw new IllegalArgumentException("Text is required");
        }
        
        if (text.length() > TextToSpeechService.MAX_TEXT_LENGTH) {
            throw new IllegalArgumentException(
                String.format("Text exceeds maximum length of %d characters (got %d)",
                    TextToSpeechService.MAX_TEXT_LENGTH, text.length()));
        }
        
        // Use defaults if not provided
        String effectiveVoice = (voice != null && !voice.isBlank()) ? voice : TextToSpeechService.DEFAULT_VOICE;
        String effectivePrompt = (prompt != null && !prompt.isBlank()) ? prompt : TextToSpeechService.DEFAULT_PROMPT;
        
        log.info("[StreamingTTS] Starting session {}: text={}chars, voice={}", 
            sessionId, text.length(), effectiveVoice);
        
        // Create SSE emitter
        SseEmitter emitter = new SseEmitter(SSE_TIMEOUT_MS);
        
        // Create Gemini Live client
        GeminiLiveClient client = new GeminiLiveClient(okHttpClient, geminiConfig, objectMapper);
        
        // Track session (include text length for tariff calculation)
        StreamingSession session = new StreamingSession(sessionId, emitter, client, System.currentTimeMillis(), text.length());
        activeSessions.put(sessionId, session);
        
        // Clean up on completion/timeout/error
        emitter.onCompletion(() -> {
            log.info("[StreamingTTS] SSE completed for session {}", sessionId);
            activeSessions.remove(sessionId);
        });
        
        emitter.onTimeout(() -> {
            log.warn("[StreamingTTS] SSE timeout for session {}", sessionId);
            activeSessions.remove(sessionId);
        });
        
        emitter.onError(e -> {
            log.error("[StreamingTTS] SSE error for session {}", sessionId, e);
            activeSessions.remove(sessionId);
        });
        
        // Send initial status
        sendEvent(emitter, EVENT_STATUS, Map.of(
            "status", "connecting",
            "sessionId", sessionId
        ));
        
        // Start streaming in background
        client.streamTts(text, effectiveVoice, effectivePrompt, chunk -> {
            // Send each audio chunk via SSE
            sendAudioChunk(emitter, sessionId, chunk);
        }).whenComplete((result, error) -> {
            if (error != null) {
                log.error("[StreamingTTS] Streaming failed for session {}", sessionId, error);
                sendEvent(emitter, EVENT_ERROR, Map.of(
                    "error", error.getMessage(),
                    "sessionId", sessionId
                ));
                emitter.completeWithError(error);
            } else {
                log.info("[StreamingTTS] Streaming complete for session {}: chunks={}, bytes={}, cancelled={}",
                    sessionId, result.totalChunks(), result.totalBytes(), result.cancelled());
                
                // Always record tariff cost - the API call was made and Gemini charged for it
                // regardless of whether user stopped playback early
                recordTariffCost(sessionId, session.textLength(), result.totalBytes());
                
                sendEvent(emitter, EVENT_COMPLETE, Map.of(
                    "sessionId", sessionId,
                    "totalChunks", result.totalChunks(),
                    "totalBytes", result.totalBytes(),
                    "cancelled", result.cancelled(),
                    "durationMs", System.currentTimeMillis() - session.startTime()
                ));
                
                emitter.complete();
            }
            
            activeSessions.remove(sessionId);
        });
        
        return emitter;
    }
    
    /**
     * Cancel an active streaming session.
     * 
     * @param sessionId Session to cancel
     * @return true if session was found and cancelled
     */
    public boolean cancelSession(String sessionId) {
        StreamingSession session = activeSessions.get(sessionId);
        if (session == null) {
            log.warn("[StreamingTTS] Cannot cancel - session not found: {}", sessionId);
            return false;
        }
        
        log.info("[StreamingTTS] Cancelling session {}", sessionId);
        
        // Cancel the Gemini Live client (stops WebSocket connection to Gemini API)
        try {
            session.client().cancel();
            log.debug("[StreamingTTS] Cancelled GeminiLiveClient for session {}", sessionId);
        } catch (Exception e) {
            log.warn("[StreamingTTS] Error cancelling GeminiLiveClient for session {}", sessionId, e);
        }
        
        // Complete the SSE emitter
        try {
            sendEvent(session.emitter(), EVENT_STATUS, Map.of(
                "status", "cancelled",
                "sessionId", sessionId
            ));
            session.emitter().complete();
        } catch (Exception e) {
            log.debug("[StreamingTTS] Error completing emitter during cancel", e);
        }
        
        activeSessions.remove(sessionId);
        return true;
    }
    
    /**
     * Check if a session is active.
     */
    public boolean isSessionActive(String sessionId) {
        return activeSessions.containsKey(sessionId);
    }
    
    /**
     * Get count of active sessions.
     */
    public int getActiveSessionCount() {
        return activeSessions.size();
    }
    
    /**
     * Send an audio chunk via SSE.
     */
    private void sendAudioChunk(SseEmitter emitter, String sessionId, GeminiLiveClient.AudioChunk chunk) {
        try {
            // Encode PCM data as base64 for transport
            String base64Audio = java.util.Base64.getEncoder().encodeToString(chunk.pcmData());
            
            // Log first few chunks for debugging
            if (chunk.index() < 5) {
                log.info("[StreamingTTS DEBUG] Sending chunk {} for session {}: {} bytes", 
                    chunk.index(), sessionId, chunk.pcmData().length);
            }
            
            sendEvent(emitter, EVENT_AUDIO, Map.of(
                "sessionId", sessionId,
                "index", chunk.index(),
                "data", base64Audio,
                "bytes", chunk.pcmData().length
            ));
            
        } catch (IllegalStateException e) {
            // Emitter already completed - this is expected when client disconnects early
            // Log at debug level to avoid noise
            log.debug("[StreamingTTS] Cannot send chunk {} for session {} - emitter completed (client may have disconnected)", 
                chunk.index(), sessionId);
        } catch (Exception e) {
            log.error("[StreamingTTS] Failed to send audio chunk {} for session {}", 
                chunk.index(), sessionId, e);
        }
    }
    
    /**
     * Send an SSE event.
     */
    private void sendEvent(SseEmitter emitter, String eventType, Object data) {
        try {
            String jsonData = objectMapper.writeValueAsString(data);
            emitter.send(SseEmitter.event()
                .name(eventType)
                .data(jsonData));
        } catch (IOException e) {
            log.error("[StreamingTTS] Failed to send SSE event: {}", eventType, e);
        }
    }
    
    /**
     * Record TTS cost to user's tariff balance.
     * Uses estimated token counts based on text length and audio bytes.
     * 
     * @param sessionId User's session ID for tariff lookup
     * @param textLength Length of input text in characters
     * @param audioBytes Total audio bytes streamed
     */
    private void recordTariffCost(String sessionId, int textLength, int audioBytes) {
        try {
            // Estimate input tokens from text length (~1 token per 4 chars)
            int estimatedInputTokens = (int) Math.ceil(textLength / CHARS_PER_INPUT_TOKEN);
            
            // Estimate output tokens from audio bytes
            // 24kHz 16-bit mono = 48KB/sec, Gemini charges ~600 audio tokens/sec
            int estimatedOutputTokens = (int) Math.ceil(audioBytes / BYTES_PER_OUTPUT_TOKEN);
            
            log.info("[StreamingTTS] Recording tariff for session {}: textLen={}, audioBytes={}, " +
                    "estimatedInputTokens={}, estimatedOutputTokens={}",
                sessionId, textLength, audioBytes, estimatedInputTokens, estimatedOutputTokens);
            
            tariffService.recordTtsCost(sessionId, estimatedInputTokens, estimatedOutputTokens);
            
        } catch (Exception e) {
            log.warn("[StreamingTTS] Failed to record tariff cost for session {}: {}", 
                sessionId, e.getMessage());
        }
    }
}


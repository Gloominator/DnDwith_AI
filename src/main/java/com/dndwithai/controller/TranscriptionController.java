package com.dndwithai.controller;

import com.dndwithai.service.TranscriptionService;
import com.dndwithai.service.TariffService;
import lombok.Data;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.Map;

@RestController
@RequiredArgsConstructor
@Slf4j
public class TranscriptionController {

    private final TranscriptionService transcriptionService;
    private final TariffService tariffService;

    // Max audio payload size: ~40 seconds at typical bitrate ≈ 800KB base64
    private static final int MAX_AUDIO_BASE64_LENGTH = 1_100_000;

    @PostMapping("/transcribe")
    public ResponseEntity<?> transcribe(@RequestBody TranscriptionRequest request) {
        try {
            log.info("[Transcription] POST /transcribe received");

            // Validate request
            if (request == null || request.getAudioBase64() == null || request.getAudioBase64().isBlank()) {
                log.warn("[Transcription] Missing audio data");
                return ResponseEntity.badRequest().body(Map.of("error", "Audio data is required"));
            }

            // Check payload size
            if (request.getAudioBase64().length() > MAX_AUDIO_BASE64_LENGTH) {
                log.warn("[Transcription] Audio too large: {} chars (max: {})", 
                        request.getAudioBase64().length(), MAX_AUDIO_BASE64_LENGTH);
                return ResponseEntity.badRequest().body(Map.of("error", "Audio file too large (max 40 seconds)"));
            }

            String mimeType = request.getMimeType();
            if (mimeType == null || mimeType.isBlank()) {
                mimeType = "audio/webm";
            }

            log.info("[Transcription] Processing audio: {} chars, mimeType: {}", 
                    request.getAudioBase64().length(), mimeType);

            TranscriptionService.SttResult result = transcriptionService.transcribeAudio(request.getAudioBase64(), mimeType);

            log.info("[Transcription] Success, transcribed {} characters (input: {} tokens, output: {} tokens)", 
                    result.text() != null ? result.text().length() : 0, result.inputTokens(), result.outputTokens());

            // Record STT cost to user's tariff balance (based on actual token usage)
            if (request.getSessionId() != null && !request.getSessionId().isBlank()) {
                try {
                    tariffService.recordSttCost(request.getSessionId(), result.inputTokens(), result.outputTokens());
                } catch (Exception e) {
                    log.warn("[Transcription] Failed to record STT cost: {}", e.getMessage());
                }
            }

            return ResponseEntity.ok(new TranscriptionResponse(result.text() != null ? result.text() : ""));

        } catch (IllegalArgumentException e) {
            log.warn("[Transcription] Validation error: {}", e.getMessage());
            return ResponseEntity.badRequest().body(Map.of("error", e.getMessage()));
        } catch (Exception e) {
            log.error("[Transcription] Failed to transcribe audio", e);
            return ResponseEntity.internalServerError().body(Map.of("error", "Transcription failed: " + e.getMessage()));
        }
    }

    @Data
    public static class TranscriptionRequest {
        private String audioBase64;
        private String mimeType;
        private String sessionId;  // For tariff cost tracking
    }

    @Data
    public static class TranscriptionResponse {
        private final String text;
        
        public TranscriptionResponse(String text) {
            this.text = text;
        }
    }
}


package com.dndwithai.controller;

import com.dndwithai.service.TextToSpeechService;
import com.dndwithai.service.TariffService;
import lombok.Data;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

@RestController
@RequiredArgsConstructor
@Slf4j
@RequestMapping("/tts")
public class TextToSpeechController {

    private final TextToSpeechService textToSpeechService;
    private final TariffService tariffService;

    /**
     * Synthesize speech from text.
     * Returns MP3 audio bytes directly.
     */
    @PostMapping("/synthesize")
    public ResponseEntity<?> synthesize(@RequestBody SynthesizeRequest request) {
        try {
            log.info("[TTS] POST /tts/synthesize received");

            // Validate request
            if (request == null || request.getText() == null || request.getText().isBlank()) {
                log.warn("[TTS] Missing text");
                return ResponseEntity.badRequest().body(Map.of("error", "Text is required"));
            }

            // Check text length
            if (request.getText().length() > TextToSpeechService.MAX_TEXT_LENGTH) {
                log.warn("[TTS] Text too long: {} chars (max: {})",
                        request.getText().length(), TextToSpeechService.MAX_TEXT_LENGTH);
                return ResponseEntity.badRequest().body(Map.of(
                        "error", String.format("Text too long (max %d characters, got %d)",
                                TextToSpeechService.MAX_TEXT_LENGTH, request.getText().length())
                ));
            }

            log.info("[TTS] Synthesizing: text={}chars, voice={}, prompt={}chars",
                    request.getText().length(),
                    request.getVoice() != null ? request.getVoice() : "default",
                    request.getPrompt() != null ? request.getPrompt().length() : 0);

            TextToSpeechService.TtsResult result = textToSpeechService.synthesizeSpeech(
                    request.getText(),
                    request.getVoice(),
                    request.getPrompt()
            );

            log.info("[TTS] Success, returning {} bytes of audio (input: {} tokens, output: {} tokens)", 
                    result.audioData().length, result.inputTokens(), result.outputTokens());
            
            // Record TTS cost to user's tariff balance (based on actual token usage)
            if (request.getSessionId() != null && !request.getSessionId().isBlank()) {
                try {
                    tariffService.recordTtsCost(request.getSessionId(), result.inputTokens(), result.outputTokens());
                } catch (Exception e) {
                    log.warn("[TTS] Failed to record TTS cost: {}", e.getMessage());
                }
            }

            HttpHeaders headers = new HttpHeaders();
            // Gemini TTS returns PCM which we convert to WAV
            headers.setContentType(MediaType.parseMediaType("audio/wav"));
            headers.setContentLength(result.audioData().length);
            // Allow caching for repeated plays of same message
            headers.setCacheControl("private, max-age=3600");

            return ResponseEntity.ok()
                    .headers(headers)
                    .body(result.audioData());

        } catch (IllegalArgumentException e) {
            log.warn("[TTS] Validation error: {}", e.getMessage());
            return ResponseEntity.badRequest().body(Map.of("error", e.getMessage()));
        } catch (Exception e) {
            log.error("[TTS] Failed to synthesize speech", e);
            return ResponseEntity.internalServerError()
                    .body(Map.of("error", "Speech synthesis failed: " + e.getMessage()));
        }
    }

    /**
     * Get list of available voices with their descriptions.
     */
    @GetMapping("/voices")
    public ResponseEntity<List<VoiceResponse>> getVoices() {
        log.info("[TTS] GET /tts/voices");
        List<VoiceResponse> voices = TextToSpeechService.getAvailableVoices().stream()
                .map(v -> new VoiceResponse(v.name(), v.description()))
                .toList();
        return ResponseEntity.ok(voices);
    }

    @Data
    public static class SynthesizeRequest {
        private String text;
        private String voice;
        private String prompt;
        private String sessionId;  // For tariff cost tracking
    }

    @Data
    public static class VoiceResponse {
        private final String name;
        private final String description;

        public VoiceResponse(String name, String description) {
            this.name = name;
            this.description = description;
        }
    }
}


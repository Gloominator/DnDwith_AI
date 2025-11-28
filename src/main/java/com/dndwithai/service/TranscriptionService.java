package com.dndwithai.service;

import com.dndwithai.config.GeminiConfig;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.io.IOException;

@Service
@Slf4j
@RequiredArgsConstructor
public class TranscriptionService {

    private final GeminiClient geminiClient;
    private final GeminiConfig geminiConfig;
    private final ObjectMapper objectMapper;

    /**
     * Result of STT transcription including text and token usage for billing.
     */
    public record SttResult(String text, int inputTokens, int outputTokens) {}

    /**
     * Transcribes audio using Gemini 2.0 Flash Lite.
     *
     * @param audioBase64 Base64-encoded audio data
     * @param mimeType    MIME type of the audio (e.g., "audio/webm", "audio/mp4")
     * @return SttResult with transcribed text and token usage
     * @throws IOException if API call fails
     */
    public SttResult transcribeAudio(String audioBase64, String mimeType) throws IOException {
        if (audioBase64 == null || audioBase64.isBlank()) {
            throw new IllegalArgumentException("Audio data is required");
        }
        if (mimeType == null || mimeType.isBlank()) {
            mimeType = "audio/webm"; // Default for MediaRecorder
        }

        log.info("[Transcription] Starting transcription, audio size: {} chars, mimeType: {}", 
                audioBase64.length(), mimeType);

        // Build Gemini multimodal request
        ObjectNode requestBody = objectMapper.createObjectNode();
        
        // Contents array with one part containing audio + text prompt
        ArrayNode contents = requestBody.putArray("contents");
        ObjectNode content = contents.addObject();
        ArrayNode parts = content.putArray("parts");
        
        // Part 1: Audio inline data
        ObjectNode audioPart = parts.addObject();
        ObjectNode inlineData = audioPart.putObject("inline_data");
        inlineData.put("mime_type", mimeType);
        inlineData.put("data", audioBase64);
        
        // Part 2: Text prompt
        ObjectNode textPart = parts.addObject();
        textPart.put("text", "Transcribe this exactly");
        
        // Generation config
        ObjectNode generationConfig = requestBody.putObject("generationConfig");
        generationConfig.put("maxOutputTokens", 2048);
        
        String jsonBody = objectMapper.writeValueAsString(requestBody);
        
        // Build URL with API key
        String url = geminiConfig.getUrlFlashLite() + "?key=" + geminiConfig.getKey();
        
        log.info("[Transcription] Calling Gemini Flash Lite API");
        long startTime = System.currentTimeMillis();
        
        String response = geminiClient.postJsonWithRetries(url, jsonBody);
        
        long elapsed = System.currentTimeMillis() - startTime;
        log.info("[Transcription] API response received in {}ms", elapsed);
        
        // Extract token usage for billing
        int[] tokenUsage = extractTokenUsage(response);
        int inputTokens = tokenUsage[0];
        int outputTokens = tokenUsage[1];
        
        // Parse response and extract text
        String transcribedText = extractTextFromResponse(response);
        log.info("[Transcription] Transcribed {} characters, inputTokens={}, outputTokens={}", 
                transcribedText != null ? transcribedText.length() : 0, inputTokens, outputTokens);
        
        return new SttResult(transcribedText != null ? transcribedText : "", inputTokens, outputTokens);
    }

    /**
     * Extracts token usage from Gemini response for billing.
     * @return int[2] with [inputTokens, outputTokens]
     */
    private int[] extractTokenUsage(String response) {
        try {
            JsonNode root = objectMapper.readTree(response);
            JsonNode usageMetadata = root.path("usageMetadata");
            
            int promptTokens = usageMetadata.path("promptTokenCount").asInt(0);
            int candidatesTokens = usageMetadata.path("candidatesTokenCount").asInt(0);
            
            log.info("[Transcription] Token usage: promptTokens(audio)={}, candidatesTokens(text)={}", 
                    promptTokens, candidatesTokens);
            
            return new int[] { promptTokens, candidatesTokens };
        } catch (Exception e) {
            log.warn("[Transcription] Failed to extract token usage: {}", e.getMessage());
            return new int[] { 0, 0 };
        }
    }

    private String extractTextFromResponse(String response) {
        try {
            JsonNode root = objectMapper.readTree(response);
            JsonNode candidates = root.path("candidates");
            if (candidates.isArray() && !candidates.isEmpty()) {
                JsonNode firstCandidate = candidates.get(0);
                JsonNode content = firstCandidate.path("content");
                JsonNode parts = content.path("parts");
                if (parts.isArray() && !parts.isEmpty()) {
                    JsonNode textNode = parts.get(0).path("text");
                    if (!textNode.isMissingNode()) {
                        return textNode.asText();
                    }
                }
            }
            log.warn("[Transcription] Could not extract text from response: {}", 
                    response.length() > 500 ? response.substring(0, 500) + "..." : response);
            return null;
        } catch (Exception e) {
            log.error("[Transcription] Failed to parse response", e);
            return null;
        }
    }
}


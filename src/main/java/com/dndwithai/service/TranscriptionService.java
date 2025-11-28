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
     * Transcribes audio using Gemini 2.0 Flash Lite.
     *
     * @param audioBase64 Base64-encoded audio data
     * @param mimeType    MIME type of the audio (e.g., "audio/webm", "audio/mp4")
     * @return Transcribed text
     * @throws IOException if API call fails
     */
    public String transcribeAudio(String audioBase64, String mimeType) throws IOException {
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
        
        // Parse response and extract text
        String transcribedText = extractTextFromResponse(response);
        log.info("[Transcription] Transcribed {} characters", 
                transcribedText != null ? transcribedText.length() : 0);
        
        return transcribedText != null ? transcribedText : "";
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


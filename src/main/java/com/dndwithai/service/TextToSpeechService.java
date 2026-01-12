package com.dndwithai.service;

import com.dndwithai.config.GeminiConfig;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.util.Base64;

@Service
@Slf4j
@RequiredArgsConstructor
public class TextToSpeechService {

    private final OkHttpClient okHttpClient;
    private final GeminiConfig geminiConfig;
    private final ObjectMapper objectMapper;

    // Maximum text length for TTS (5000 characters)
    public static final int MAX_TEXT_LENGTH = 5000;

    // Default voice if none specified
    public static final String DEFAULT_VOICE = "Kore";

    // Default style prompt for DM narration
    public static final String DEFAULT_PROMPT = "Speak as a dungeon master narrating an adventure";

    /**
     * Result of TTS synthesis including audio and token usage for billing.
     */
    public record TtsResult(byte[] audioData, int inputTokens, int outputTokens) {}

    /**
     * Synthesizes speech from text using Gemini TTS via the Generative Language API.
     *
     * @param text   The text to convert to speech (max 5000 chars)
     * @param voice  The voice name (e.g., "Kore", "Charon", "Fenrir")
     * @param prompt Style instructions (e.g., "speak in a mysterious tone")
     * @return TtsResult with audio data and token usage
     * @throws IOException           if API call fails
     * @throws IllegalArgumentException if text exceeds max length
     */
    public TtsResult synthesizeSpeech(String text, String voice, String prompt) throws IOException {
        if (text == null || text.isBlank()) {
            throw new IllegalArgumentException("Text is required for speech synthesis");
        }

        if (text.length() > MAX_TEXT_LENGTH) {
            throw new IllegalArgumentException(
                    String.format("Text exceeds maximum length of %d characters (got %d)", 
                            MAX_TEXT_LENGTH, text.length()));
        }

        // Use defaults if not provided
        String effectiveVoice = (voice != null && !voice.isBlank()) ? voice : DEFAULT_VOICE;
        String effectivePrompt = (prompt != null && !prompt.isBlank()) ? prompt : DEFAULT_PROMPT;

        log.info("[TTS] Starting synthesis: text={}chars, voice={}, prompt={}chars",
                text.length(), effectiveVoice, effectivePrompt.length());

        // Build Gemini TTS request body
        // Format: { contents: [{ parts: [{ text: "prompt\n\ntext" }] }], generationConfig: { responseModalities: ["AUDIO"], speechConfig: { voiceConfig: { prebuiltVoiceConfig: { voiceName: "Kore" } } } } }
        ObjectNode requestBody = objectMapper.createObjectNode();

        // Contents array with combined prompt + text
        ArrayNode contents = requestBody.putArray("contents");
        ObjectNode content = contents.addObject();
        ArrayNode parts = content.putArray("parts");
        ObjectNode textPart = parts.addObject();
        
        // Combine style prompt with the text to speak
        String combinedText = effectivePrompt + "\n\n" + text;
        textPart.put("text", combinedText);

        // Generation config for audio output
        ObjectNode generationConfig = requestBody.putObject("generationConfig");
        ArrayNode responseModalities = generationConfig.putArray("responseModalities");
        responseModalities.add("AUDIO");
        
        // Speech config with voice selection
        ObjectNode speechConfig = generationConfig.putObject("speechConfig");
        ObjectNode voiceConfig = speechConfig.putObject("voiceConfig");
        ObjectNode prebuiltVoiceConfig = voiceConfig.putObject("prebuiltVoiceConfig");
        prebuiltVoiceConfig.put("voiceName", effectiveVoice);

        String jsonBody = objectMapper.writeValueAsString(requestBody);

        // Build URL with API key (using the same Generative Language API domain)
        String url = geminiConfig.getUrlTts() + "?key=" + geminiConfig.getKey();

        log.info("[TTS] Calling Gemini TTS API at generativelanguage.googleapis.com");
        long startTime = System.currentTimeMillis();

        Request request = new Request.Builder()
                .url(url)
                .post(RequestBody.create(jsonBody, MediaType.parse("application/json")))
                .addHeader("Content-Type", "application/json")
                .build();

        try (Response response = okHttpClient.newCall(request).execute()) {
            long elapsed = System.currentTimeMillis() - startTime;
            int code = response.code();

            String responseBody = response.body() != null ? response.body().string() : "";

            if (code >= 200 && code < 300) {
                // Extract token usage for billing
                int[] tokenUsage = extractTokenUsage(responseBody);
                int inputTokens = tokenUsage[0];
                int outputTokens = tokenUsage[1];
                
                byte[] audioBytes = extractAudioFromGeminiResponse(responseBody);
                log.info("[TTS] Synthesis complete: {}ms, audio={}bytes, inputTokens={}, outputTokens={}", 
                        elapsed, audioBytes.length, inputTokens, outputTokens);
                return new TtsResult(audioBytes, inputTokens, outputTokens);
            }

            log.error("[TTS] API error: code={}, elapsed={}ms, body={}", code, elapsed, 
                    responseBody.length() > 500 ? responseBody.substring(0, 500) : responseBody);
            throw new IOException("TTS API returned error code: " + code + " - " + responseBody);
        }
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
            
            // For TTS, candidatesTokenCount represents audio tokens
            log.info("[TTS] Token usage: promptTokens={}, candidatesTokens(audio)={}", 
                    promptTokens, candidatesTokens);
            
            return new int[] { promptTokens, candidatesTokens };
        } catch (Exception e) {
            log.warn("[TTS] Failed to extract token usage: {}", e.getMessage());
            return new int[] { 0, 0 };
        }
    }

    /**
     * Extracts audio data from Gemini API response and converts to WAV if needed.
     * Response format: { candidates: [{ content: { parts: [{ inlineData: { mimeType: "audio/...", data: "base64..." } }] } }] }
     */
    private byte[] extractAudioFromGeminiResponse(String response) throws IOException {
        try {
            JsonNode root = objectMapper.readTree(response);
            JsonNode candidates = root.path("candidates");
            
            if (!candidates.isArray() || candidates.isEmpty()) {
                log.error("[TTS] No candidates in response: {}", 
                        response.length() > 500 ? response.substring(0, 500) : response);
                throw new IOException("No candidates in TTS response");
            }

            JsonNode firstCandidate = candidates.get(0);
            JsonNode content = firstCandidate.path("content");
            JsonNode parts = content.path("parts");

            if (!parts.isArray() || parts.isEmpty()) {
                log.error("[TTS] No parts in response content");
                throw new IOException("No audio parts in TTS response");
            }

            // Find the part with inlineData (audio)
            for (JsonNode part : parts) {
                JsonNode inlineData = part.path("inlineData");
                if (!inlineData.isMissingNode() && !inlineData.isNull()) {
                    String mimeType = inlineData.path("mimeType").asText("");
                    String base64Data = inlineData.path("data").asText("");
                    
                    if (base64Data.isEmpty()) {
                        continue;
                    }
                    
                    log.info("[TTS] Found audio data, mimeType={}, dataLength={}", mimeType, base64Data.length());
                    byte[] rawAudio = Base64.getDecoder().decode(base64Data);
                    
                    // Gemini returns raw PCM (L16) - convert to WAV for browser playback
                    if (mimeType.contains("L16") || mimeType.contains("pcm") || mimeType.contains("linear")) {
                        // Extract sample rate from mimeType (e.g., "audio/L16;codec=pcm;rate=24000")
                        int sampleRate = 24000; // Default
                        if (mimeType.contains("rate=")) {
                            try {
                                String rateStr = mimeType.substring(mimeType.indexOf("rate=") + 5);
                                int endIdx = rateStr.indexOf(';');
                                if (endIdx > 0) rateStr = rateStr.substring(0, endIdx);
                                sampleRate = Integer.parseInt(rateStr.trim());
                            } catch (Exception e) {
                                log.warn("[TTS] Could not parse sample rate from mimeType, using default 24000");
                            }
                        }
                        log.info("[TTS] Converting PCM to WAV, sampleRate={}, pcmBytes={}", sampleRate, rawAudio.length);
                        return convertPcmToWav(rawAudio, sampleRate, 1, 16);
                    }
                    
                    return rawAudio;
                }
            }

            log.error("[TTS] No inlineData found in any part: {}", 
                    response.length() > 500 ? response.substring(0, 500) : response);
            throw new IOException("No audio data in TTS response");

        } catch (IllegalArgumentException e) {
            log.error("[TTS] Failed to decode base64 audio", e);
            throw new IOException("Failed to decode audio content", e);
        }
    }
    
    /**
     * Converts raw PCM audio data to WAV format by adding proper headers.
     * This allows browsers to play the audio directly.
     */
    private byte[] convertPcmToWav(byte[] pcmData, int sampleRate, int channels, int bitsPerSample) {
        int byteRate = sampleRate * channels * bitsPerSample / 8;
        int blockAlign = channels * bitsPerSample / 8;
        int dataSize = pcmData.length;
        int fileSize = 36 + dataSize;
        
        byte[] wav = new byte[44 + dataSize];
        
        // RIFF header
        wav[0] = 'R'; wav[1] = 'I'; wav[2] = 'F'; wav[3] = 'F';
        writeInt(wav, 4, fileSize);
        wav[8] = 'W'; wav[9] = 'A'; wav[10] = 'V'; wav[11] = 'E';
        
        // fmt subchunk
        wav[12] = 'f'; wav[13] = 'm'; wav[14] = 't'; wav[15] = ' ';
        writeInt(wav, 16, 16); // Subchunk1Size (16 for PCM)
        writeShort(wav, 20, (short) 1); // AudioFormat (1 = PCM)
        writeShort(wav, 22, (short) channels);
        writeInt(wav, 24, sampleRate);
        writeInt(wav, 28, byteRate);
        writeShort(wav, 32, (short) blockAlign);
        writeShort(wav, 34, (short) bitsPerSample);
        
        // data subchunk
        wav[36] = 'd'; wav[37] = 'a'; wav[38] = 't'; wav[39] = 'a';
        writeInt(wav, 40, dataSize);
        
        // Copy PCM data
        System.arraycopy(pcmData, 0, wav, 44, dataSize);
        
        return wav;
    }
    
    private void writeInt(byte[] data, int offset, int value) {
        data[offset] = (byte) (value & 0xff);
        data[offset + 1] = (byte) ((value >> 8) & 0xff);
        data[offset + 2] = (byte) ((value >> 16) & 0xff);
        data[offset + 3] = (byte) ((value >> 24) & 0xff);
    }
    
    private void writeShort(byte[] data, int offset, short value) {
        data[offset] = (byte) (value & 0xff);
        data[offset + 1] = (byte) ((value >> 8) & 0xff);
    }

    /**
     * Lists available voice options with their characteristics.
     * Based on Gemini TTS documentation.
     */
    public static java.util.List<VoiceInfo> getAvailableVoices() {
        return java.util.List.of(
            new VoiceInfo("Aoede", "Warm, engaging - great for storytelling"),
            new VoiceInfo("Charon", "Deep, authoritative - dramatic narration"),
            new VoiceInfo("Fenrir", "Bold, dramatic - epic moments"),
            new VoiceInfo("Kore", "Clear, neutral - versatile default"),
            new VoiceInfo("Leda", "Soft, gentle - calm descriptions"),
            new VoiceInfo("Orus", "Rich, resonant - commanding presence"),
            new VoiceInfo("Puck", "Playful, light - whimsical scenes"),
            new VoiceInfo("Zephyr", "Airy, mysterious - ethereal tone"),
            new VoiceInfo("Callirrhoe", "Flowing, melodic - poetic narration"),
            new VoiceInfo("Autonoe", "Bright, clear - lively conversations"),
            new VoiceInfo("Enceladus", "Powerful, deep - imposing characters"),
            new VoiceInfo("Iapetus", "Grave, serious - dark themes"),
            new VoiceInfo("Umbriel", "Shadowy, hushed - suspenseful moments"),
            new VoiceInfo("Algenib", "Gravelly, lower pitch - deep narration"),
            new VoiceInfo("Algieba", "Warm, friendly - welcoming tone"),
            new VoiceInfo("Despina", "Quick, energetic - action sequences"),
            new VoiceInfo("Erinome", "Mysterious, alluring - intrigue"),
            new VoiceInfo("Gacrux", "Steady, reliable - exposition"),
            new VoiceInfo("Hydra", "Serpentine, sinister - villains"),
            new VoiceInfo("Laomedeia", "Noble, dignified - royalty"),
            new VoiceInfo("Pulcherrima", "Beautiful, elegant - refined speech"),
            new VoiceInfo("Achird", "Crisp, precise - formal announcements"),
            new VoiceInfo("Zubenelgenubi", "Exotic, unique - otherworldly beings"),
            new VoiceInfo("Vindemiatrix", "Aged, wise - elder characters"),
            new VoiceInfo("Sadachbia", "Hopeful, uplifting - triumphant moments"),
            new VoiceInfo("Sadaltager", "Melancholic, wistful - emotional scenes"),
            new VoiceInfo("Sulafat", "Fiery, passionate - intense dialogue"),
            new VoiceInfo("Schedar", "Regal, commanding - authority figures"),
            new VoiceInfo("Alnilam", "Celestial, grand - cosmic themes"),
            new VoiceInfo("Rasalas", "Gruff, rugged - battle-hardened warriors"),
            new VoiceInfo("Achernar", "Swift, urgent - time-sensitive narration")
        );
    }

    /**
     * Voice information record for API consumers.
     */
    public record VoiceInfo(String name, String description) {}
}

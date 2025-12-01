package com.dndwithai.service.streaming;

import com.dndwithai.config.GeminiConfig;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import lombok.extern.slf4j.Slf4j;
import okhttp3.*;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.Base64;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;

/**
 * WebSocket client for Gemini Live API streaming TTS.
 * 
 * Connects to Gemini's bidirectional streaming API to receive audio chunks
 * in real-time as text is converted to speech.
 * 
 * Usage:
 * <pre>
 * GeminiLiveClient client = new GeminiLiveClient(okHttpClient, geminiConfig, objectMapper);
 * client.streamTts(text, voice, prompt, audioChunk -> {
 *     // Send chunk to frontend via SSE
 * }).whenComplete((result, error) -> {
 *     // Handle completion or error
 * });
 * </pre>
 */
@Slf4j
public class GeminiLiveClient {

    // WebSocket endpoint for Gemini Live API
    private static final String LIVE_API_URL = 
        "wss://generativelanguage.googleapis.com/ws/google.ai.generativelanguage.v1beta.GenerativeService.BidiGenerateContent";
    
    // Model for Live API with native audio output
    // See: https://ai.google.dev/gemini-api/docs/live
    private static final String LIVE_MODEL = "gemini-2.5-flash-native-audio-preview-09-2025";
    
    // Sample rate for output audio (24kHz, 16-bit, mono)
    public static final int OUTPUT_SAMPLE_RATE = 24000;
    public static final int OUTPUT_BITS_PER_SAMPLE = 16;
    public static final int OUTPUT_CHANNELS = 1;
    
    private final OkHttpClient okHttpClient;
    private final GeminiConfig geminiConfig;
    private final ObjectMapper objectMapper;
    
    // Track current session for cancellation
    private volatile StreamingSession currentSession;
    
    public GeminiLiveClient(OkHttpClient okHttpClient, GeminiConfig geminiConfig, ObjectMapper objectMapper) {
        this.okHttpClient = okHttpClient;
        this.geminiConfig = geminiConfig;
        this.objectMapper = objectMapper;
    }
    
    /**
     * Cancel the current streaming session if active.
     * Closes the WebSocket connection to Gemini API.
     */
    public void cancel() {
        StreamingSession session = this.currentSession;
        if (session != null) {
            log.info("[GeminiLive] Cancelling streaming session");
            session.cancel();
        }
    }
    
    /**
     * Result of a streaming TTS session.
     */
    public record StreamResult(int totalChunks, int totalBytes, boolean cancelled) {}
    
    /**
     * Audio chunk received from Gemini Live API.
     */
    public record AudioChunk(byte[] pcmData, int index) {}
    
    /**
     * Streams TTS audio from Gemini Live API.
     * 
     * @param text The text to convert to speech
     * @param voice Voice name (e.g., "Kore", "Puck")
     * @param prompt Style prompt (e.g., "Speak as a dungeon master")
     * @param onChunk Callback for each audio chunk received
     * @return CompletableFuture that completes when streaming is done
     */
    public CompletableFuture<StreamResult> streamTts(
            String text, 
            String voice, 
            String prompt,
            Consumer<AudioChunk> onChunk) {
        
        CompletableFuture<StreamResult> future = new CompletableFuture<>();
        
        // Build WebSocket URL with API key
        String wsUrl = LIVE_API_URL + "?key=" + geminiConfig.getKey();
        
        log.info("[GeminiLive] Starting streaming TTS: text={}chars, voice={}", text.length(), voice);
        
        Request request = new Request.Builder()
            .url(wsUrl)
            .build();
        
        // Create session state
        StreamingSession session = new StreamingSession(
            text, voice, prompt, onChunk, future, objectMapper
        );
        
        // Store for cancellation
        this.currentSession = session;
        
        // Connect with shorter timeouts for WebSocket
        OkHttpClient wsClient = okHttpClient.newBuilder()
            .readTimeout(60, TimeUnit.SECONDS)
            .pingInterval(30, TimeUnit.SECONDS)
            .build();
        
        wsClient.newWebSocket(request, session);
        
        // Clear session reference when done
        future.whenComplete((result, error) -> this.currentSession = null);
        
        return future;
    }
    
    /**
     * Internal WebSocket listener that manages the streaming session.
     */
    private static class StreamingSession extends WebSocketListener {
        
        private final String text;
        private final String voice;
        private final String prompt;
        private final Consumer<AudioChunk> onChunk;
        private final CompletableFuture<StreamResult> future;
        private final ObjectMapper objectMapper;
        
        private final AtomicBoolean setupComplete = new AtomicBoolean(false);
        private final AtomicBoolean cancelled = new AtomicBoolean(false);
        
        private int chunkIndex = 0;
        private int totalBytes = 0;
        
        private WebSocket webSocket;
        
        StreamingSession(
                String text,
                String voice,
                String prompt,
                Consumer<AudioChunk> onChunk,
                CompletableFuture<StreamResult> future,
                ObjectMapper objectMapper) {
            this.text = text;
            this.voice = voice;
            this.prompt = prompt;
            this.onChunk = onChunk;
            this.future = future;
            this.objectMapper = objectMapper;
        }
        
        /**
         * Cancel the streaming session.
         */
        public void cancel() {
            cancelled.set(true);
            if (webSocket != null) {
                webSocket.close(1000, "Cancelled by user");
            }
        }
        
        @Override
        public void onOpen(@NotNull WebSocket webSocket, @NotNull Response response) {
            this.webSocket = webSocket;
            log.info("[GeminiLive] WebSocket connected! Response code: {}", response.code());
            
            try {
                // Send setup message first
                String setupMessage = buildSetupMessage();
                log.info("[GeminiLive] Sending setup message: {}", setupMessage);
                boolean sent = webSocket.send(setupMessage);
                log.info("[GeminiLive] Setup message sent: {}", sent);
                
                // Set a timeout for setup response
                java.util.concurrent.CompletableFuture.delayedExecutor(30, TimeUnit.SECONDS)
                    .execute(() -> {
                        if (!setupComplete.get() && !future.isDone()) {
                            log.error("[GeminiLive] Timeout waiting for setupComplete from Gemini");
                            future.completeExceptionally(new RuntimeException("Timeout waiting for Gemini setup response"));
                            webSocket.close(1000, "Setup timeout");
                        }
                    });
            } catch (Exception e) {
                log.error("[GeminiLive] Failed to send setup message", e);
                future.completeExceptionally(e);
                webSocket.close(1000, "Setup failed");
            }
        }
        
        @Override
        public void onMessage(@NotNull WebSocket webSocket, @NotNull String text) {
            if (cancelled.get()) {
                return;
            }
            
            // Log all messages for debugging
            log.info("[GeminiLive] Received message: {}", 
                text.length() > 300 ? text.substring(0, 300) + "..." : text);
            
            try {
                JsonNode message = objectMapper.readTree(text);
                
                // Check for setup complete
                if (message.has("setupComplete")) {
                    log.info("[GeminiLive] Setup complete, sending content");
                    setupComplete.set(true);
                    
                    // Now send the actual content
                    String contentMessage = buildContentMessage();
                    log.info("[GeminiLive] Sending content message: {}", 
                        contentMessage.length() > 300 ? contentMessage.substring(0, 300) + "..." : contentMessage);
                    webSocket.send(contentMessage);
                    return;
                }
                
                // Check for server content (audio data)
                JsonNode serverContent = message.path("serverContent");
                if (!serverContent.isMissingNode()) {
                    log.debug("[GeminiLive] Processing serverContent");
                    processServerContent(serverContent);
                    
                    // Check if turn is complete
                    if (serverContent.path("turnComplete").asBoolean(false)) {
                        log.info("[GeminiLive] Turn complete, total chunks={}, bytes={}", chunkIndex, totalBytes);
                        webSocket.close(1000, "Complete");
                        future.complete(new StreamResult(chunkIndex, totalBytes, false));
                    }
                }
                
                // Check for errors
                if (message.has("error")) {
                    JsonNode errorNode = message.path("error");
                    String errorMsg = errorNode.path("message").asText("Unknown error");
                    int errorCode = errorNode.path("code").asInt(0);
                    log.error("[GeminiLive] Server error: code={}, message={}", errorCode, errorMsg);
                    future.completeExceptionally(new RuntimeException("Gemini Live API error: " + errorMsg));
                    webSocket.close(1000, "Error");
                }
                
            } catch (Exception e) {
                log.error("[GeminiLive] Failed to process message: {}", text.substring(0, Math.min(200, text.length())), e);
            }
        }
        
        @Override
        public void onMessage(@NotNull WebSocket webSocket, @NotNull okio.ByteString bytes) {
            // Handle binary messages - might contain audio data directly
            log.info("[GeminiLive] Received binary message: {} bytes", bytes.size());
            
            if (cancelled.get()) {
                return;
            }
            
            // Try to parse as JSON first (some APIs send JSON as binary)
            try {
                String text = bytes.utf8();
                log.info("[GeminiLive] Binary message as text: {}", 
                    text.length() > 300 ? text.substring(0, 300) + "..." : text);
                
                // Process as text message
                JsonNode message = objectMapper.readTree(text);
                
                if (message.has("setupComplete")) {
                    log.info("[GeminiLive] Setup complete (from binary), sending content");
                    setupComplete.set(true);
                    String contentMessage = buildContentMessage();
                    webSocket.send(contentMessage);
                    return;
                }
                
                JsonNode serverContent = message.path("serverContent");
                if (!serverContent.isMissingNode()) {
                    processServerContent(serverContent);
                    if (serverContent.path("turnComplete").asBoolean(false)) {
                        log.info("[GeminiLive] Turn complete (from binary), chunks={}, bytes={}", chunkIndex, totalBytes);
                        webSocket.close(1000, "Complete");
                        future.complete(new StreamResult(chunkIndex, totalBytes, false));
                    }
                }
            } catch (Exception e) {
                // Not JSON, might be raw audio data
                log.info("[GeminiLive] Binary data is not JSON, treating as raw audio");
                byte[] audioData = bytes.toByteArray();
                totalBytes += audioData.length;
                onChunk.accept(new AudioChunk(audioData, chunkIndex++));
            }
        }
        
        @Override
        public void onFailure(@NotNull WebSocket webSocket, @NotNull Throwable t, @Nullable Response response) {
            String responseInfo = "null";
            if (response != null) {
                responseInfo = String.format("code=%d, message=%s", response.code(), response.message());
                try {
                    if (response.body() != null) {
                        responseInfo += ", body=" + response.body().string();
                    }
                } catch (Exception e) {
                    // ignore
                }
            }
            log.error("[GeminiLive] WebSocket failure! Response: {}", responseInfo, t);
            if (!future.isDone()) {
                future.completeExceptionally(t);
            }
        }
        
        @Override
        public void onClosing(@NotNull WebSocket webSocket, int code, @NotNull String reason) {
            log.info("[GeminiLive] WebSocket closing: code={}, reason={}", code, reason);
            webSocket.close(code, reason);
        }
        
        @Override
        public void onClosed(@NotNull WebSocket webSocket, int code, @NotNull String reason) {
            log.info("[GeminiLive] WebSocket closed: code={}, reason={}", code, reason);
            if (!future.isDone()) {
                if (cancelled.get()) {
                    future.complete(new StreamResult(chunkIndex, totalBytes, true));
                } else {
                    future.complete(new StreamResult(chunkIndex, totalBytes, false));
                }
            }
        }
        
        /**
         * Build the initial setup message for the session.
         */
        private String buildSetupMessage() throws Exception {
            ObjectNode setup = objectMapper.createObjectNode();
            ObjectNode setupNode = setup.putObject("setup");
            
            // Model
            setupNode.put("model", "models/" + LIVE_MODEL);
            
            // Generation config
            ObjectNode generationConfig = setupNode.putObject("generationConfig");
            ArrayNode responseModalities = generationConfig.putArray("responseModalities");
            responseModalities.add("AUDIO");
            
            // Speech config with voice
            ObjectNode speechConfig = generationConfig.putObject("speechConfig");
            ObjectNode voiceConfig = speechConfig.putObject("voiceConfig");
            ObjectNode prebuiltVoiceConfig = voiceConfig.putObject("prebuiltVoiceConfig");
            prebuiltVoiceConfig.put("voiceName", voice != null && !voice.isBlank() ? voice : "Kore");
            
            // System instruction - tell it to be a TTS system that reads text aloud
            // Combine the style prompt with TTS instructions
            String systemPrompt = "You are a text-to-speech system. Your ONLY job is to read aloud the exact text the user provides. " +
                "Do not add any commentary, greetings, or responses. Simply narrate the provided text exactly as written. " +
                (prompt != null && !prompt.isBlank() ? "Style: " + prompt : "");
            
            ObjectNode systemInstruction = setupNode.putObject("systemInstruction");
            ArrayNode parts = systemInstruction.putArray("parts");
            ObjectNode textPart = parts.addObject();
            textPart.put("text", systemPrompt);
            
            return objectMapper.writeValueAsString(setup);
        }
        
        /**
         * Build the content message with the text to speak.
         * Try using realtimeInput with text field for Live API.
         */
        private String buildContentMessage() throws Exception {
            ObjectNode message = objectMapper.createObjectNode();
            
            // Try realtimeInput format (for Live API)
            ObjectNode realtimeInput = message.putObject("realtimeInput");
            // The text to speak - prefix with instruction
            realtimeInput.put("text", "Read this text aloud:\n\n" + this.text);
            
            String msg = objectMapper.writeValueAsString(message);
            log.info("[GeminiLive] Built content message (realtimeInput): {}", 
                msg.length() > 200 ? msg.substring(0, 200) + "..." : msg);
            
            return msg;
        }
        
        /**
         * Alternative: Build using clientContent format (conversation style).
         */
        private String buildClientContentMessage() throws Exception {
            ObjectNode message = objectMapper.createObjectNode();
            ObjectNode clientContent = message.putObject("clientContent");
            
            // Turns array with the text
            ArrayNode turns = clientContent.putArray("turns");
            ObjectNode turn = turns.addObject();
            turn.put("role", "user");
            
            ArrayNode parts = turn.putArray("parts");
            ObjectNode textPart = parts.addObject();
            textPart.put("text", "Read this text aloud:\n\n" + this.text);
            
            // Mark as end of turn to trigger response
            clientContent.put("turnComplete", true);
            
            return objectMapper.writeValueAsString(message);
        }
        
        /**
         * Process server content containing audio chunks.
         */
        private void processServerContent(JsonNode serverContent) {
            // Model turn contains the audio data
            JsonNode modelTurn = serverContent.path("modelTurn");
            if (modelTurn.isMissingNode()) {
                return;
            }
            
            JsonNode parts = modelTurn.path("parts");
            if (!parts.isArray()) {
                return;
            }
            
            for (JsonNode part : parts) {
                JsonNode inlineData = part.path("inlineData");
                if (inlineData.isMissingNode()) {
                    continue;
                }
                
                String mimeType = inlineData.path("mimeType").asText("");
                String base64Data = inlineData.path("data").asText("");
                
                if (base64Data.isEmpty()) {
                    continue;
                }
                
                try {
                    byte[] pcmData = Base64.getDecoder().decode(base64Data);
                    totalBytes += pcmData.length;
                    
                    // Log first few chunks at INFO level for debugging
                    if (chunkIndex < 5) {
                        log.info("[GeminiLive DEBUG] Received audio chunk {}: {} bytes, mimeType={}", 
                            chunkIndex, pcmData.length, mimeType);
                    } else {
                        log.debug("[GeminiLive] Audio chunk {}: {} bytes, mimeType={}", 
                            chunkIndex, pcmData.length, mimeType);
                    }
                    
                    // Emit the chunk
                    onChunk.accept(new AudioChunk(pcmData, chunkIndex++));
                    
                } catch (Exception e) {
                    log.error("[GeminiLive] Failed to decode audio chunk", e);
                }
            }
        }
    }
}


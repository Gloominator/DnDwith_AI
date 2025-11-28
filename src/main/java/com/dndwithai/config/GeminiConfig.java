package com.dndwithai.config;

import lombok.Data;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import okhttp3.OkHttpClient;

import jakarta.annotation.PostConstruct;
import java.time.Duration;

@Configuration
@ConfigurationProperties(prefix = "gemini.api")
@Data
@Slf4j
public class GeminiConfig {

    private String key;

    private String url;
    // Optional override for Pro model endpoint (used by pro-test tariff - Gemini 3 Pro Preview)
    private String urlPro;
    // Stable Pro endpoint (used by pro-stable tariff - Gemini 2.5 Pro with full thinking)
    private String urlProStable;
    // Flash Lite endpoint (used for fast speech-to-text transcription)
    private String urlFlashLite;
    // Text-to-Speech API endpoint (Gemini TTS via Cloud Text-to-Speech API)
    private String urlTts;
    
    // Configurable maximum output tokens for Gemini responses
    // Global legacy cap (used as absolute upper bound)
    private Integer maxOutputTokens = 24000;

    // Per use-case caps (configurable in code; can be overridden via properties if desired)
    private Integer maxOutputTokensChat = 12000;
    private Integer maxOutputTokensSummary = 8000;
    
    @PostConstruct
    public void init() {
        log.info("=== GEMINI CONFIGURATION DEBUG ===");
        log.info("Environment GEMINI_API_KEY: {}", System.getenv("GEMINI_API_KEY") != null ? "EXISTS (length: " + System.getenv("GEMINI_API_KEY").length() + ")" : "NOT_SET");
        log.info("Property gemini.api.key: {}", System.getProperty("gemini.api.key"));
        log.info("Config key field: {}", key != null && !key.isEmpty() && !key.equals("NOT_SET") ? "EXISTS (length: " + key.length() + ")" : "EMPTY (value: '" + key + "')");
        log.info("Gemini API URL (flash/default): {}", url);
        log.info("Gemini API URL (pro/override): {}", urlPro);
        log.info("Gemini API URL (flash-lite/stt): {}", urlFlashLite);
        log.info("Gemini API URL (tts): {}", urlTts);
        log.info("Gemini maxOutputTokens (legacy cap): {}", maxOutputTokens);
        log.info("Gemini caps: chat={}, summary={}", maxOutputTokensChat, maxOutputTokensSummary);
        log.info("=== END DEBUG ===");
    }
    
    @Bean
    public OkHttpClient okHttpClient() {
        return new OkHttpClient.Builder()
                .connectTimeout(Duration.ofSeconds(10))
                .readTimeout(Duration.ofSeconds(180))
                .writeTimeout(Duration.ofSeconds(120))
                .build();
    }
}
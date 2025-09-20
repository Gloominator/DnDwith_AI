package com.dndwithai.controller;

import com.dndwithai.model.ChatMessage;
import com.dndwithai.model.request.ChatRequest;
import com.dndwithai.model.request.SummarizeRequest;
import com.dndwithai.service.TokenUsageService;
import com.dndwithai.service.OnboardingService;
import com.dndwithai.service.GameService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.Map;

@RestController
@RequiredArgsConstructor
@Slf4j
public class GameController {
    
    private final GameService gameService;
    private final TokenUsageService tokenUsageService;
    private final OnboardingService onboardingService;
    
    @PostMapping("/chat")
    public ResponseEntity<ChatMessage> chat(@RequestBody ChatRequest request) {
        log.info("Received chat request for session: {}", request.getSessionId());
        String jsonResponse = gameService.processGameChat(request);
        
        log.debug("GameService returned response length: {}", jsonResponse.length());
        log.debug("Response starts with error message: {}", jsonResponse.contains("Unfortunately, an error occurred"));
        
        ChatMessage response = new ChatMessage("assistant", jsonResponse);
        log.info("Returning chat response for session: {}", request.getSessionId());
        
        return ResponseEntity.ok(response);
    }

    @PostMapping("/session0/chat")
    public ResponseEntity<ChatMessage> sessionZeroChat(@RequestBody ChatRequest request) {
        log.info("Received Session 0 chat request for session: {}", request.getSessionId());
        request.setSessionZero(Boolean.TRUE);
        String jsonResponse = gameService.processGameChat(request);
        ChatMessage response = new ChatMessage("assistant", jsonResponse);
        return ResponseEntity.ok(response);
    }

    @PostMapping("/session0/complete")
    public ResponseEntity<?> completeSessionZero(@RequestBody Map<String, String> body) {
        String sessionId = body == null ? null : body.get("sessionId");
        gameService.markSessionZeroCompleted(sessionId);
        // Also mark onboarding as completed so Narrative agent stops character creation prompts
        onboardingService.markOnboardingCompleted(sessionId);
        return ResponseEntity.ok(Map.of("success", true));
    }
    
    @PostMapping("/summarize")
    public ResponseEntity<ChatMessage> summarize(@RequestBody SummarizeRequest request) {
        log.info("Received summarize request for session: {}, messages: {}", request.getSessionId(), request.getMessages().size());
        String jsonResponse = gameService.generateSummary(request.getSessionId(), request.getMessages());
        log.info("Summary response length: {}", jsonResponse.length());

        ChatMessage response = new ChatMessage("assistant", jsonResponse);
        return ResponseEntity.ok(response);
    }

    @GetMapping("/usage")
    public ResponseEntity<TokenUsageService.UsageSnapshot> getUsage(@RequestParam String sessionId) {
        return ResponseEntity.ok(tokenUsageService.getSnapshot(sessionId));
    }

    @PostMapping("/usage/reset")
    public ResponseEntity<Void> resetUsage(@RequestParam String sessionId) {
        tokenUsageService.reset(sessionId);
        return ResponseEntity.noContent().build();
    }

    @GetMapping("/usage/meta")
    public ResponseEntity<UsageMeta> getUsageMeta() {
        UsageMeta meta = new UsageMeta(
                3 * 60 * 60, // ttlSeconds
                0.30,        // inputUsdPerMillion
                2.50,        // outputUsdPerMillion
                0.075,       // explicitCacheIngestUsdPerMillion
                1.00         // explicitCacheStorageUsdPerMillionPerHour
        );
        return ResponseEntity.ok(meta);
    }

    public record UsageMeta(
            int ttlSeconds,
            double inputUsdPerMillion,
            double outputUsdPerMillion,
            double explicitCacheIngestUsdPerMillion,
            double explicitCacheStorageUsdPerMillionPerHour
    ) {}
}
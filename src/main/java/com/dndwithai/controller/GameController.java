package com.dndwithai.controller;

import com.dndwithai.model.ChatMessage;
import com.dndwithai.model.request.ChatRequest;
import com.dndwithai.model.request.SummarizeRequest;
import com.dndwithai.service.GameService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@RestController
@RequiredArgsConstructor
@Slf4j
public class GameController {
    
    private final GameService gameService;
    
    @PostMapping("/chat")
    public ResponseEntity<ChatMessage> chat(@RequestBody ChatRequest request) {
        log.info("Received chat request for session: {}", request.getSessionId());
        
        String jsonResponse = gameService.processGameChat(request.getMessages(), request.getSessionId());
        
        log.debug("GameService returned response length: {}", jsonResponse.length());
        log.debug("Response starts with error message: {}", jsonResponse.contains("Unfortunately, an error occurred"));
        
        ChatMessage response = new ChatMessage("assistant", jsonResponse);
        log.info("Returning chat response for session: {}", request.getSessionId());
        
        return ResponseEntity.ok(response);
    }
    
    @PostMapping("/summarize")
    public ResponseEntity<ChatMessage> summarize(@RequestBody SummarizeRequest request) {
        String jsonResponse = gameService.generateSummary(request.getMessages());
        
        ChatMessage response = new ChatMessage("assistant", jsonResponse);
        return ResponseEntity.ok(response);
    }
}
package com.dndwithai.controller;

import com.dndwithai.model.CustomScript;
import com.dndwithai.model.User;
import com.dndwithai.repository.CustomScriptRepository;
import com.dndwithai.service.AIService;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * REST Controller for Custom Adventure Scripts
 * Handles CRUD operations for user-created adventure scripts
 */
@RestController
@RequestMapping("/scripts")
@RequiredArgsConstructor
@Slf4j
public class CustomScriptController {
    
    private final CustomScriptRepository customScriptRepository;
    private final AIService aiService;
    private final ObjectMapper objectMapper;
    
    // Maximum scripts per user to prevent abuse
    private static final int MAX_SCRIPTS_PER_USER = 5;
    
    /**
     * List all scripts for the authenticated user
     */
    @GetMapping
    @Transactional(readOnly = true)
    public List<CustomScript> list(Authentication authentication) {
        User user = (User) authentication.getPrincipal();
        log.info("Listing custom scripts for user: {}", user.getUsername());
        return customScriptRepository.findByUserIdOrderByCreatedAtDesc(user.getId());
    }
    
    /**
     * Get a single script by ID
     */
    @GetMapping("/{id}")
    @Transactional(readOnly = true)
    public ResponseEntity<CustomScript> get(Authentication authentication, @PathVariable String id) {
        User user = (User) authentication.getPrincipal();
        log.info("Getting custom script {} for user: {}", id, user.getUsername());
        
        Optional<CustomScript> scriptOpt = customScriptRepository.findByIdAndUserId(id, user.getId());
        return scriptOpt.map(ResponseEntity::ok)
                .orElseGet(() -> ResponseEntity.notFound().build());
    }
    
    /**
     * Get a script by slug
     */
    @GetMapping("/by-slug/{slug}")
    @Transactional(readOnly = true)
    public ResponseEntity<CustomScript> getBySlug(Authentication authentication, @PathVariable String slug) {
        User user = (User) authentication.getPrincipal();
        log.info("Getting custom script by slug {} for user: {}", slug, user.getUsername());
        
        Optional<CustomScript> scriptOpt = customScriptRepository.findBySlugAndUserId(slug, user.getId());
        return scriptOpt.map(ResponseEntity::ok)
                .orElseGet(() -> ResponseEntity.notFound().build());
    }
    
    /**
     * Create or update a script
     */
    @PostMapping
    @Transactional
    public ResponseEntity<?> createOrUpdate(Authentication authentication, @RequestBody CustomScript script) {
        User user = (User) authentication.getPrincipal();
        log.info("Creating/updating custom script for user: {}", user.getUsername());
        
        // Check if updating existing
        if (script.getId() != null && !script.getId().isBlank()) {
            Optional<CustomScript> existingOpt = customScriptRepository.findByIdAndUserId(script.getId(), user.getId());
            if (existingOpt.isPresent()) {
                // Update existing
                CustomScript existing = existingOpt.get();
                existing.setTitle(script.getTitle());
                existing.setBlurb(script.getBlurb());
                existing.setSynopsis(script.getSynopsis());
                existing.setUpdatedAt(System.currentTimeMillis());
                
                // Update slug if title changed
                if (!existing.getTitle().equals(script.getTitle())) {
                    String newSlug = generateSlug(script.getTitle());
                    existing.setSlug(ensureUniqueSlug(newSlug, user.getId(), existing.getId()));
                }
                
                CustomScript saved = customScriptRepository.save(existing);
                log.info("Updated custom script {} for user: {}", saved.getId(), user.getUsername());
                return ResponseEntity.ok(saved);
            }
        }
        
        // Check limit before creating new
        long count = customScriptRepository.countByUserId(user.getId());
        if (count >= MAX_SCRIPTS_PER_USER) {
            log.warn("User {} has reached max scripts limit ({})", user.getUsername(), MAX_SCRIPTS_PER_USER);
            return ResponseEntity.badRequest()
                    .body(Map.of("error", "Maximum number of scripts reached (" + MAX_SCRIPTS_PER_USER + ")"));
        }
        
        // Create new
        String id = script.getId() != null && !script.getId().isBlank() 
                ? script.getId() 
                : UUID.randomUUID().toString();
        String slug = script.getSlug() != null && !script.getSlug().isBlank()
                ? script.getSlug()
                : generateSlug(script.getTitle());
        
        CustomScript newScript = CustomScript.builder()
                .id(id)
                .userId(user.getId())
                .slug(ensureUniqueSlug(slug, user.getId(), null))
                .title(script.getTitle() != null ? script.getTitle().trim() : "Untitled Adventure")
                .blurb(script.getBlurb() != null ? script.getBlurb().trim() : "Custom adventure script")
                .synopsis(script.getSynopsis() != null ? script.getSynopsis() : "")
                .createdAt(script.getCreatedAt() != null ? script.getCreatedAt() : System.currentTimeMillis())
                .updatedAt(System.currentTimeMillis())
                .build();
        
        CustomScript saved = customScriptRepository.save(newScript);
        log.info("Created custom script {} for user: {}", saved.getId(), user.getUsername());
        return ResponseEntity.ok(saved);
    }
    
    /**
     * Delete a script by ID
     */
    @DeleteMapping("/{id}")
    @Transactional
    public ResponseEntity<?> delete(Authentication authentication, @PathVariable String id) {
        User user = (User) authentication.getPrincipal();
        log.info("Deleting custom script {} for user: {}", id, user.getUsername());
        
        Optional<CustomScript> scriptOpt = customScriptRepository.findByIdAndUserId(id, user.getId());
        if (scriptOpt.isEmpty()) {
            return ResponseEntity.notFound().build();
        }
        
        customScriptRepository.delete(scriptOpt.get());
        log.info("Deleted custom script {} for user: {}", id, user.getUsername());
        return ResponseEntity.ok(Map.of("success", true));
    }
    
    /**
     * Generate an adventure script from quiz answers using the Script Writer AI
     */
    @PostMapping("/generate")
    public ResponseEntity<?> generate(Authentication authentication, @RequestBody Map<String, Object> request) {
        User user = (User) authentication.getPrincipal();
        log.info("Generating custom script for user: {}", user.getUsername());
        
        try {
            // Extract quiz answers from request
            Object quizAnswers = request.get("quizAnswers");
            String quizAnswersJson;
            
            if (quizAnswers == null) {
                return ResponseEntity.badRequest()
                        .body(Map.of("error", "Missing quizAnswers in request"));
            }
            
            // Convert to JSON string if it's an object
            if (quizAnswers instanceof String) {
                quizAnswersJson = (String) quizAnswers;
            } else {
                quizAnswersJson = objectMapper.writeValueAsString(quizAnswers);
            }
            
            // Generate a session ID for logging
            String sessionId = "script-gen-" + user.getId() + "-" + System.currentTimeMillis();
            
            log.info("Calling Script Writer AI for user {} with quiz answers", user.getUsername());
            String generatedScript = aiService.callScriptWriterAI(sessionId, user.getId(), quizAnswersJson);
            
            if (generatedScript == null || generatedScript.startsWith("# Error")) {
                log.error("Script generation failed for user {}", user.getUsername());
                return ResponseEntity.internalServerError()
                        .body(Map.of("error", "Failed to generate script. Please try again."));
            }
            
            log.info("Successfully generated script for user {}, length: {} chars", 
                     user.getUsername(), generatedScript.length());
            
            return ResponseEntity.ok(Map.of(
                "script", generatedScript,
                "success", true
            ));
            
        } catch (Exception e) {
            log.error("Error generating script for user {}", user.getUsername(), e);
            return ResponseEntity.internalServerError()
                    .body(Map.of("error", "An error occurred while generating the script"));
        }
    }
    
    /**
     * Save a pasted script directly (no AI generation)
     */
    @PostMapping("/paste")
    public ResponseEntity<?> pasteScript(Authentication authentication, @RequestBody Map<String, String> request) {
        User user = (User) authentication.getPrincipal();
        log.info("Saving pasted script for user: {}", user.getUsername());
        
        String script = request.get("script");
        String title = request.get("title");
        
        if (script == null || script.isBlank()) {
            return ResponseEntity.badRequest()
                    .body(Map.of("error", "Script content is required"));
        }
        
        // Check limit before creating new
        long count = customScriptRepository.countByUserId(user.getId());
        if (count >= MAX_SCRIPTS_PER_USER) {
            log.warn("User {} has reached max scripts limit ({})", user.getUsername(), MAX_SCRIPTS_PER_USER);
            return ResponseEntity.badRequest()
                    .body(Map.of("error", "Maximum number of scripts reached (" + MAX_SCRIPTS_PER_USER + ")"));
        }
        
        // Create a blurb from the first line or first 100 chars
        String blurb = script.lines()
                .filter(line -> !line.isBlank() && !line.startsWith("#"))
                .findFirst()
                .map(line -> line.length() > 100 ? line.substring(0, 100) + "..." : line)
                .orElse("Custom pasted adventure script");
        
        String actualTitle = (title != null && !title.isBlank()) ? title.trim() : "Pasted Adventure";
        String id = UUID.randomUUID().toString();
        String slug = generateSlug(actualTitle);
        
        CustomScript newScript = CustomScript.builder()
                .id(id)
                .userId(user.getId())
                .slug(ensureUniqueSlug(slug, user.getId(), null))
                .title(actualTitle)
                .blurb(blurb)
                .synopsis(script.trim())
                .createdAt(System.currentTimeMillis())
                .updatedAt(System.currentTimeMillis())
                .build();
        
        CustomScript saved = customScriptRepository.save(newScript);
        log.info("Saved pasted script {} for user: {}", saved.getId(), user.getUsername());
        return ResponseEntity.ok(saved);
    }
    
    // =========================================================================
    // Helper methods
    // =========================================================================
    
    private String generateSlug(String title) {
        if (title == null || title.isBlank()) {
            return "untitled-adventure";
        }
        return title.toLowerCase()
                .trim()
                .replaceAll("[^a-z0-9\\s-]", "")  // Remove special chars
                .replaceAll("\\s+", "-")          // Spaces to hyphens
                .replaceAll("-+", "-")            // Collapse multiple hyphens
                .substring(0, Math.min(title.length(), 50));  // Limit length
    }
    
    private String ensureUniqueSlug(String slug, Long userId, String excludeId) {
        if (!customScriptRepository.existsBySlugAndUserId(slug, userId)) {
            return slug;
        }
        
        // Add numeric suffix
        int counter = 1;
        String candidate = slug + "-" + counter;
        while (customScriptRepository.existsBySlugAndUserId(candidate, userId)) {
            counter++;
            candidate = slug + "-" + counter;
            if (counter > 100) break; // Safety limit
        }
        return candidate;
    }
}


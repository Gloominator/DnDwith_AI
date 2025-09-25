package com.dndwithai.controller;

import com.dndwithai.service.OnboardingService;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

@RestController
@RequiredArgsConstructor
@Slf4j
public class OnboardingController {

    private final OnboardingService onboardingService;
    private final ObjectMapper objectMapper;

    @GetMapping("/onboarding")
    public Map<String, Object> getOnboarding(@RequestParam String sessionId) {
        Map<String, Object> out = new HashMap<>();
        out.put("onboarding", onboardingService.isOnboardingCompleted(sessionId));
        return out;
    }

    @PostMapping("/onboarding/commit")
    public ResponseEntity<?> commit(@RequestBody Map<String, Object> body) {
        String sessionId = (String) body.get("sessionId");
        String characterName = (String) body.get("characterName");
        Boolean overwrite = (Boolean) body.getOrDefault("overwrite", Boolean.FALSE);
        Boolean skipSave = (Boolean) body.getOrDefault("skipSave", Boolean.FALSE);
        Object playerCard = body.get("playerCard");
        if (sessionId == null || characterName == null || playerCard == null) {
            return ResponseEntity.badRequest().body(Map.of("error", "Missing required fields"));
        }
        try {
            String json = objectMapper.writeValueAsString(playerCard);
            // Minimal gate: required fields
            var node = objectMapper.readTree(json);
            var missing = new java.util.ArrayList<String>();
            if (!node.hasNonNull("name") || node.get("name").asText().isBlank()) missing.add("name");
            if (!node.hasNonNull("race") || node.get("race").asText().isBlank()) missing.add("race");
            if (!node.hasNonNull("class") || node.get("class").asText().isBlank()) missing.add("class");
            if (!node.hasNonNull("level") || node.get("level").asInt(0) < 1) missing.add("level");
            var abilities = node.get("abilities");
            String[] keys = {"str","dex","con","int","wis","cha"};
            boolean abilitiesOk = abilities != null && abilities.isObject();
            if (abilitiesOk) {
                for (String k : keys) {
                    if (!abilities.has(k) || !abilities.get(k).canConvertToInt()) { abilitiesOk = false; break; }
                }
            }
            if (!abilitiesOk) missing.add("abilities");
            boolean bonusOk = false;
            if (node.has("skills") && node.get("skills").isObject()) {
                var it = node.get("skills").fields();
                while (it.hasNext()) { var e = it.next(); if (e.getValue().has("proficient") && e.getValue().get("proficient").asBoolean(false)) { bonusOk = true; break; } }
            }
            if (!bonusOk && node.has("loot") && node.get("loot").isArray() && node.get("loot").size() > 0) bonusOk = true;
            if (!bonusOk && node.has("spells") && node.get("spells").isArray() && node.get("spells").size() > 0) bonusOk = true;
            if (!bonusOk && node.has("hp") && node.get("hp").has("current") && node.get("hp").has("maximum")) bonusOk = true;
            if (!bonusOk) missing.add("gameplay hooks (skills/loot/spells/hp)");
            if (!missing.isEmpty()) {
                return ResponseEntity.badRequest().body(Map.of("missing", missing));
            }

            if (!Boolean.TRUE.equals(skipSave)) {
                if (!overwrite && onboardingService.characterExists(sessionId, characterName)) {
                    return ResponseEntity.status(409).body(Map.of("reason", "name_exists"));
                }
                onboardingService.saveCharacter(sessionId, characterName, json);
            }
            onboardingService.markOnboardingCompleted(sessionId);
            return ResponseEntity.ok(Map.of("success", true));
        } catch (Exception e) {
            log.error("Commit failed", e);
            return ResponseEntity.internalServerError().body(Map.of("error", "commit_failed"));
        }
    }

    @GetMapping("/characters")
    public Map<String, Object> list(@RequestParam String sessionId) {
        List<OnboardingService.CharacterMeta> list = onboardingService.listCharacters(sessionId);
        return Map.of("items", list);
    }

    @GetMapping("/characters/all")
    public Map<String, Object> listAll() {
        List<OnboardingService.GlobalCharacterMeta> list = onboardingService.listAllCharacters();
        return Map.of("items", list);
    }

    @GetMapping("/characters/read")
    public ResponseEntity<?> read(@RequestParam String sessionId, @RequestParam String id) {
        return onboardingService.readCharacter(sessionId, id)
            .<ResponseEntity<?>>map(json -> ResponseEntity.ok(Map.of("id", id, "sessionId", sessionId, "playerCard", json)))
            .orElseGet(() -> ResponseEntity.notFound().build());
    }
}



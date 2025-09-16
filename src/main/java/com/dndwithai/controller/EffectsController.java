package com.dndwithai.controller;

import com.dndwithai.model.effects.EffectDefinition;
import com.dndwithai.model.effects.EffectValidationResult;
import com.dndwithai.service.EffectDefinitionsService;
import com.dndwithai.service.EffectValidationService;
import lombok.Data;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.Map;

@RestController
@RequiredArgsConstructor
public class EffectsController {

    private final EffectDefinitionsService definitionsService;
    private final EffectValidationService validationService;

    @GetMapping("/effects/definitions")
    public ResponseEntity<Map<?, EffectDefinition>> getDefinitions() {
        return ResponseEntity.ok(definitionsService.getAllDefinitions());
    }

    @PostMapping("/effects/validate")
    public ResponseEntity<EffectValidationResult> validate(@RequestBody ValidateRequest request) {
        EffectValidationResult result = validationService.validateAndNormalize(request.getType(), request.getProperties());
        return ResponseEntity.ok(result);
    }

    @Data
    public static class ValidateRequest {
        private String type;
        private Map<String, Object> properties;
    }
}



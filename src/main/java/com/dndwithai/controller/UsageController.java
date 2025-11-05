package com.dndwithai.controller;

import com.dndwithai.model.User;
import com.dndwithai.service.UserUsageService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

@RestController
@RequestMapping("/usage")
@RequiredArgsConstructor
public class UsageController {

    private final UserUsageService userUsageService;

    // Use the same rates as GameController.getUsageMeta for consistency
    private static final int TTL_SECONDS = 3 * 60 * 60; // informational only
    // Flash reference pricing for display
    private static final double INPUT_USD_PER_MILLION = 0.30;
    private static final double OUTPUT_USD_PER_MILLION = 2.50;
    private static final double EXPL_INGEST_USD_PER_MILLION = 0.075;
    private static final double EXPL_STORAGE_USD_PER_MILLION_PER_HOUR = 1.00;

    @GetMapping("/persistent")
    public ResponseEntity<Map<String, Object>> persistent(Authentication authentication) {
        User user = (User) authentication.getPrincipal();
        String periodKey = UserUsageService.currentPeriodKeyUtc();
        Map<String, Object> summary = userUsageService.summarizeForUser(
                user,
                periodKey,
                INPUT_USD_PER_MILLION,
                OUTPUT_USD_PER_MILLION,
                EXPL_INGEST_USD_PER_MILLION,
                EXPL_STORAGE_USD_PER_MILLION_PER_HOUR
        );
        summary.put("ttlSeconds", TTL_SECONDS);
        return ResponseEntity.ok(summary);
    }
}



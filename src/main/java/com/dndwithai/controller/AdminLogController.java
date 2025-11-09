package com.dndwithai.controller;

import com.dndwithai.model.LogFile;
import com.dndwithai.model.LogFile.LogCategory;
import com.dndwithai.repository.LogFileRepository;
import com.dndwithai.service.logging.LogStorage;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.core.io.InputStreamResource;
import org.springframework.core.io.Resource;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDateTime;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.nio.charset.StandardCharsets;

@RestController
@RequestMapping("/api/logs")
@RequiredArgsConstructor
@Slf4j
public class AdminLogController {

    private final LogFileRepository logFileRepository;
    private final LogStorage logStorage;
    private final com.dndwithai.repository.UserUsageRepository userUsageRepository;
    private final com.dndwithai.repository.UserRepository userRepository;
    private final com.dndwithai.service.TariffService tariffService;
    private final PasswordEncoder passwordEncoder;

    @GetMapping("/users")
    public ResponseEntity<List<Map<String, Object>>> listUsers() {
        log.info("[LogsAdmin] /api/logs/users requested");
        List<Object[]> rows = logFileRepository.aggregateByUser();
        log.info("[LogsAdmin] aggregateByUser returned {} row(s)", rows == null ? 0 : rows.size());
        return ResponseEntity.ok(rows.stream().map(r -> {
            String username = (String) r[0];
            long count = (long) r[1];
            LocalDateTime lastAt = (LocalDateTime) r[2];
            Map<String, Object> m = new HashMap<>();
            m.put("username", username);
            m.put("logsCount", count);
            m.put("lastLogAt", lastAt);
            try {
                var u = userRepository.findByUsername(username).orElse(null);
                m.put("tariff", u == null ? null : u.getTariff());
            } catch (Exception e) {
                m.put("tariff", null);
            }
            // Compute current-period usage cost using aggregated tokens by username
            try {
                String periodKey = com.dndwithai.service.UserUsageService.currentPeriodKeyUtc();
                List<Object[]> agg = userUsageRepository.aggregateByUsernameAndPeriod(username, periodKey);
                long input = 0, output = 0, implicit = 0, expl = 0, tokenHours = 0;
                if (agg != null && !agg.isEmpty() && agg.get(0) != null) {
                    Object[] row = agg.get(0);
                    input = ((Number) row[0]).longValue();
                    output = ((Number) row[1]).longValue();
                    implicit = ((Number) row[2]).longValue();
                    expl = ((Number) row[3]).longValue();
                    tokenHours = ((Number) row[4]).longValue();
                }
                // Rates aligned with GameController.getUsageMeta (Flash reference)
                double cost = 0.0;
                cost += (input / 1_000_000.0) * 0.30;
                cost += (output / 1_000_000.0) * 2.50;
                cost += (expl / 1_000_000.0) * 0.075;
                cost += (tokenHours / 1_000_000.0) * 1.00;
                double rounded = Math.round(cost * 100.0) / 100.0;
                m.put("tokenUsage", rounded);
            } catch (Exception ignore) {
                m.put("tokenUsage", null);
            }
            return m;
        }).toList());
    }

    // --- Tariffs admin ---

    @GetMapping("/tariffs")
    public ResponseEntity<List<Map<String, Object>>> listTariffs() {
        var plans = tariffService.listTariffs();
        var out = plans.stream()
                .map(p -> {
                    Map<String, Object> m = new HashMap<>();
                    m.put("name", p.name());
                    m.put("limitUsd", p.limitUsd());
                    return m;
                })
                .toList();
        return ResponseEntity.ok(out);
    }

    @PostMapping("/users")
    public ResponseEntity<?> createUser(@RequestBody Map<String, Object> body, Authentication authentication) {
        String username = body == null ? null : String.valueOf(body.get("username"));
        String password = body == null ? null : String.valueOf(body.get("password"));
        String confirm = body == null ? null : String.valueOf(body.get("confirmPassword"));
        boolean makeAdmin = body != null && Boolean.TRUE.equals(body.get("admin"));

        if (username != null) username = username.trim();
        if (password != null) password = password.trim();
        if (confirm != null) confirm = confirm.trim();

        if (username == null || username.length() < 3 || username.length() > 20) {
            return ResponseEntity.badRequest().body(Map.of("error", "Username must be between 3 and 20 characters"));
        }
        if (password == null || password.length() < 6) {
            return ResponseEntity.badRequest().body(Map.of("error", "Password must be at least 6 characters"));
        }
        if (!password.equals(confirm)) {
            return ResponseEntity.badRequest().body(Map.of("error", "Passwords do not match"));
        }
        if (userRepository.existsByUsername(username)) {
            return ResponseEntity.badRequest().body(Map.of("error", "Username is already taken"));
        }

        var u = new com.dndwithai.model.User();
        u.setUsername(username);
        u.setPassword(passwordEncoder.encode(password));
        u.setAdmin(makeAdmin);
        var saved = userRepository.save(u);

        try {
            tariffService.onTariffSelected(saved.getUsername(), "test");
        } catch (Exception e) {
            log.warn("[LogsAdmin] Failed to set initial tariff for {}: {}", saved.getUsername(), e.toString());
        }

        try {
            String adminUsername = null;
            try {
                Object principal = authentication == null ? null : authentication.getPrincipal();
                if (principal instanceof com.dndwithai.model.User p) {
                    adminUsername = p.getUsername();
                }
            } catch (Exception ignore) {}

            String dateFolder = java.time.LocalDate.now().format(DateTimeFormatter.ofPattern("yyyy-MM-dd"));
            String ts = ZonedDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss_SSS"));
            String fileName = "admin_user_created_" + ts + ".json";
            String content = "{"
                    + "\"event\":\"USER_CREATED\","
                    + "\"createdBy\":\"" + (adminUsername == null ? "_unknown_admin" : adminUsername) + "\","
                    + "\"admin\":" + (makeAdmin ? "true" : "false") + ","
                    + "\"timestamp\":\"" + ts + "\""
                    + "}";
            String path = logStorage.write(saved.getUsername(), dateFolder, fileName, content);

            LogFile lf = new LogFile();
            lf.setUsername(saved.getUsername());
            lf.setCategory(LogFile.LogCategory.SAVE);
            lf.setPathOrKey(path);
            lf.setSizeBytes((long) content.length());
            Map<String, Object> extra = new HashMap<>();
            extra.put("type", "USER_CREATED");
            extra.put("admin", makeAdmin);
            lf.setExtra(extra);
            logFileRepository.save(lf);
        } catch (Exception e) {
            log.warn("[LogsAdmin] Failed to create initial log for new user {}: {}", saved.getUsername(), e.toString());
        }

        return ResponseEntity.ok(Map.of("username", saved.getUsername()));
    }

    @PostMapping("/users/{username}/tariff")
    public ResponseEntity<Map<String, Object>> setUserTariff(@PathVariable String username, @RequestBody Map<String, Object> body) {
        String tariff = body == null ? null : String.valueOf(body.get("tariff"));
        if (tariff == null || tariff.isBlank()) {
            return ResponseEntity.badRequest().body(Map.of("error", "Missing tariff"));
        }
        tariffService.onTariffSelected(username, tariff);
        var user = userRepository.findByUsername(username).orElse(null);
        if (user == null) return ResponseEntity.notFound().build();
        return ResponseEntity.ok(Map.of(
                "username", user.getUsername(),
                "tariff", user.getTariff(),
                "tariffStartAt", user.getTariffStartAt(),
                "tariffCycleCostUsd", user.getTariffCycleCostUsd()
        ));
    }

    @GetMapping("/{username}")
    public ResponseEntity<Page<LogFile>> listUserLogs(@PathVariable String username,
                                                      @RequestParam(required = false) LogCategory category,
                                                      @RequestParam(defaultValue = "0") int page,
                                                      @RequestParam(defaultValue = "20") int size) {
        Pageable pageable = PageRequest.of(page, size);
        Page<LogFile> p = (category == null)
                ? logFileRepository.findByUsernameOrderByCreatedAtDesc(username, pageable)
                : logFileRepository.findByUsernameAndCategoryOrderByCreatedAtDesc(username, category, pageable);
        return ResponseEntity.ok(p);
    }

    @GetMapping("/download/{id}")
    public ResponseEntity<Resource> download(@PathVariable Long id) {
        LogFile lf = logFileRepository.findById(id).orElse(null);
        if (lf == null) return ResponseEntity.notFound().build();
        try {
            var stream = logStorage.open(lf.getPathOrKey());
            String fileName = lf.getPathOrKey();
            return ResponseEntity.ok()
                    .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"" + fileName.substring(fileName.lastIndexOf('/') + 1) + "\"")
                    .contentType(MediaType.TEXT_PLAIN)
                    .body(new InputStreamResource(stream));
        } catch (Exception e) {
            log.warn("Failed to download log {}: {}", id, e.toString());
            return ResponseEntity.internalServerError().build();
        }
    }

    @GetMapping("/text/{id}")
    public ResponseEntity<String> viewText(@PathVariable Long id) {
        LogFile lf = logFileRepository.findById(id).orElse(null);
        if (lf == null) return ResponseEntity.notFound().build();
        try {
            Long size = lf.getSizeBytes();
            if (size != null && size > 200_000) {
                return ResponseEntity.status(413).body("Log too large to preview. Please download.");
            }
            try (var stream = logStorage.open(lf.getPathOrKey())) {
                byte[] bytes = stream.readAllBytes();
                String text = new String(bytes, StandardCharsets.UTF_8);
                return ResponseEntity.ok().contentType(MediaType.TEXT_PLAIN).body(text);
            }
        } catch (Exception e) {
            log.warn("Failed to view log {}: {}", id, e.toString());
            return ResponseEntity.internalServerError().build();
        }
    }

    // Detailed persistent usage for a username (current period)
    @GetMapping("/usage/{username}")
    public ResponseEntity<Map<String, Object>> userUsage(@PathVariable String username) {
        String periodKey = com.dndwithai.service.UserUsageService.currentPeriodKeyUtc();
        List<com.dndwithai.model.UserUsage> rows = userUsageRepository.findByUserUsernameAndPeriodKey(username, periodKey);
        long input = 0, output = 0, implicit = 0, expl = 0, tokenHours = 0;
        Map<String, Map<String, Long>> byAgent = new HashMap<>();
        for (var u : rows) {
            input += u.getInputTokens();
            output += u.getOutputTokens();
            implicit += u.getImplicitCacheTokens();
            expl += u.getExplicitCacheTokens();
            tokenHours += u.getExplicitCacheTokenHours();
            Map<String, Long> a = byAgent.computeIfAbsent(u.getAgent(), k -> new HashMap<>());
            a.merge("inputTokens", u.getInputTokens(), Long::sum);
            a.merge("outputTokens", u.getOutputTokens(), Long::sum);
            a.merge("implicitCacheTokens", u.getImplicitCacheTokens(), Long::sum);
            a.merge("explicitCacheTokens", u.getExplicitCacheTokens(), Long::sum);
            a.merge("explicitCacheTokenHours", u.getExplicitCacheTokenHours(), Long::sum);
        }
        double cost = 0.0;
        cost += (input / 1_000_000.0) * 0.30;
        cost += (output / 1_000_000.0) * 2.50;
        cost += (expl / 1_000_000.0) * 0.075;
        cost += (tokenHours / 1_000_000.0) * 1.00;
        double rounded = Math.round(cost * 100.0) / 100.0;
        Map<String, Object> out = new HashMap<>();
        out.put("periodKey", periodKey);
        out.put("totals", Map.of(
                "inputTokens", input,
                "outputTokens", output,
                "implicitCacheTokens", implicit,
                "explicitCacheTokens", expl,
                "explicitCacheTokenHours", tokenHours,
                "costUsd", rounded
        ));
        out.put("byAgent", byAgent);
        out.put("rates", Map.of(
                "inputUsdPerMillion", 0.30,
                "outputUsdPerMillion", 2.50,
                "explicitCacheIngestUsdPerMillion", 0.075,
                "explicitCacheStorageUsdPerMillionPerHour", 1.00
        ));
        out.put("ttlSeconds", 3 * 60 * 60);
        return ResponseEntity.ok(out);
    }
}



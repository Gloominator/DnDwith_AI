package com.dndwithai.controller;

import com.dndwithai.model.ErrorLog;
import com.dndwithai.model.dto.ErrorLogRow;
import com.dndwithai.model.User;
import com.dndwithai.repository.UserRepository;
import com.dndwithai.service.ErrorLogService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;

@RestController
@RequestMapping("/internal-monitoring-xyz123")
@RequiredArgsConstructor
@Slf4j
public class MonitoringController {

    private final ErrorLogService errorLogService;
    private final UserRepository userRepository;

    @GetMapping("/errors")
    public ResponseEntity<List<ErrorLog>> getRecentErrors(@RequestParam(defaultValue = "50") int limit) {
        log.info("Admin access: retrieving {} recent errors", limit);
        List<ErrorLog> errors = errorLogService.getRecentErrors(limit);
        return ResponseEntity.ok(errors);
    }

    @GetMapping("/errors/rows")
    public ResponseEntity<List<ErrorLogRow>> getRecentErrorRows(@RequestParam(defaultValue = "50") int limit) {
        log.info("Admin access: retrieving {} recent error rows", limit);
        List<ErrorLog> errors = errorLogService.getRecentErrors(limit);
        List<ErrorLogRow> rows = errors.stream()
            .map(ErrorLogRow::fromEntity)
            .collect(Collectors.toList());
        return ResponseEntity.ok(rows);
    }

    @GetMapping("/errors/{id}")
    public ResponseEntity<ErrorLog> getErrorById(@PathVariable Long id) {
        log.info("Admin access: retrieving error by id: {}", id);
        Optional<ErrorLog> errorLog = errorLogService.getErrorLogRepository().findById(id);
        return errorLog.map(ResponseEntity::ok).orElse(ResponseEntity.notFound().build());
    }

    @GetMapping("/errors/by-user/{userId}")
    public ResponseEntity<List<ErrorLog>> getErrorsByUser(@PathVariable Long userId) {
        log.info("Admin access: retrieving errors for user: {}", userId);
        Optional<User> user = userRepository.findById(userId);
        if (user.isEmpty()) {
            return ResponseEntity.notFound().build();
        }

        List<ErrorLog> errors = errorLogService.getErrorsByUser(user.get());
        return ResponseEntity.ok(errors);
    }

    @GetMapping("/errors/by-session/{sessionId}")
    public ResponseEntity<List<ErrorLog>> getErrorsBySession(@PathVariable String sessionId) {
        log.info("Admin access: retrieving errors for session: {}", sessionId);
        List<ErrorLog> errors = errorLogService.getErrorsBySession(sessionId);
        return ResponseEntity.ok(errors);
    }

    @GetMapping("/errors/by-type/{errorType}")
    public ResponseEntity<List<ErrorLog>> getErrorsByType(@PathVariable String errorType) {
        log.info("Admin access: retrieving errors by type: {}", errorType);
        List<ErrorLog> errors = errorLogService.getErrorsByType(errorType);
        return ResponseEntity.ok(errors);
    }

    @GetMapping("/errors/by-time-range")
    public ResponseEntity<List<ErrorLog>> getErrorsByTimeRange(
            @RequestParam @DateTimeFormat(pattern = "yyyy-MM-dd HH:mm:ss") LocalDateTime startTime,
            @RequestParam @DateTimeFormat(pattern = "yyyy-MM-dd HH:mm:ss") LocalDateTime endTime) {

        log.info("Admin access: retrieving errors from {} to {}", startTime, endTime);
        List<ErrorLog> errors = errorLogService.getErrorsByTimeRange(startTime, endTime);
        return ResponseEntity.ok(errors);
    }

    @GetMapping("/stats")
    public ResponseEntity<Map<String, Object>> getErrorStats() {
        log.info("Admin access: retrieving error statistics");

        Map<String, Object> stats = new HashMap<>();

        // Last 24 hours
        LocalDateTime last24Hours = LocalDateTime.now().minusHours(24);
        long errorsLast24h = errorLogService.getErrorCountSince(last24Hours);
        stats.put("errorsLast24Hours", errorsLast24h);

        // Last 7 days
        LocalDateTime last7Days = LocalDateTime.now().minusDays(7);
        long errorsLast7Days = errorLogService.getErrorCountSince(last7Days);
        stats.put("errorsLast7Days", errorsLast7Days);

        // Recent errors by type
        List<ErrorLog> recentErrors = errorLogService.getRecentErrors(100);
        Map<String, Long> errorsByType = new HashMap<>();
        recentErrors.forEach(error ->
            errorsByType.merge(error.getErrorType(), 1L, Long::sum)
        );
        stats.put("errorsByType", errorsByType);

        // Recent errors by endpoint
        Map<String, Long> errorsByEndpoint = new HashMap<>();
        recentErrors.forEach(error ->
            errorsByEndpoint.merge(error.getEndpoint(), 1L, Long::sum)
        );
        stats.put("errorsByEndpoint", errorsByEndpoint);

        return ResponseEntity.ok(stats);
    }

    @PostMapping("/cleanup")
    public ResponseEntity<Map<String, String>> cleanupOldLogs(@RequestParam(defaultValue = "30") int daysToKeep) {
        log.info("Admin action: cleaning up logs older than {} days", daysToKeep);

        try {
            errorLogService.cleanOldLogs(daysToKeep);
            Map<String, String> response = new HashMap<>();
            response.put("message", "Successfully cleaned logs older than " + daysToKeep + " days");
            return ResponseEntity.ok(response);
        } catch (Exception e) {
            log.error("Failed to cleanup old logs", e);
            Map<String, String> response = new HashMap<>();
            response.put("error", "Failed to cleanup logs: " + e.getMessage());
            return ResponseEntity.internalServerError().body(response);
        }
    }

    @GetMapping("/health")
    public ResponseEntity<Map<String, String>> healthCheck() {
        Map<String, String> response = new HashMap<>();
        response.put("status", "OK");
        response.put("timestamp", LocalDateTime.now().toString());
        response.put("service", "Error Monitoring");
        return ResponseEntity.ok(response);
    }
}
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
import org.springframework.web.bind.annotation.*;

import java.time.LocalDateTime;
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
            m.put("tariff", "basic"); // stub
            m.put("tokenUsage", null);  // stub
            return m;
        }).toList());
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
}



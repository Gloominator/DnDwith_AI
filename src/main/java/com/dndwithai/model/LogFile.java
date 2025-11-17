package com.dndwithai.model;

import com.dndwithai.service.TokenUsageService;
import com.fasterxml.jackson.annotation.JsonFormat;
import jakarta.persistence.*;
import lombok.Data;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.time.LocalDateTime;
import java.util.Map;

@Entity
@Table(name = "log_files")
@Data
public class LogFile {

    public enum LogCategory {
        AGENT_PROMPTS,
        GEMINI_REQUEST,
        GEMINI_RESPONSE,
        SANITIZED_RESPONSE,
        SAVE,
        BUG_REPORT,
        CLIENT_DEBUG
    }

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "username", nullable = false, length = 120)
    private String username;

    @Column(name = "session_id")
    private String sessionId;

    @Enumerated(EnumType.STRING)
    @Column(name = "category", nullable = false, length = 40)
    private LogCategory category;

    @Enumerated(EnumType.STRING)
    @Column(name = "agent", length = 40)
    private TokenUsageService.Agent agent;

    @Enumerated(EnumType.STRING)
    @Column(name = "cache_mode", length = 20)
    private TokenUsageService.CacheMode cacheMode;

    @JsonFormat(pattern = "yyyy.MM.dd HH.mm.ss")
    @Column(name = "created_at", nullable = false)
    private LocalDateTime createdAt;

    @Column(name = "size_bytes")
    private Long sizeBytes;

    @Column(name = "path_or_key", nullable = false, length = 500)
    private String pathOrKey;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "extra", columnDefinition = "jsonb")
    private Map<String, Object> extra;

    @PrePersist
    protected void onCreate() {
        if (this.createdAt == null) {
            this.createdAt = LocalDateTime.now();
        }
    }
}



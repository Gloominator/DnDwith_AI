package com.dndwithai.model;

import com.fasterxml.jackson.annotation.JsonFormat;
import jakarta.persistence.*;
import lombok.Data;
import lombok.ToString;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.time.LocalDateTime;
import java.util.Map;

@Entity
@Table(name = "error_logs")
@Data
@ToString(exclude = {"user", "campaign"})
public class ErrorLog {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "user_id")
    private User user;

    @Column(name = "session_id")
    private String sessionId;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "campaign_id")
    private Campaign campaign;

    @Column(name = "endpoint", length = 200)
    private String endpoint;

    @Column(name = "http_method", length = 10)
    private String httpMethod;

    @Column(name = "error_type", length = 100)
    private String errorType;

    @Column(name = "error_message", columnDefinition = "TEXT")
    private String errorMessage;

    @Column(name = "stack_trace", columnDefinition = "TEXT")
    private String stackTrace;

    @Column(name = "request_payload", columnDefinition = "TEXT")
    private String requestPayload;

    @Column(name = "response_payload", columnDefinition = "TEXT")
    private String responsePayload;

    @Column(name = "ip_address", length = 45)
    private String ipAddress;

    @Column(name = "user_agent", length = 500)
    private String userAgent;

    @Column(name = "http_status")
    private Integer httpStatus;

    // Additional context as JSON
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "context", columnDefinition = "jsonb")
    private Map<String, Object> context;

    @JsonFormat(pattern = "yyyy.MM.dd HH.mm.ss")
    @Column(name = "created_at", nullable = false)
    private LocalDateTime createdAt;

    @PrePersist
    protected void onCreate() {
        this.createdAt = LocalDateTime.now();
    }

    // Builder pattern for easier creation
    public static ErrorLogBuilder builder() {
        return new ErrorLogBuilder();
    }

    public static class ErrorLogBuilder {
        private ErrorLog errorLog = new ErrorLog();

        public ErrorLogBuilder user(User user) {
            errorLog.setUser(user);
            return this;
        }

        public ErrorLogBuilder sessionId(String sessionId) {
            errorLog.setSessionId(sessionId);
            return this;
        }

        public ErrorLogBuilder campaign(Campaign campaign) {
            errorLog.setCampaign(campaign);
            return this;
        }

        public ErrorLogBuilder endpoint(String endpoint) {
            errorLog.setEndpoint(endpoint);
            return this;
        }

        public ErrorLogBuilder httpMethod(String httpMethod) {
            errorLog.setHttpMethod(httpMethod);
            return this;
        }

        public ErrorLogBuilder error(Exception exception) {
            errorLog.setErrorType(exception.getClass().getSimpleName());
            errorLog.setErrorMessage(exception.getMessage());
            return this;
        }

        public ErrorLogBuilder stackTrace(String stackTrace) {
            errorLog.setStackTrace(stackTrace);
            return this;
        }

        public ErrorLogBuilder requestPayload(String requestPayload) {
            errorLog.setRequestPayload(requestPayload);
            return this;
        }

        public ErrorLogBuilder responsePayload(String responsePayload) {
            errorLog.setResponsePayload(responsePayload);
            return this;
        }

        public ErrorLogBuilder ipAddress(String ipAddress) {
            errorLog.setIpAddress(ipAddress);
            return this;
        }

        public ErrorLogBuilder userAgent(String userAgent) {
            errorLog.setUserAgent(userAgent);
            return this;
        }

        public ErrorLogBuilder httpStatus(Integer httpStatus) {
            errorLog.setHttpStatus(httpStatus);
            return this;
        }

        public ErrorLogBuilder context(Map<String, Object> context) {
            errorLog.setContext(context);
            return this;
        }

        public ErrorLog build() {
            return errorLog;
        }
    }
}
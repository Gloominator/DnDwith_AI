package com.dndwithai.service;

import com.dndwithai.model.Campaign;
import com.dndwithai.model.ErrorLog;
import com.dndwithai.model.User;
import com.dndwithai.repository.ErrorLogRepository;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Service;

import java.io.PrintWriter;
import java.io.StringWriter;
import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

@Service
@Slf4j
@RequiredArgsConstructor
public class ErrorLogService {

    private final ErrorLogRepository errorLogRepository;
    private final ObjectMapper objectMapper;

    @Async
    public void logError(Exception exception, HttpServletRequest request, User user, String sessionId, Campaign campaign) {
        try {
            ErrorLog errorLog = ErrorLog.builder()
                    .user(user)
                    .sessionId(sessionId)
                    .campaign(campaign)
                    .endpoint(request.getRequestURI())
                    .httpMethod(request.getMethod())
                    .error(exception)
                    .stackTrace(getStackTrace(exception))
                    .requestPayload(getRequestPayload(request))
                    .ipAddress(getClientIpAddress(request))
                    .userAgent(request.getHeader("User-Agent"))
                    .context(buildContext(request, user, sessionId))
                    .build();

            errorLogRepository.save(errorLog);
            log.info("Error logged: {} for user: {}, session: {}",
                    exception.getClass().getSimpleName(),
                    user != null ? user.getUsername() : "anonymous",
                    sessionId);

        } catch (Exception e) {
            log.error("Failed to log error", e);
        }
    }

    @Async
    public void logError(Exception exception, String endpoint, String httpMethod,
                        String requestPayload, User user, String sessionId) {
        try {
            ErrorLog errorLog = ErrorLog.builder()
                    .user(user)
                    .sessionId(sessionId)
                    .endpoint(endpoint)
                    .httpMethod(httpMethod)
                    .error(exception)
                    .stackTrace(getStackTrace(exception))
                    .requestPayload(requestPayload)
                    .build();

            errorLogRepository.save(errorLog);

        } catch (Exception e) {
            log.error("Failed to log error", e);
        }
    }

    public List<ErrorLog> getRecentErrors(int limit) {
        Pageable pageable = PageRequest.of(0, limit);
        Page<ErrorLog> page = errorLogRepository.findRecentErrors(pageable);
        return page.getContent();
    }

    public List<ErrorLog> getErrorsByUser(User user) {
        return errorLogRepository.findByUserOrderByCreatedAtDesc(user);
    }

    public List<ErrorLog> getErrorsBySession(String sessionId) {
        return errorLogRepository.findBySessionIdOrderByCreatedAtDesc(sessionId);
    }

    public List<ErrorLog> getErrorsByTimeRange(LocalDateTime startTime, LocalDateTime endTime) {
        return errorLogRepository.findErrorsByTimeRange(startTime, endTime);
    }

    public List<ErrorLog> getErrorsByType(String errorType) {
        return errorLogRepository.findByErrorTypeOrderByCreatedAtDesc(errorType);
    }

    public long getErrorCountSince(LocalDateTime since) {
        return errorLogRepository.countErrorsSince(since);
    }

    public void cleanOldLogs(int daysToKeep) {
        LocalDateTime cutoffDate = LocalDateTime.now().minusDays(daysToKeep);
        errorLogRepository.deleteOldLogs(cutoffDate);
        log.info("Cleaned error logs older than {} days", daysToKeep);
    }

    // For admin access to repository
    public ErrorLogRepository getErrorLogRepository() {
        return errorLogRepository;
    }

    private String getStackTrace(Exception exception) {
        StringWriter sw = new StringWriter();
        PrintWriter pw = new PrintWriter(sw);
        exception.printStackTrace(pw);
        String stackTrace = sw.toString();

        // Limit stack trace size to avoid huge DB entries
        if (stackTrace.length() > 10000) {
            stackTrace = stackTrace.substring(0, 10000) + "\n... (truncated)";
        }

        return stackTrace;
    }

    private String getRequestPayload(HttpServletRequest request) {
        try {
            // For GET requests, capture query parameters
            if ("GET".equalsIgnoreCase(request.getMethod())) {
                Map<String, String[]> paramMap = request.getParameterMap();
                if (!paramMap.isEmpty()) {
                    return objectMapper.writeValueAsString(paramMap);
                }
            }

            // For POST/PUT requests, the payload should be captured by the calling code
            // as request body can only be read once
            return null;

        } catch (JsonProcessingException e) {
            log.warn("Failed to serialize request payload", e);
            return "Failed to serialize request payload: " + e.getMessage();
        }
    }

    private String getClientIpAddress(HttpServletRequest request) {
        String xForwardedFor = request.getHeader("X-Forwarded-For");
        if (xForwardedFor != null && !xForwardedFor.isEmpty()) {
            return xForwardedFor.split(",")[0].trim();
        }

        String xRealIp = request.getHeader("X-Real-IP");
        if (xRealIp != null && !xRealIp.isEmpty()) {
            return xRealIp;
        }

        return request.getRemoteAddr();
    }

    private Map<String, Object> buildContext(HttpServletRequest request, User user, String sessionId) {
        Map<String, Object> context = new HashMap<>();

        if (user != null) {
            context.put("userId", user.getId());
            context.put("username", user.getUsername());
        }

        if (sessionId != null) {
            context.put("sessionId", sessionId);
        }

        context.put("requestHeaders", getImportantHeaders(request));
        context.put("timestamp", LocalDateTime.now().toString());

        return context;
    }

    private Map<String, String> getImportantHeaders(HttpServletRequest request) {
        Map<String, String> headers = new HashMap<>();

        String[] importantHeaders = {
            "Content-Type", "Accept", "Authorization", "X-Forwarded-For",
            "X-Real-IP", "Origin", "Referer"
        };

        for (String headerName : importantHeaders) {
            String headerValue = request.getHeader(headerName);
            if (headerValue != null) {
                // Mask sensitive headers
                if ("Authorization".equalsIgnoreCase(headerName)) {
                    headerValue = "Bearer ***masked***";
                }
                headers.put(headerName, headerValue);
            }
        }

        return headers;
    }
}
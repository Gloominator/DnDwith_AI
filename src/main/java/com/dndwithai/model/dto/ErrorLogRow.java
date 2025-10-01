package com.dndwithai.model.dto;

import com.dndwithai.model.ErrorLog;

public class ErrorLogRow {

    private Long id;
    private String createdAt;
    private String username;
    private String endpoint;
    private String httpMethod;
    private String errorType;
    private String errorMessage;
    private String sessionId;
    private Integer httpStatus;

    public ErrorLogRow() {
    }

    public ErrorLogRow(Long id, String createdAt, String username, String endpoint, String httpMethod, String errorType, String errorMessage, String sessionId, Integer httpStatus) {
        this.id = id;
        this.createdAt = createdAt;
        this.username = username;
        this.endpoint = endpoint;
        this.httpMethod = httpMethod;
        this.errorType = errorType;
        this.errorMessage = errorMessage;
        this.sessionId = sessionId;
        this.httpStatus = httpStatus;
    }

    public static ErrorLogRow fromEntity(ErrorLog e) {
        String username = null;
        if (e.getUser() != null) {
            try {
                username = e.getUser().getUsername();
            } catch (Exception ignored) {
                username = null;
            }
        }
        String message = e.getErrorMessage();
        if (message != null && message.length() > 500) {
            message = message.substring(0, 500) + "...";
        }
        return new ErrorLogRow(
            e.getId(),
            e.getCreatedAt() != null ? e.getCreatedAt().toString() : null,
            username,
            e.getEndpoint(),
            e.getHttpMethod(),
            e.getErrorType(),
            message,
            e.getSessionId(),
            e.getHttpStatus()
        );
    }

    public Long getId() {
        return id;
    }

    public void setId(Long id) {
        this.id = id;
    }

    public String getCreatedAt() {
        return createdAt;
    }

    public void setCreatedAt(String createdAt) {
        this.createdAt = createdAt;
    }

    public String getUsername() {
        return username;
    }

    public void setUsername(String username) {
        this.username = username;
    }

    public String getEndpoint() {
        return endpoint;
    }

    public void setEndpoint(String endpoint) {
        this.endpoint = endpoint;
    }

    public String getHttpMethod() {
        return httpMethod;
    }

    public void setHttpMethod(String httpMethod) {
        this.httpMethod = httpMethod;
    }

    public String getErrorType() {
        return errorType;
    }

    public void setErrorType(String errorType) {
        this.errorType = errorType;
    }

    public String getErrorMessage() {
        return errorMessage;
    }

    public void setErrorMessage(String errorMessage) {
        this.errorMessage = errorMessage;
    }

    public String getSessionId() {
        return sessionId;
    }

    public void setSessionId(String sessionId) {
        this.sessionId = sessionId;
    }

    public Integer getHttpStatus() {
        return httpStatus;
    }

    public void setHttpStatus(Integer httpStatus) {
        this.httpStatus = httpStatus;
    }
}



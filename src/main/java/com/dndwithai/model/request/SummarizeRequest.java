package com.dndwithai.model.request;

import com.dndwithai.model.ChatMessage;
import lombok.Data;

import java.util.List;

@Data
public class SummarizeRequest {
    private List<ChatMessage> messages;
    private String sessionId;
}
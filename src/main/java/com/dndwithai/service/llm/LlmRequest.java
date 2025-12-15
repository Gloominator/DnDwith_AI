package com.dndwithai.service.llm;

import com.fasterxml.jackson.databind.JsonNode;
import com.dndwithai.service.TokenUsageService;
import lombok.Builder;
import lombok.Data;

@Data
@Builder
public class LlmRequest {

	private String sessionId;
	private Long userId; // optional: for tariff resolution when no campaign exists
	private String systemPrompt;
	private String userPrompt;
	private Double temperature;
	private Integer maxOutputTokens;
	private JsonNode responseSchema; // optional
	private String cachedContentName; // optional (explicit cache)
	private boolean mimeJson; // when true, set response_mime_type to application/json
	private TokenUsageService.Agent agent; // for metrics tagging
}



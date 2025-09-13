package com.dndwithai.service.llm;

import com.dndwithai.service.TokenUsageService;
import lombok.Builder;
import lombok.Data;

@Data
@Builder
public class LlmResponse {

	private String text; // extracted content
	private String rawBody; // provider raw response (optional)
	private TokenUsageService.CacheMode cacheMode; // IMPLICIT/EXPLICIT/NONE
	private String finishReason; // normalized finish reason (e.g., MAX_TOKENS)
	private LlmUsageMetrics usage; // normalized usage
}



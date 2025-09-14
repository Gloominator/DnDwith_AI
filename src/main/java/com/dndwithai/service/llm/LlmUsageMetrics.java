package com.dndwithai.service.llm;

import lombok.Builder;
import lombok.Data;

@Data
@Builder
public class LlmUsageMetrics {
	private int promptTokens;
	private int responseTokens;
	private int totalTokens;
	private int cachedPromptTokens;
}



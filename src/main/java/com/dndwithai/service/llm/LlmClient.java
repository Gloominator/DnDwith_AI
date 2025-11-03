package com.dndwithai.service.llm;

import com.dndwithai.service.TokenUsageService;

public interface LlmClient {

	LlmResponse generate(LlmRequest request) throws Exception;

    // Returns cached content name if created or found; null/empty if not supported or unavailable
    String ensureCachedContent(String sessionId, TokenUsageService.Agent agent, String compositeText, int ttlSeconds) throws Exception;

	default boolean supportsExplicitCache() { return false; }
	default boolean supportsJsonSchema() { return true; }
	default boolean prefersJsonMime() { return true; }
}



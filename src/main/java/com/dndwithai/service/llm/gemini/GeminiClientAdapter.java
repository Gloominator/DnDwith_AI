package com.dndwithai.service.llm.gemini;

import com.dndwithai.config.GeminiConfig;
import com.dndwithai.service.GeminiClient;
import com.dndwithai.service.TokenUsageService;
import com.dndwithai.service.llm.LlmClient;
import com.dndwithai.service.llm.LlmRequest;
import com.dndwithai.service.llm.LlmResponse;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

@Service
@Slf4j
@RequiredArgsConstructor
public class GeminiClientAdapter implements LlmClient {

	private final GeminiConfig geminiConfig;
	private final GeminiClient geminiClient;
	private final ObjectMapper objectMapper;
	private final TokenUsageService tokenUsageService;
	private final GeminiExplicitCacheService explicitCacheService;
    private final com.dndwithai.service.TariffService tariffService;

    private boolean shouldUsePro(com.dndwithai.service.TokenUsageService.Agent agent, String sessionId, Long userId) {
        try {
            // Try userId first if provided (for requests without a campaign)
            boolean proEverywhere = (userId != null) 
                    ? tariffService.isProEverywhereByUserId(userId)
                    : tariffService.isProEverywhere(sessionId);
            if (proEverywhere || agent == com.dndwithai.service.TokenUsageService.Agent.SUMMARY) {
                // Check if any pro URL is configured
                String proPrimary = geminiConfig.getUrlPro();
                String proStable = geminiConfig.getUrlProStable();
                boolean result = (proPrimary != null && !proPrimary.isBlank()) || (proStable != null && !proStable.isBlank());
                log.debug("[GeminiAdapter] shouldUsePro: session={}, userId={}, proEverywhere={}, agent={}, result={}", 
                        sessionId, userId, proEverywhere, agent, result);
                return result;
            }
        } catch (Exception e) {
            log.warn("[GeminiAdapter] shouldUsePro FAILED for session={}, userId={}, agent={}, defaulting to false. Error: {}", 
                    sessionId, userId, agent, e.getMessage());
        }
        return false;
    }

    /**
     * Returns true if we should use low thinking mode.
     * Only pro-test tariff uses low thinking; pro-stable uses full thinking.
     */
    private boolean shouldUseLowThinking(com.dndwithai.service.TokenUsageService.Agent agent, String sessionId, Long userId) {
        // SUMMARY agent always uses full thinking regardless of tariff
        if (agent == com.dndwithai.service.TokenUsageService.Agent.SUMMARY) {
            return false;
        }
        try {
            // Only pro-test tariff uses low thinking
            boolean result = (userId != null)
                    ? tariffService.isProTestByUserId(userId)
                    : tariffService.isProTest(sessionId);
            log.debug("[GeminiAdapter] shouldUseLowThinking: session={}, userId={}, agent={}, result={}", sessionId, userId, agent, result);
            return result;
        } catch (Exception e) {
            log.warn("[GeminiAdapter] shouldUseLowThinking FAILED for session={}, userId={}, defaulting to false. Error: {}", 
                    sessionId, userId, e.getMessage());
        }
        return false;
    }

    private boolean isProStable(String sessionId, Long userId) {
        try {
            return (userId != null)
                    ? tariffService.isProStableByUserId(userId)
                    : tariffService.isProStable(sessionId);
        } catch (Exception e) {
            return false;
        }
    }

    private String apiUrl(com.dndwithai.service.TokenUsageService.Agent agent, String sessionId, Long userId) {
        // Use Pro endpoint for SUMMARY agent when configured; default to flash otherwise
        String base = geminiConfig.getUrl();
        boolean usePro = shouldUsePro(agent, sessionId, userId);
        if (usePro) {
            // pro-stable tariff uses Gemini 2.5 Pro (stable), pro-test uses Gemini 3 Pro Preview
            try {
                boolean proStable = isProStable(sessionId, userId);
                if (proStable) {
                    String stable = geminiConfig.getUrlProStable();
                    if (stable != null && !stable.isBlank()) {
                        base = stable;
                    }
                } else {
                    base = geminiConfig.getUrlPro();
                }
                log.debug("[GeminiAdapter] apiUrl: session={}, userId={}, agent={}, proStable={}, selectedUrl={}", 
                        sessionId, userId, agent, proStable, base);
            } catch (Exception e) {
                log.warn("[GeminiAdapter] apiUrl isProStable FAILED for session={}, falling back to urlPro. Error: {}", 
                        sessionId, e.getMessage());
                base = geminiConfig.getUrlPro();
            }
        } else {
            log.debug("[GeminiAdapter] apiUrl: session={}, userId={}, agent={}, using flash (usePro=false)", sessionId, userId, agent);
        }
        return base + "?key=" + geminiConfig.getKey();
    }

	@Override
	public LlmResponse generate(LlmRequest req) throws Exception {
        Long userId = req.getUserId();
        // Enforce tariff limits centrally before making any provider calls
        try {
            if (userId != null) {
                tariffService.assertNotBlockedByUserId(userId);
            } else {
                tariffService.assertNotBlocked(req.getSessionId());
            }
        } catch (org.springframework.web.server.ResponseStatusException rse) {
            throw rse;
        } catch (Exception e) {
            // Fail-open on unexpected errors in tariff check to avoid hard outages
        }
		// Never attach schema for EDITOR agent, regardless of caller
		if (req.getAgent() == TokenUsageService.Agent.EDITOR) {
			req.setResponseSchema(null);
		}

        TokenUsageService.Agent agent = (req.getAgent() == null)
                ? TokenUsageService.Agent.OTHER
                : req.getAgent();
        // Determine if using low thinking mode
        // pro-test uses low thinking, pro-stable uses full thinking, SUMMARY always uses full thinking
        boolean useLowThinking = shouldUseLowThinking(agent, req.getSessionId(), userId);

		String requestBody;
		if (req.getCachedContentName() != null && !req.getCachedContentName().isEmpty()) {
			if (req.getResponseSchema() != null) {
				requestBody = buildRequestWithCacheAndSchema(req.getCachedContentName(), req.getUserPrompt(), coalesce(req.getTemperature(), 1.0), req.getMaxOutputTokens(), req.getResponseSchema(), useLowThinking);
			} else if (req.isMimeJson()) {
				requestBody = buildRequestWithCacheJson(req.getCachedContentName(), req.getUserPrompt(), coalesce(req.getTemperature(), 0.2), req.getMaxOutputTokens(), useLowThinking);
			} else {
				requestBody = buildRequestWithCacheJson(req.getCachedContentName(), req.getUserPrompt(), coalesce(req.getTemperature(), 1.0), req.getMaxOutputTokens(), useLowThinking);
			}
		} else {
			if (req.getResponseSchema() != null) {
				requestBody = buildRequestWithSystemAndSchema(req.getSystemPrompt(), req.getUserPrompt(), coalesce(req.getTemperature(), 1.0), req.getMaxOutputTokens(), req.getResponseSchema(), useLowThinking);
			} else if (req.isMimeJson()) {
				requestBody = buildRequestWithSystemJson(req.getSystemPrompt(), req.getUserPrompt(), coalesce(req.getTemperature(), 0.5), req.getMaxOutputTokens(), useLowThinking);
			} else {
				requestBody = buildRequestWithSystem(req.getSystemPrompt(), req.getUserPrompt(), coalesce(req.getTemperature(), 1.0), req.getMaxOutputTokens(), useLowThinking);
			}
		}
        String fullUrl = apiUrl(agent, req.getSessionId(), userId);
		String responseBody;
        try {
            responseBody = geminiClient.postJsonWithRetries(fullUrl, requestBody, req.getSessionId());
		} catch (java.io.IOException ioe) {
			String msg = ioe.getMessage() == null ? "" : ioe.getMessage();
			boolean looksLikeSchema400 = msg.contains("Unexpected response code: 400") && (msg.contains("response_schema") || msg.contains("additionalProperties"));
			if (req.getResponseSchema() != null && looksLikeSchema400) {
				log.warn("Gemini rejected response_schema (400). Retrying without schema for agent {}.", req.getAgent());
				// Retry once without schema
				req.setResponseSchema(null);
				if (req.getCachedContentName() != null && !req.getCachedContentName().isEmpty()) {
					requestBody = buildRequestWithCacheJson(req.getCachedContentName(), req.getUserPrompt(), coalesce(req.getTemperature(), 0.2), req.getMaxOutputTokens(), useLowThinking);
				} else if (req.isMimeJson()) {
					requestBody = buildRequestWithSystemJson(req.getSystemPrompt(), req.getUserPrompt(), coalesce(req.getTemperature(), 0.5), req.getMaxOutputTokens(), useLowThinking);
				} else {
					requestBody = buildRequestWithSystem(req.getSystemPrompt(), req.getUserPrompt(), coalesce(req.getTemperature(), 1.0), req.getMaxOutputTokens(), useLowThinking);
				}
                responseBody = geminiClient.postJsonWithRetries(fullUrl, requestBody, req.getSessionId());
			} else {
				throw ioe;
			}
		}
        TokenUsageService.CacheMode cacheMode = (req.getCachedContentName() != null && !req.getCachedContentName().isEmpty())
                ? TokenUsageService.CacheMode.EXPLICIT
                : TokenUsageService.CacheMode.IMPLICIT;
        // agent already resolved above for routing and metrics
        String text = extractContentFromGeminiResponse(responseBody, req.getSessionId(), cacheMode, agent);
		return LlmResponse.builder()
				.text(text)
				.rawBody(responseBody)
                .cacheMode(cacheMode)
				.build();
	}

	@Override
	public String ensureCachedContent(String sessionId, String compositeText, int ttlSeconds) throws Exception {
		return explicitCacheService.ensureGlobalCompositeCache(sessionId, compositeText, ttlSeconds);
	}

	@Override
	public boolean supportsExplicitCache() { return true; }

	@Override
	public boolean prefersJsonMime() { return true; }

	private double coalesce(Double val, double def) { return val == null ? def : val; }

	// ===== Request body builders (provider-specific) =====
	private ObjectNode createSystemInstructionNode(String text) {
		ObjectNode systemInstruction = objectMapper.createObjectNode();
		ArrayNode systemParts = objectMapper.createArrayNode();
		ObjectNode systemPart = objectMapper.createObjectNode();
		systemPart.put("text", text);
		systemParts.add(systemPart);
		systemInstruction.set("parts", systemParts);
		return systemInstruction;
	}

	private ObjectNode createUserContentNode(String userPrompt) {
		ObjectNode userContent = objectMapper.createObjectNode();
		ArrayNode userParts = objectMapper.createArrayNode();
		ObjectNode userPart = objectMapper.createObjectNode();
		userPart.put("text", userPrompt);
		userParts.add(userPart);
		userContent.set("parts", userParts);
		userContent.put("role", "user");
		return userContent;
	}

	private ObjectNode createGenerationConfig(double temperature, int maxOutputTokens, boolean useLowThinking) {
		ObjectNode generationConfig = objectMapper.createObjectNode();
		generationConfig.put("temperature", temperature);
		generationConfig.put("maxOutputTokens", maxOutputTokens);
		// For Gemini 3 Pro: set thinking level to "low" for faster responses
		// (except SUMMARY agent which keeps full thinking for quality)
		if (useLowThinking) {
			ObjectNode thinkingConfig = objectMapper.createObjectNode();
			thinkingConfig.put("thinkingLevel", "low");
			generationConfig.set("thinkingConfig", thinkingConfig);
		}
		return generationConfig;
	}

	private ObjectNode createGenerationConfigJson(double temperature, int maxOutputTokens, boolean useLowThinking) {
		ObjectNode generationConfig = createGenerationConfig(temperature, maxOutputTokens, useLowThinking);
		generationConfig.put("response_mime_type", "application/json");
		return generationConfig;
	}

	private ObjectNode createGenerationConfigJsonWithSchema(double temperature, int maxOutputTokens, JsonNode responseSchema, boolean useLowThinking) {
		ObjectNode generationConfig = createGenerationConfigJson(temperature, maxOutputTokens, useLowThinking);
		generationConfig.set("response_schema", responseSchema);
		return generationConfig;
	}

	private ObjectNode createRequestBodyWithSystemAndUser(String systemPrompt, String userPrompt) {
		ObjectNode requestBody = objectMapper.createObjectNode();
		ArrayNode contents = objectMapper.createArrayNode();
		requestBody.set("systemInstruction", createSystemInstructionNode(systemPrompt));
		contents.add(createUserContentNode(userPrompt));
		requestBody.set("contents", contents);
		return requestBody;
	}

	private ObjectNode createRequestBodyWithCachedContent(String cachedContentName, String userPrompt) {
		ObjectNode requestBody = objectMapper.createObjectNode();
		ArrayNode contents = objectMapper.createArrayNode();
		requestBody.put("cachedContent", cachedContentName);
		contents.add(createUserContentNode(userPrompt));
		requestBody.set("contents", contents);
		return requestBody;
	}

	private String buildRequestWithSystem(String systemPrompt, String userPrompt, double temperature, int maxOutputTokens, boolean useLowThinking) throws com.fasterxml.jackson.core.JsonProcessingException {
		ObjectNode requestBody = createRequestBodyWithSystemAndUser(systemPrompt, userPrompt);
		ObjectNode generationConfig = createGenerationConfig(temperature, maxOutputTokens, useLowThinking);
		requestBody.set("generationConfig", generationConfig);
		return objectMapper.writeValueAsString(requestBody);
	}

	private String buildRequestWithSystemJson(String systemPrompt, String userPrompt, double temperature, int maxOutputTokens, boolean useLowThinking) throws com.fasterxml.jackson.core.JsonProcessingException {
		ObjectNode requestBody = createRequestBodyWithSystemAndUser(systemPrompt, userPrompt);
		ObjectNode generationConfig = createGenerationConfigJson(temperature, maxOutputTokens, useLowThinking);
		requestBody.set("generationConfig", generationConfig);
		return objectMapper.writeValueAsString(requestBody);
	}

	private String buildRequestWithSystemAndSchema(String systemPrompt, String userPrompt, double temperature, int maxOutputTokens, JsonNode responseSchema, boolean useLowThinking) throws com.fasterxml.jackson.core.JsonProcessingException {
		ObjectNode requestBody = createRequestBodyWithSystemAndUser(systemPrompt, userPrompt);
		ObjectNode generationConfig = createGenerationConfigJsonWithSchema(temperature, maxOutputTokens, responseSchema, useLowThinking);
		requestBody.set("generationConfig", generationConfig);
		return objectMapper.writeValueAsString(requestBody);
	}

	private String buildRequestWithCacheJson(String cachedContentName, String userPrompt, double temperature, int maxOutputTokens, boolean useLowThinking) throws com.fasterxml.jackson.core.JsonProcessingException {
		ObjectNode requestBody = createRequestBodyWithCachedContent(cachedContentName, userPrompt);
		ObjectNode generationConfig = createGenerationConfigJson(temperature, maxOutputTokens, useLowThinking);
		requestBody.set("generationConfig", generationConfig);
		return objectMapper.writeValueAsString(requestBody);
	}

	private String buildRequestWithCacheAndSchema(String cachedContentName, String userPrompt, double temperature, int maxOutputTokens, JsonNode responseSchema, boolean useLowThinking) throws com.fasterxml.jackson.core.JsonProcessingException {
		ObjectNode requestBody = createRequestBodyWithCachedContent(cachedContentName, userPrompt);
		ObjectNode generationConfig = createGenerationConfigJsonWithSchema(temperature, maxOutputTokens, responseSchema, useLowThinking);
		requestBody.set("generationConfig", generationConfig);
		return objectMapper.writeValueAsString(requestBody);
	}

	// ===== Response extraction =====
    private String extractContentFromGeminiResponse(String responseBody, String sessionId, TokenUsageService.CacheMode cacheMode, TokenUsageService.Agent agent) throws com.fasterxml.jackson.core.JsonProcessingException {
		JsonNode responseJson = objectMapper.readTree(responseBody);
		JsonNode usageMetadata = responseJson.get("usageMetadata");
		if (usageMetadata != null) {
			int promptTokenCount = usageMetadata.path("promptTokenCount").asInt(0);
			int candidatesTokenCount = usageMetadata.path("candidatesTokenCount").asInt(0);
			int totalTokenCount = usageMetadata.path("totalTokenCount").asInt(0);
			int cachedContentTokenCount = usageMetadata.path("cachedContentTokenCount").asInt(0);
			try {
                tokenUsageService.recordAgent(sessionId, agent, cacheMode, promptTokenCount, cachedContentTokenCount, candidatesTokenCount);
                // Also record dollar-cost into the active tariff cycle (if any)
                tariffService.recordImplicitCallCost(sessionId, cacheMode, agent, promptTokenCount, cachedContentTokenCount, candidatesTokenCount);
			} catch (Exception ignored) {}
		}
		JsonNode candidates = responseJson.get("candidates");
		if (candidates != null && candidates.isArray() && !candidates.isEmpty()) {
			JsonNode firstCandidate = candidates.get(0);
			String extractedText = null;
			JsonNode content = firstCandidate.get("content");
			if (content != null) {
				JsonNode parts = content.get("parts");
				if (parts != null && parts.isArray() && !parts.isEmpty()) {
					JsonNode firstPart = parts.get(0);
					JsonNode text = firstPart.get("text");
					if (text != null) {
						extractedText = text.asText().trim();
					}
				}
			}
			JsonNode finishReason = firstCandidate.get("finishReason");
			if (finishReason != null) {
				String reason = finishReason.asText();
				if ("MAX_TOKENS".equals(reason)) {
					if (extractedText != null && !extractedText.isEmpty()) {
						return extractedText;
					}
					return null;
				}
			}
			if (extractedText != null) {
				return extractedText;
			}
		}
		return null;
	}
}





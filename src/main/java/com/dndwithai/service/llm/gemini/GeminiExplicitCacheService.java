package com.dndwithai.service.llm.gemini;

import com.dndwithai.config.GeminiConfig;
import com.dndwithai.service.TokenUsageService;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

@Service
@Slf4j
@RequiredArgsConstructor
public class GeminiExplicitCacheService {

	private final GeminiConfig geminiConfig;
	private final OkHttpClient okHttpClient;
	private final ObjectMapper objectMapper;
	private final TokenUsageService tokenUsageService;
    private final com.dndwithai.service.TariffService tariffService;

	private record CachedEntry(String cachedName, long expiresAtMillis, Long cooldownUntilMillis) {
		CachedEntry withCooldown(long cooldownUntilMillis) {
			return new CachedEntry(this.cachedName, this.expiresAtMillis, cooldownUntilMillis);
		}
	}

	private final Map<String, CachedEntry> globalCacheByHash = new ConcurrentHashMap<>();
	private static final long SAFETY_MARGIN_MILLIS = 10 * 60 * 1000; // 10m

	public String ensureGlobalCompositeCache(String sessionId, String compositeText, int ttlSeconds) throws IOException, NoSuchAlgorithmException {
		// Provider requires a minimum total token count for cached contents (observed 1024)
		// Skip explicit caching to avoid 400 INVALID_ARGUMENT on small prompts
		int estimatedTokens = estimateTokens(compositeText);
		if (estimatedTokens < 1024) {
			log.debug("Skipping explicit cache: estimatedTokens={} below minimum 1024", estimatedTokens);
			return null;
		}
		// First check if we can resolve the tariff at all - if not, skip caching to avoid model mismatch
		String tariffName;
		try {
			tariffName = tariffService.getTariffName(sessionId);
		} catch (Exception e) {
			log.warn("[ExplicitCache] Failed to get tariff for session={}, skipping explicit cache. Error: {}", 
					sessionId, e.getMessage());
			return null;
		}
		
		// If tariff is null, the campaign/user doesn't exist yet (race condition with /saves/upsert)
		// Skip caching to avoid creating flash cache that conflicts with pro API calls later
		if (tariffName == null) {
			log.info("[ExplicitCache] Skipping cache for session={}: campaign/user not found yet (possible race condition)", sessionId);
			return null;
		}
		
		boolean useProModel = "pro-test".equals(tariffName) || "pro-stable".equals(tariffName);
		boolean useProStable = "pro-stable".equals(tariffName);
		log.debug("[ExplicitCache] Tariff check for session={}: tariff={}, proEverywhere={}, proStable={}", 
				sessionId, tariffName, useProModel, useProStable);
		
		// pro-stable uses Gemini 2.5 Pro, pro-test uses Gemini 3 Pro Preview
		String model;
		if (useProStable) {
			model = "models/gemini-2.5-pro";
		} else if (useProModel) {
			model = "models/gemini-3-pro-preview";
		} else {
			model = "models/gemini-2.5-flash";
		}
		log.info("[ExplicitCache] Selected model={} for session={} (tariff={}, proStable={}, proEverywhere={})", 
				model, sessionId, tariffName, useProStable, useProModel);
		String fingerprint = sha256Hex(compositeText);
		String cacheKey = model + ":" + fingerprint;
		long now = System.currentTimeMillis();
		CachedEntry entry = globalCacheByHash.get(cacheKey);
		if (entry != null && entry.expiresAtMillis > now) {
			if (entry.cooldownUntilMillis == null || now >= entry.cooldownUntilMillis) {
				if (entry.cachedName != null && !entry.cachedName.isEmpty() && verifyCachedContentExists(entry.cachedName)) {
					log.info("Reusing explicit cache by hash: {} -> {}", fingerprint.substring(0, 8), entry.cachedName);
					return entry.cachedName;
				}
				log.warn("Cached content missing remotely for hash {}, recreating", fingerprint.substring(0, 8));
			} else {
				log.warn("Cache create cooldown active for hash {} until {}", fingerprint.substring(0, 8), Instant.ofEpochMilli(entry.cooldownUntilMillis));
				return entry.cachedName;
			}
		}

		String nameSuffix = useProModel ? "-pro" : "-flash";
		CreateResult created = createCachedContentResourceWithBackoff("dm-cache-" + fingerprint.substring(0, 8) + nameSuffix, model, compositeText, ttlSeconds, fingerprint, entry);
            if (created != null && created.name != null && !created.name.isEmpty()) {
			long expiresAt = now + (ttlSeconds * 1000L) - SAFETY_MARGIN_MILLIS;
			globalCacheByHash.put(cacheKey, new CachedEntry(created.name, expiresAt, null));
			log.info("Created/updated explicit cache {} for hash {} (expires ~{})", created.name, fingerprint.substring(0, 8), Instant.ofEpochMilli(expiresAt));
            if (created.createdNew) {
				try {
                    // Use the already computed estimate for recording usage
                    tokenUsageService.recordExplicitCacheCreation(sessionId, estimatedTokens, ttlSeconds);
                    // Add dollar-cost to the user's active tariff cycle, if any
                    try { tariffService.recordExplicitCacheCreation(sessionId, estimatedTokens, ttlSeconds); } catch (Exception ignore) {}
				} catch (Exception e) {
					log.debug("Failed to record explicit cache creation tokens: {}", e.toString());
				}
			}
			return created.name;
		}
		return entry != null ? entry.cachedName : null;
	}

	private static final class CreateResult { final String name; final boolean createdNew; CreateResult(String name, boolean createdNew){ this.name = name; this.createdNew = createdNew; } }

	private CreateResult createCachedContentResourceWithBackoff(String displayName, String model, String text, int ttlSeconds, String hash, CachedEntry priorEntry) throws IOException {
		String createUrl = "https://generativelanguage.googleapis.com/v1beta/cachedContents?key=" + geminiConfig.getKey();
		int maxAttempts = 5;
		long baseMs = 1000;
		long maxMs = 60000;
		for (int attempt = 1; attempt <= maxAttempts; attempt++) {
			var body = objectMapper.createObjectNode();
			body.put("model", model);
			body.put("displayName", displayName);
			body.put("ttl", ttlSeconds + "s");
			var contents = objectMapper.createArrayNode();
			var content = objectMapper.createObjectNode();
			content.put("role", "user");
			var parts = objectMapper.createArrayNode();
			java.util.List<String> chunks = chunkText(text, 7000);
			log.info("cachedContents create attempt {}/{} for displayName={} ttl={}s parts={} textLength={}",
					attempt, maxAttempts, displayName, ttlSeconds, chunks.size(), (text == null ? 0 : text.length()));
			for (String chunk : chunks) {
				var part = objectMapper.createObjectNode();
				part.put("text", chunk);
				parts.add(part);
			}
			content.set("parts", parts);
			contents.add(content);
			body.set("contents", contents);

			String requestBody = objectMapper.writeValueAsString(body);
			okhttp3.Request request = new okhttp3.Request.Builder()
					.url(createUrl)
					.post(okhttp3.RequestBody.create(requestBody, MediaType.parse("application/json")))
					.addHeader("Content-Type", "application/json")
					.build();
			try (Response response = okHttpClient.newCall(request).execute()) {
				int code = response.code();
				String respBody = response.body() != null ? response.body().string() : "";
				if (code >= 200 && code < 300) {
					log.info("cachedContents create attempt {}/{} succeeded with HTTP {}", attempt, maxAttempts, code);
					JsonNode json = objectMapper.readTree(respBody);
					String name = json.path("name").asText("");
					if (name == null || name.isEmpty()) {
						log.error("cachedContent create returned no name: {}", respBody);
						return null;
					}
					return new CreateResult(name, true);
				}
				if (code == 409) {
					log.warn("cachedContents create returned 409 AlreadyExists for hash {}", hash.substring(0, 8));
					if (priorEntry != null && priorEntry.cachedName != null) {
						return new CreateResult(priorEntry.cachedName, false);
					}
				}
				if (code == 429 || code >= 500) {
					long retryAfterMs = parseRetryAfterMillis(response);
					long backoff = retryAfterMs > 0 ? retryAfterMs : computeBackoffDelay(baseMs, attempt, maxMs);
					String retryAfterHeader = response.header("Retry-After");
					String bodySnippet = respBody.length() > 500 ? respBody.substring(0, 500) + "..." : respBody;
					log.warn("cachedContents create attempt {}/{} received HTTP {}. Retry-After: {}. Backoff: {} ms. Body: {}",
							attempt, maxAttempts, code, retryAfterHeader, backoff, bodySnippet);
				setCooldown(model + ":" + hash, backoff);
					sleepSilently(backoff);
					continue;
				}
				log.error("Failed to create cachedContent ({}): {}", code, respBody);
				return null;
			} catch (IOException ioe) {
				long backoff = computeBackoffDelay(baseMs, attempt, maxMs);
				log.warn("cachedContents create attempt {}/{} failed with {}: {}. Backoff: {} ms",
						attempt, maxAttempts, ioe.getClass().getSimpleName(), ioe.getMessage(), backoff);
			setCooldown(model + ":" + hash, backoff);
				sleepSilently(backoff);
			}
		}
		return null;
	}

	private boolean verifyCachedContentExists(String cachedName) {
		try {
			String url = "https://generativelanguage.googleapis.com/v1beta/" + cachedName + "?key=" + geminiConfig.getKey();
			Request request = new Request.Builder()
					.url(url)
					.get()
					.addHeader("Content-Type", "application/json")
					.build();
			try (Response response = okHttpClient.newCall(request).execute()) {
				int code = response.code();
				return code >= 200 && code < 300;
			}
		} catch (Exception e) {
			log.debug("Failed to verify cached content existence for {}: {}", cachedName, e.toString());
			return false;
		}
	}

	private void setCooldown(String cacheKey, long delayMs) {
		long until = System.currentTimeMillis() + delayMs;
		globalCacheByHash.compute(cacheKey, (h, existing) -> {
			if (existing == null) return new CachedEntry(null, 0L, until);
			return existing.withCooldown(until);
		});
	}

	private long parseRetryAfterMillis(Response response) {
		String ra = response.header("Retry-After");
		if (ra == null) return 0L;
		try {
			long seconds = Long.parseLong(ra.trim());
			return seconds * 1000L;
		} catch (NumberFormatException nfe) {
			try {
				Instant when = Instant.parse(ra.trim());
				long diff = Duration.between(Instant.now(), when).toMillis();
				return Math.max(0L, diff);
			} catch (Exception ignored) {
				return 0L;
			}
		}
	}

	private long computeBackoffDelay(long baseMs, int attempt, long maxMs) {
		long exp = (long) (baseMs * Math.pow(2, attempt - 1));
		long jitter = (long) (exp * 0.2 * (Math.random() * 2 - 1));
		long withJitter = exp + jitter;
		return Math.min(Math.max(withJitter, baseMs), maxMs);
	}

	private void sleepSilently(long ms) {
		try { Thread.sleep(ms); } catch (InterruptedException ie) { Thread.currentThread().interrupt(); }
	}

	private java.util.List<String> chunkText(String text, int maxChunkSize) {
		java.util.List<String> chunks = new java.util.ArrayList<>();
		if (text == null) return chunks;
		int len = text.length();
		for (int i = 0; i < len; i += maxChunkSize) {
			int end = Math.min(len, i + maxChunkSize);
			chunks.add(text.substring(i, end));
		}
		return chunks;
	}

	private String sha256Hex(String input) throws NoSuchAlgorithmException {
		MessageDigest md = MessageDigest.getInstance("SHA-256");
		byte[] digest = md.digest((input == null ? "" : input).getBytes(java.nio.charset.StandardCharsets.UTF_8));
		StringBuilder sb = new StringBuilder();
		for (byte b : digest) {
			sb.append(String.format("%02x", b));
		}
		return sb.toString();
	}

	// Rough estimation used elsewhere: ~4 characters per token
	private int estimateTokens(String text) {
		int len = text == null ? 0 : text.length();
		return Math.round(len / 4.0f);
	}
}



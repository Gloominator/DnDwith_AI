package com.dndwithai.service;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;
import org.springframework.stereotype.Service;
import com.dndwithai.service.logging.AppLogService;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.Duration;
import java.time.Instant;
import java.time.format.DateTimeFormatter;
import java.util.concurrent.ThreadLocalRandom;

@Service
@Slf4j
@RequiredArgsConstructor
public class GeminiClient {

	private final OkHttpClient okHttpClient;
    private final AppLogService appLogService;

	// Mirrors AIService.postJsonWithRetries behavior (no semantics change)
	public String postJsonWithRetries(String url, String jsonBody) throws IOException {
		int maxAttempts = 3;
		long baseMs = 1500;
		long maxMs = 12000;
		String modelName = extractModelName(url);
		int payloadKb = jsonBody == null ? 0 : jsonBody.length() / 1024;
		
		for (int attempt = 1; attempt <= maxAttempts; attempt++) {
			Request request = new Request.Builder()
					.url(url)
					.post(RequestBody.create(jsonBody, MediaType.parse("application/json")))
					.addHeader("Content-Type", "application/json")
					.build();
			
			long startTime = System.currentTimeMillis();
			log.info("[Gemini] Sending request: model={}, payload={}KB, attempt={}/{}", modelName, payloadKb, attempt, maxAttempts);
			
			try (Response response = okHttpClient.newCall(request).execute()) {
				long firstByteTime = System.currentTimeMillis() - startTime;
				int code = response.code();
				String body = response.body() != null ? response.body().string() : "";
				long totalTime = System.currentTimeMillis() - startTime;
				
				if (code >= 200 && code < 300) {
					log.info("[Gemini] Response OK: model={}, firstByte={}ms, total={}ms, responseSize={}KB", 
						modelName, firstByteTime, totalTime, body.length() / 1024);
					return body;
				}
				if (code == 429 || code == 503 || code >= 500) {
					long ra = parseRetryAfterMillis(response);
					long backoff = ra > 0 ? ra : computeBackoffDelay(baseMs, attempt, maxMs);
					log.warn("[Gemini] Retryable error: model={}, code={}, firstByte={}ms, backoff={}ms, attempt={}/{}", 
						modelName, code, firstByteTime, backoff, attempt, maxAttempts);
					sleepSilently(backoff);
					continue;
				}
				// For 4xx errors (e.g., schema issues), dump both request and response for debugging
				// But avoid repeated large dumps for common schema 400s to reduce I/O churn
				log.error("[Gemini] Client error: model={}, code={}, firstByte={}ms", modelName, code, firstByteTime);
				try {
					String lower = body == null ? "" : body.toLowerCase();
					boolean isSchema400 = code == 400 && (lower.contains("response_schema") || lower.contains("additionalproperties"));
					String tag = "HTTP_" + code;
					if (!isSchema400) {
						dumpRequestBodyForDebug(jsonBody, tag);
						dumpResponseBodyForDebug(body, tag);
					} else {
						log.warn("Suppressing large request/response dump for known schema 400 to reduce log churn");
					}
				} catch (Exception ignored) {}
				throw new IOException("Unexpected response code: " + code + " body=" + body);
			} catch (IOException ioe) {
				long elapsed = System.currentTimeMillis() - startTime;
				log.warn("[Gemini] IO error after {}ms: model={}, error={}, attempt={}/{}", 
					elapsed, modelName, ioe.getMessage(), attempt, maxAttempts);
				if (attempt == maxAttempts) throw ioe;
				long backoff = computeBackoffDelay(baseMs, attempt, maxMs);
				sleepSilently(backoff);
			}
		}
		throw new IOException("Retries exhausted for POST " + maskApiKey(url));
	}

    // Overload that attaches session context and logs request/response to per-user folders on 4xx
    public String postJsonWithRetries(String url, String jsonBody, String sessionId) throws IOException {
        int maxAttempts = 3;
        long baseMs = 1500;
        long maxMs = 12000;
        String modelName = extractModelName(url);
        int payloadKb = jsonBody == null ? 0 : jsonBody.length() / 1024;
        
        for (int attempt = 1; attempt <= maxAttempts; attempt++) {
            Request request = new Request.Builder()
                    .url(url)
                    .post(RequestBody.create(jsonBody, MediaType.parse("application/json")))
                    .addHeader("Content-Type", "application/json")
                    .build();
            
            long startTime = System.currentTimeMillis();
            log.info("[Gemini] Sending request: model={}, payload={}KB, attempt={}/{}, session={}", 
                modelName, payloadKb, attempt, maxAttempts, sessionId != null ? sessionId.substring(0, Math.min(8, sessionId.length())) : "null");
            
            try (Response response = okHttpClient.newCall(request).execute()) {
                long firstByteTime = System.currentTimeMillis() - startTime;
                int code = response.code();
                String body = response.body() != null ? response.body().string() : "";
                long totalTime = System.currentTimeMillis() - startTime;
                
                if (code >= 200 && code < 300) {
                    log.info("[Gemini] Response OK: model={}, firstByte={}ms, total={}ms, responseSize={}KB", 
                        modelName, firstByteTime, totalTime, body.length() / 1024);
                    return body;
                }
                if (code == 429 || code == 503 || code >= 500) {
                    long ra = parseRetryAfterMillis(response);
                    long backoff = ra > 0 ? ra : computeBackoffDelay(baseMs, attempt, maxMs);
                    log.warn("[Gemini] Retryable error: model={}, code={}, firstByte={}ms, backoff={}ms, attempt={}/{}", 
                        modelName, code, firstByteTime, backoff, attempt, maxAttempts);
                    sleepSilently(backoff);
                    continue;
                }
                // For 4xx errors - capture request/response under the user derived from sessionId
                log.error("[Gemini] Client error: model={}, code={}, firstByte={}ms", modelName, code, firstByteTime);
                try {
                    String tag = "HTTP_" + code;
                    appLogService.logGeminiRequest(sessionId, tag, jsonBody);
                    appLogService.logGeminiResponse(sessionId, tag, body);
                } catch (Exception ignored) {}
                throw new IOException("Unexpected response code: " + code + " body=" + body);
            } catch (IOException ioe) {
                long elapsed = System.currentTimeMillis() - startTime;
                log.warn("[Gemini] IO error after {}ms: model={}, error={}, attempt={}/{}", 
                    elapsed, modelName, ioe.getMessage(), attempt, maxAttempts);
                if (attempt == maxAttempts) throw ioe;
                long backoff = computeBackoffDelay(baseMs, attempt, maxMs);
                sleepSilently(backoff);
            }
        }
        throw new IOException("Retries exhausted for POST " + maskApiKey(url));
    }

	/**
	 * Masks API keys embedded as "?key=..." or "&key=..." query params in URLs to avoid leaking secrets in logs/errors.
	 */
	private String maskApiKey(String originalUrl) {
		if (originalUrl == null) return null;
		try {
			// Replace value of key= with *** (preserve presence of the param)
			return originalUrl.replaceAll("([?&]key=)([^&#]+)", "$1***");
		} catch (Exception ignored) {
			return originalUrl;
		}
	}

	/**
	 * Extracts model name from Gemini API URL for logging (e.g., "gemini-2.5-flash" from full URL).
	 */
	private String extractModelName(String url) {
		if (url == null) return "unknown";
		try {
			// URL pattern: .../models/{model-name}:generateContent?key=...
			int modelsIdx = url.indexOf("/models/");
			if (modelsIdx < 0) return "unknown";
			int start = modelsIdx + 8; // length of "/models/"
			int end = url.indexOf(":", start);
			if (end < 0) end = url.indexOf("?", start);
			if (end < 0) end = url.length();
			return url.substring(start, end);
		} catch (Exception e) {
			return "unknown";
		}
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
		long jitter = (long) (exp * 0.2 * (ThreadLocalRandom.current().nextDouble() * 2 - 1));
		long withJitter = exp + jitter;
		return Math.min(Math.max(withJitter, baseMs), maxMs);
	}

	private void sleepSilently(long ms) {
		try { Thread.sleep(ms); } catch (InterruptedException ie) { Thread.currentThread().interrupt(); }
	}

	private void dumpResponseBodyForDebug(String responseBody, String reasonTag) {
		try {
			String dirName = "logs";
			Path dir = Paths.get(dirName);
			if (!Files.exists(dir)) {
				Files.createDirectories(dir);
			}
			String ts = java.time.ZonedDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss_SSS"));
			String fileName = String.format("gemini_response_%s_%s.json", reasonTag, ts);
			Path out = dir.resolve(fileName);
			Files.writeString(out, responseBody);
			int len = responseBody == null ? 0 : responseBody.length();
			log.warn("Dumped Gemini raw response to {} ({} chars)", out.toAbsolutePath(), len);
		} catch (Exception e) {
			log.warn("Failed to dump Gemini raw response: {}", e.toString());
		}
	}

	private void dumpRequestBodyForDebug(String requestBody, String reasonTag) {
		try {
			String dirName = "logs";
			Path dir = Paths.get(dirName);
			if (!Files.exists(dir)) {
				Files.createDirectories(dir);
			}
			String ts = java.time.ZonedDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss_SSS"));
			String fileName = String.format("gemini_request_%s_%s.json", reasonTag, ts);
			Path out = dir.resolve(fileName);
			Files.writeString(out, requestBody);
			int len = requestBody == null ? 0 : requestBody.length();
			log.warn("Dumped Gemini request payload to {} ({} chars)", out.toAbsolutePath(), len);
		} catch (Exception e) {
			log.warn("Failed to dump Gemini request payload: {}", e.toString());
		}
	}
}



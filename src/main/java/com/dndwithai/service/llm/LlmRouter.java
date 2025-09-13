package com.dndwithai.service.llm;

import com.dndwithai.config.AIProviderProperties;
import lombok.RequiredArgsConstructor;
import org.springframework.context.annotation.Primary;
import org.springframework.stereotype.Service;

@Service
@RequiredArgsConstructor
public class LlmRouter {

	private final LlmClient geminiClientAdapter;
	private final AIProviderProperties props;

	public LlmClient resolve(String providerId, String modelId) {
		String provider = providerId != null ? providerId : props.getProvider();
		// For now only gemini is wired; use defaults
		return geminiClientAdapter;
	}
}



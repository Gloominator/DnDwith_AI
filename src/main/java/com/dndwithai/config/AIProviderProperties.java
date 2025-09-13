package com.dndwithai.config;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.context.annotation.Configuration;

@Configuration
@ConfigurationProperties(prefix = "ai")
@Data
public class AIProviderProperties {

	private String provider = "gemini"; // future: openai, anthropic
	private String model = "models/gemini-2.5-flash";
}



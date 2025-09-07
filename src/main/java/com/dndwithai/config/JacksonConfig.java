package com.dndwithai.config;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class JacksonConfig {
    
    @Bean
    public ObjectMapper objectMapper() {
        ObjectMapper mapper = new ObjectMapper();
        
        // Don't change global naming strategy to avoid issues with requests
        // Individual fields that need snake_case will use @JsonProperty annotations
        
        return mapper;
    }
}
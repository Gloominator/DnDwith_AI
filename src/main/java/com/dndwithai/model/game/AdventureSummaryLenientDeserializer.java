package com.dndwithai.model.game;

import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.databind.DeserializationContext;
import com.fasterxml.jackson.databind.JsonDeserializer;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.io.IOException;

/**
 * Accepts either an object or a JSON string for AdventureSummary.
 */
public class AdventureSummaryLenientDeserializer extends JsonDeserializer<AdventureSummary> {
    private static final ObjectMapper MAPPER = new ObjectMapper();

    @Override
    public AdventureSummary deserialize(JsonParser p, DeserializationContext ctxt) throws IOException {
        JsonNode node = p.getCodec().readTree(p);

        if (node == null || node.isNull()) {
            return null;
        }

        // If value is a string, try to parse JSON from it
        if (node.isTextual()) {
            String text = node.asText();
            if (text == null || text.isBlank()) {
                return null;
            }
            try {
                JsonNode inner = MAPPER.readTree(text);
                return fromNode(inner);
            } catch (Exception ignored) {
                // Fallback: treat entire text as adventureHistory
                return new AdventureSummary(text, "");
            }
        }

        // Otherwise treat as object
        return fromNode(node);
    }

    private AdventureSummary fromNode(JsonNode node) {
        if (node == null || node.isNull()) return null;
        String adventureHistory = node.has("adventureHistory") && node.get("adventureHistory").isTextual()
                ? node.get("adventureHistory").asText() : "";
        String keyRelationships = node.has("keyRelationships") && node.get("keyRelationships").isTextual()
                ? node.get("keyRelationships").asText() : "";
        return new AdventureSummary(adventureHistory, keyRelationships);
    }
}



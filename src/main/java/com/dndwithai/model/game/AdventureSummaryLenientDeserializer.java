package com.dndwithai.model.game;

import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.databind.DeserializationContext;
import com.fasterxml.jackson.databind.JsonDeserializer;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

/**
 * Accepts either an object or a JSON string for AdventureSummary.
 */
public class AdventureSummaryLenientDeserializer extends JsonDeserializer<AdventureSummary> {
    private static final ObjectMapper MAPPER = new ObjectMapper();

    @Override
    public AdventureSummary deserialize(JsonParser p, DeserializationContext cctxt) throws IOException {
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
                AdventureSummary s = AdventureSummary.createEmptyV2();
                s.setAdventureHistory(text);
                return s;
            }
        }

        // Otherwise treat as object
        return fromNode(node);
    }

    private AdventureSummary fromNode(JsonNode node) {
        if (node == null || node.isNull()) return null;

        AdventureSummary out = AdventureSummary.createEmptyV2();

        // Legacy aggregated strings
        if (node.has("adventureHistory") && node.get("adventureHistory").isTextual()) {
            out.setAdventureHistory(node.get("adventureHistory").asText());
        }
        if (node.has("keyRelationships") && node.get("keyRelationships").isTextual()) {
            out.setKeyRelationships(node.get("keyRelationships").asText());
        }

        // v2 fields (optional)
        if (node.has("version") && node.get("version").canConvertToInt()) {
            out.setVersion(node.get("version").asInt());
        }
        if (node.has("lastSummarizedMessageIndex") && node.get("lastSummarizedMessageIndex").canConvertToInt()) {
            out.setLastSummarizedMessageIndex(node.get("lastSummarizedMessageIndex").asInt());
        }

        if (node.has("historyUnits") && node.get("historyUnits").isArray()) {
            out.setHistoryUnits(parseUnits(node.get("historyUnits")));
        }
        if (node.has("relationshipsUnits") && node.get("relationshipsUnits").isArray()) {
            out.setRelationshipsUnits(parseUnits(node.get("relationshipsUnits")));
        }

        // If version missing but units exist, treat as v2
        if (out.getVersion() == null) {
            if ((out.getHistoryUnits() != null && !out.getHistoryUnits().isEmpty()) ||
                (out.getRelationshipsUnits() != null && !out.getRelationshipsUnits().isEmpty())) {
                out.setVersion(2);
            }
        }

        // Ensure non-null lists
        if (out.getHistoryUnits() == null) out.setHistoryUnits(new ArrayList<>());
        if (out.getRelationshipsUnits() == null) out.setRelationshipsUnits(new ArrayList<>());

        return out;
    }

    private List<AdventureUnit> parseUnits(JsonNode arrayNode) {
        List<AdventureUnit> out = new ArrayList<>();
        for (JsonNode n : arrayNode) {
            AdventureUnit u = new AdventureUnit();
            if (n.has("id") && n.get("id").isTextual()) u.setId(n.get("id").asText());
            if (n.has("ts") && n.get("ts").canConvertToLong()) u.setTs(n.get("ts").asLong());
            if (n.has("text") && n.get("text").isTextual()) u.setText(n.get("text").asText());
            if (n.has("range") && n.get("range").isObject()) {
                JsonNode r = n.get("range");
                AdventureUnit.Range range = new AdventureUnit.Range();
                if (r.has("startMessageIndex") && r.get("startMessageIndex").canConvertToInt()) range.setStartMessageIndex(r.get("startMessageIndex").asInt());
                if (r.has("endMessageIndex") && r.get("endMessageIndex").canConvertToInt()) range.setEndMessageIndex(r.get("endMessageIndex").asInt());
                u.setRange(range);
            }
            out.add(u);
        }
        return out;
    }
}



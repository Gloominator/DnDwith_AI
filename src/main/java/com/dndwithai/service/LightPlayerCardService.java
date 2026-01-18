package com.dndwithai.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.HashSet;
import java.util.Iterator;
import java.util.Map;
import java.util.Set;

@Service
@Slf4j
@RequiredArgsConstructor
public class LightPlayerCardService {

    private final ObjectMapper objectMapper;

    private static final int DESCRIPTION_MAX = 400;
    
    // Keys to explicitly remove from the light player card (noise for narrative agent)
    private static final Set<String> KEYS_TO_REMOVE = Set.of(
            "hpLog", "currencyLog", "expLog", "chargesLog", "consumablesLog",
            "isUpdated", "lastLocalEditAt", "campaignOnly", "chargesOverview"
    );

    public JsonNode buildLightNode(String fullJson) {
        try {
            JsonNode src = (fullJson == null || fullJson.isBlank())
                    ? objectMapper.createObjectNode()
                    : objectMapper.readTree(fullJson);
            if (src == null || !src.isObject()) {
                src = objectMapper.createObjectNode();
            }

            ObjectNode light = objectMapper.createObjectNode();

            // Start with a shallow copy of known top-level fields to preserve compact context
            // We intentionally do not enumerate all keys; we copy everything and then override specific sections.
            for (Iterator<Map.Entry<String, JsonNode>> it = src.fields(); it.hasNext(); ) {
                Map.Entry<String, JsonNode> e = it.next();
                String key = e.getKey();
                JsonNode value = e.getValue();
                // Skip derived flags (leading underscore) at top-level right away
                if (key != null && key.startsWith("_")) continue;
                // Skip keys that are noise for narrative agent (logs, metadata)
                if (KEYS_TO_REMOVE.contains(key)) continue;
                // Copy as-is (will be cleaned later)
                light.set(key, value == null ? null : value.deepCopy());
            }

            // Skills compression
            try {
                JsonNode skills = src.get("skills");
                if (skills != null && skills.isObject()) {
                    ArrayNode prof = objectMapper.createArrayNode();
                    ArrayNode expertise = objectMapper.createArrayNode();
                    for (Iterator<Map.Entry<String, JsonNode>> it = skills.fields(); it.hasNext(); ) {
                        Map.Entry<String, JsonNode> e = it.next();
                        String skillName = e.getKey();
                        JsonNode meta = e.getValue();
                        if (meta != null && meta.isObject()) {
                            boolean isProf = meta.path("proficient").asBoolean(false);
                            boolean isDouble = meta.path("doubleprof").asBoolean(false);
                            if (isProf) prof.add(skillName);
                            if (isDouble) expertise.add(skillName);
                        }
                    }
                    if (prof.size() > 0 || expertise.size() > 0) {
                        ObjectNode compact = objectMapper.createObjectNode();
                        if (prof.size() > 0) compact.set("prof", prof);
                        if (expertise.size() > 0) compact.set("expertise", expertise);
                        light.set("skills", compact);
                    } else {
                        light.remove("skills");
                    }
                }
            } catch (Exception ignore) {}

            // Loot slimming - minimal: name, description, quantity only
            // No IDs, type, equipped, or effects (narrative agent knows D&D rules)
            try {
                JsonNode loot = src.get("loot");
                if (loot != null && loot.isArray()) {
                    ArrayNode out = objectMapper.createArrayNode();
                    for (JsonNode item : loot) {
                        if (item == null || !item.isObject()) continue;
                        ObjectNode min = objectMapper.createObjectNode();
                        // Name only (no IDs)
                        String name = textOrNull(item.get("name"));
                        if (name != null) min.put("name", name);
                        // Description (truncated)
                        String desc = textOrNull(item.get("description"));
                        if (desc != null) min.put("description", truncate(desc, DESCRIPTION_MAX));
                        // Quantity (useful for "10 arrows")
                        if (item.has("quantity") && item.get("quantity").isNumber()) {
                            min.set("quantity", item.get("quantity"));
                        }
                        // Only add if we have a name
                        if (name != null) out.add(min);
                    }
                    light.set("loot", out);
                }
            } catch (Exception ignore) {}

            // Spells slimming - minimal: name and description only
            // No IDs, type, or effects (narrative agent knows D&D spells)
            try {
                JsonNode spells = src.get("spells");
                if (spells != null && spells.isArray()) {
                    ArrayNode out = objectMapper.createArrayNode();
                    for (JsonNode sp : spells) {
                        if (sp == null || !sp.isObject()) continue;
                        ObjectNode min = objectMapper.createObjectNode();
                        // Name only (no IDs)
                        String name = textOrNull(sp.get("name"));
                        if (name != null) min.put("name", name);
                        // Description (truncated)
                        String desc = textOrNull(sp.get("description"));
                        if (desc != null) min.put("description", truncate(desc, DESCRIPTION_MAX));
                        // Only add if we have a name
                        if (name != null) out.add(min);
                    }
                    light.set("spells", out);
                }
            } catch (Exception ignore) {}

            // Deep-clean: remove keys starting with '_' and null/empty
            prune(light, new HashSet<>());

            return light;
        } catch (Exception e) {
            log.warn("Failed to build light player card: {}", e.toString());
            return objectMapper.createObjectNode();
        }
    }

    private String textOrNull(JsonNode node) {
        return (node != null && node.isTextual()) ? node.asText() : null;
    }

    private String truncate(String s, int max) {
        if (s == null) return null;
        if (s.length() <= max) return s;
        // Avoid breaking surrogate pairs
        int safe = Math.max(0, max - 3);
        return s.substring(0, safe) + "...";
    }

    private void prune(JsonNode node, Set<JsonNode> visited) {
        if (node == null) return;
        if (visited.contains(node)) return;
        visited.add(node);

        if (node.isObject()) {
            ObjectNode obj = (ObjectNode) node;
            Set<String> toRemove = new HashSet<>();
            for (Iterator<Map.Entry<String, JsonNode>> it = obj.fields(); it.hasNext(); ) {
                Map.Entry<String, JsonNode> e = it.next();
                String key = e.getKey();
                JsonNode value = e.getValue();

                // Remove derived flags (keys starting with '_')
                if (key != null && key.startsWith("_")) {
                    toRemove.add(key);
                    continue;
                }

                // Recurse first
                prune(value, visited);

                // Remove null or empty objects/arrays
                if (value == null || value.isNull()) {
                    toRemove.add(key);
                    continue;
                }
                if (value.isObject() && value.size() == 0) {
                    toRemove.add(key);
                    continue;
                }
                if (value.isArray() && value.size() == 0) {
                    toRemove.add(key);
                    continue;
                }
            }
            for (String k : toRemove) {
                obj.remove(k);
            }
        } else if (node.isArray()) {
            ArrayNode arr = (ArrayNode) node;
            // Recurse and drop empty items
            for (int i = arr.size() - 1; i >= 0; i--) {
                JsonNode el = arr.get(i);
                prune(el, visited);
                if (el == null || el.isNull() || (el.isObject() && el.size() == 0) || (el.isArray() && el.size() == 0)) {
                    arr.remove(i);
                }
            }
        }
    }

    public String toMinified(JsonNode node) {
        try {
            return objectMapper.writeValueAsString(node);
        } catch (Exception e) {
            return "{}";
        }
    }

    public String toPretty(JsonNode node) {
        try {
            return objectMapper.writerWithDefaultPrettyPrinter().writeValueAsString(node);
        } catch (Exception e) {
            return "{}";
        }
    }
}



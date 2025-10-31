package com.dndwithai.service;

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
public class ResponseSanitizer {

    private final ObjectMapper objectMapper;

    public String sanitize(String json, String sessionId) {
        try {
            JsonNode root = objectMapper.readTree(json);
            if (!(root instanceof ObjectNode)) return json;
            ObjectNode obj = (ObjectNode) root;

            // message clamp (≤234 words) — increased by 30% for narrative responses
            clampField(obj, new String[]{"message"}, 234, true, sessionId);

            // playerCard clamps
            JsonNode pc = obj.get("playerCard");
            if (pc instanceof ObjectNode) {
                ObjectNode playerCard = (ObjectNode) pc;
                // Logs
                clampLog(playerCard, "hpLog", 5, 140, sessionId);
                clampLog(playerCard, "expLog", 5, 140, sessionId);
                clampLog(playerCard, "currencyLog", 5, 140, sessionId);
                clampLog(playerCard, "chargesLog", 10, 140, sessionId);
                clampLog(playerCard, "consumablesLog", 10, 140, sessionId);

                // Loot / Spells elements
                clampCollectionItems(playerCard, "loot", sessionId);
                clampCollectionItems(playerCard, "spells", sessionId);
                dedupeAndClampArray(playerCard, "spells", 30, sessionId);
                dedupeAndClampArray(playerCard, "loot", 60, sessionId);

                // Normalize enums for loot.type, spells.type, and spells.castType to avoid runaway strings
                normalizeCollections(playerCard, sessionId);
            }

            return objectMapper.writeValueAsString(obj);
        } catch (Exception e) {
            log.debug("Sanitizer: failed to sanitize response: {}", e.toString());
            return json;
        }
    }

    private void dedupeAndClampArray(ObjectNode parent, String field, int maxItems, String sessionId) {
        JsonNode arr = parent.get(field);
        if (!(arr instanceof ArrayNode)) return;
        ArrayNode a = (ArrayNode) arr;
        java.util.LinkedHashMap<String, ObjectNode> seen = new java.util.LinkedHashMap<>();
        for (int i = 0; i < a.size(); i++) {
            JsonNode n = a.get(i);
            if (!(n instanceof ObjectNode)) continue;
            ObjectNode on = (ObjectNode) n;
            String key = buildStableKey(on);
            if (!seen.containsKey(key)) {
                seen.put(key, on);
            }
        }
        ArrayNode rebuilt = objectMapper.createArrayNode();
        int kept = 0;
        for (ObjectNode on : seen.values()) {
            if (kept >= maxItems) break;
            rebuilt.add(on);
            kept++;
        }
        if (a.size() != rebuilt.size()) {
            log.info("[sanitize][{}] {}: clamped+deduped {} -> {} items", sessionId, field, a.size(), rebuilt.size());
        }
        parent.set(field, rebuilt);
    }

    private String buildStableKey(ObjectNode on) {
        String name = safeLower(on.get("name"));
        String type = safeLower(on.get("type"));
        String id = safeLower(on.get("id_suggestion"));
        // Prefer id suggestion; fallback to name+type
        return (id.isEmpty() ? name + "|" + type : id);
    }

    private String safeLower(JsonNode n) {
        return (n != null && n.isTextual()) ? n.asText().trim().toLowerCase() : "";
    }

    private void normalizeCollections(ObjectNode playerCard, String sessionId) {
        // Loot type normalization
        JsonNode lootArr = playerCard.get("loot");
        if (lootArr instanceof ArrayNode) {
            ArrayNode arr = (ArrayNode) lootArr;
            for (int i = 0; i < arr.size(); i++) {
                JsonNode n = arr.get(i);
                if (n instanceof ObjectNode) {
                    ObjectNode on = (ObjectNode) n;
                    normalizeEnum(on, "type", new String[]{
                            "WEAPON","ARMOR","CONSUMABLE","MISC_ITEM","OTHER","SHIELD","ACCESSORY","AMMUNITION"
                    }, "loot["+i+"]", sessionId);
                }
            }
        }
        // Spells normalization
        JsonNode spellsArr = playerCard.get("spells");
        if (spellsArr instanceof ArrayNode) {
            ArrayNode arr = (ArrayNode) spellsArr;
            for (int i = 0; i < arr.size(); i++) {
                JsonNode n = arr.get(i);
                if (n instanceof ObjectNode) {
                    ObjectNode on = (ObjectNode) n;
                    normalizeEnum(on, "type", new String[]{"SPELL","ABILITY"}, "spells["+i+"]", sessionId);
                    normalizeEnum(on, "castType", new String[]{"attack_roll","save_throw","utility"}, "spells["+i+"]", sessionId);
                }
            }
        }
    }

    private void normalizeEnum(ObjectNode node, String field, String[] allowed, String ctx, String sessionId) {
        JsonNode n = node.get(field);
        if (n == null || n.isNull()) return;
        if (n.isTextual()) {
            String raw = sanitizeWhitespace(n.asText());
            String candidate = raw;
            // quick cleanup: take first token-like segment
            if (candidate.contains(" ")) candidate = candidate.split("\\s+")[0];
            if (candidate.contains("|")) candidate = candidate.split("\\|")[0];
            // try to match ignoring case
            String matched = null;
            for (String a : allowed) {
                if (a.equalsIgnoreCase(candidate)) { matched = a; break; }
            }
            if (matched == null) {
                // try contains (to recover from duplicated strings)
                for (String a : allowed) {
                    if (raw.toUpperCase().contains(a)) { matched = a; break; }
                }
            }
            if (matched == null) {
                // If nothing matches: for castType set null; for type keep a safe default
                if ("castType".equals(field)) {
                    node.putNull(field);
                    log.info("[sanitize][{}] {}.{} reset to null from '{}'", sessionId, ctx, field, raw);
                } else {
                    // default to OTHER for loot.type, SPELL for spells.type depending on presence
                    String def = ("type".equals(field) && ctx.startsWith("spells")) ? "SPELL" : "OTHER";
                    node.put(field, def);
                    log.info("[sanitize][{}] {}.{} defaulted to '{}' from '{}'", sessionId, ctx, field, def, raw);
                }
            } else if (!matched.equals(raw)) {
                node.put(field, matched);
                log.info("[sanitize][{}] {}.{} normalized '{}' -> '{}'", sessionId, ctx, field, raw, matched);
            }
        }
    }

    private void clampCollectionItems(ObjectNode parent, String arrayField, String sessionId) {
        JsonNode arr = parent.get(arrayField);
        if (!(arr instanceof ArrayNode)) return;
        ArrayNode a = (ArrayNode) arr;
        for (int i = 0; i < a.size(); i++) {
            JsonNode n = a.get(i);
            if (n instanceof ObjectNode) {
                ObjectNode on = (ObjectNode) n;
                clampString(on, "name", 40, true, true, sessionId, arrayField + ".name");
                clampId(on, "id_suggestion", 80, sessionId, arrayField + ".id_suggestion");
                clampString(on, "description", 200, true, false, sessionId, arrayField + ".description");
                clampString(on, "template", 240, true, false, sessionId, arrayField + ".template");
            }
        }
    }

    private void clampLog(ObjectNode parent, String field, int maxLines, int maxLen, String sessionId) {
        JsonNode node = parent.get(field);
        if (node == null || !node.isTextual()) return;
        String text = sanitizeWhitespace(node.asText());
        if (text.isEmpty()) { parent.put(field, text); return; }
        String[] lines = text.split("\r?\n");
        StringBuilder sb = new StringBuilder();
        int kept = 0;
        for (String line : lines) {
            String trimmed = clampByChars(line, maxLen, false);
            if (sb.length() > 0) sb.append('\n');
            sb.append(trimmed);
            kept++;
            if (kept >= maxLines) break;
        }
        if (!text.equals(sb.toString())) {
            log.info("[sanitize][{}] {}: log clamped {} bytes -> {}", sessionId, field, text.length(), sb.length());
        }
        parent.put(field, sb.toString());
    }

    private void clampField(ObjectNode obj, String[] path, int limit, boolean byWords, String sessionId) {
        ObjectNode current = obj;
        for (int i = 0; i < path.length - 1; i++) {
            JsonNode next = current.get(path[i]);
            if (!(next instanceof ObjectNode)) return;
            current = (ObjectNode) next;
        }
        String leaf = path[path.length - 1];
        JsonNode node = current.get(leaf);
        if (node == null || !node.isTextual()) return;
        String text = sanitizeWhitespace(node.asText());
        String clamped = byWords ? clampByWords(text, limit) : clampByChars(text, limit, true);
        if (!text.equals(clamped)) {
            log.info("[sanitize][{}] {}: clamped {} -> {} ({} limit)", sessionId, String.join(".", path), text.length(), clamped.length(), byWords ? "words" : "chars");
        }
        current.put(leaf, clamped);
    }

    private void clampString(ObjectNode node, String field, int maxChars, boolean singleLine, boolean ellipsis, String sessionId, String path) {
        JsonNode n = node.get(field);
        if (n == null || !n.isTextual()) return;
        String text = sanitizeWhitespace(n.asText());
        if (singleLine) text = text.replace('\n', ' ').replace('\r', ' ');
        text = stripMetaBoilerplate(text);
        String clamped = clampByChars(text, maxChars, ellipsis);
        if (!text.equals(clamped)) {
            log.info("[sanitize][{}] {}: clamped {} -> {} chars", sessionId, path, text.length(), clamped.length());
        }
        node.put(field, clamped);
    }

    private void clampId(ObjectNode node, String field, int maxChars, String sessionId, String path) {
        JsonNode n = node.get(field);
        if (n == null || !n.isTextual()) return;
        String s = n.asText().toLowerCase();
        s = s.replaceAll("[^a-z0-9_-]", "-");
        s = s.replaceAll("[-_]{2,}", "-");
        String clamped = clampByChars(s, maxChars, false);
        if (!s.equals(clamped)) {
            log.info("[sanitize][{}] {}: id clamped {} -> {} chars", sessionId, path, s.length(), clamped.length());
        }
        node.put(field, clamped);
    }

    private String sanitizeWhitespace(String s) {
        if (s == null) return "";
        String x = s.replaceAll("[\u0000-\u001F\u007F]", " ");
        x = x.replaceAll("```[a-zA-Z]*", "");
        x = x.replace("```", "");
        x = x.trim().replaceAll("\s+", " ");
        return x;
    }

    private String clampByWords(String s, int maxWords) {
        String[] words = s.split("\\s+");
        if (words.length <= maxWords) return s;
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < maxWords; i++) {
            if (i > 0) sb.append(' ');
            sb.append(words[i]);
        }
        sb.append('…');
        return sb.toString();
    }

    private String clampByChars(String s, int maxChars, boolean ellipsis) {
        if (s.length() <= maxChars) return s;
        if (ellipsis && maxChars > 1) return s.substring(0, Math.max(0, maxChars - 1)) + '…';
        return s.substring(0, maxChars);
    }

    private String stripMetaBoilerplate(String s) {
        // Remove absurd ALL_CAPS snake segments and long repeated AND_TO_ chains
        String cleaned = s.replaceAll("([A-Z0-9_]{6,}){2,}", "");
        cleaned = cleaned.replaceAll("(AND_TO_[A-Z0-9_]{3,}){3,}", "");
        return cleaned.trim();
    }
}



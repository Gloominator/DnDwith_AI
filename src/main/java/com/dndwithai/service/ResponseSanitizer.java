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

            // message clamp (≤180 words)
            clampField(obj, new String[]{"message"}, 180, true, sessionId);

            // playerCard clamps
            JsonNode pc = obj.get("playerCard");
            if (pc instanceof ObjectNode) {
                ObjectNode playerCard = (ObjectNode) pc;
                // Logs
                clampLog(playerCard, "hpLog", 5, 140, sessionId);
                clampLog(playerCard, "expLog", 5, 140, sessionId);
                clampLog(playerCard, "currencyLog", 5, 140, sessionId);
                clampLog(playerCard, "chargesLog", 10, 140, sessionId);

                // Loot / Spells elements (do not clamp array size; clamp fields inside)
                clampCollectionItems(playerCard, "loot", sessionId);
                clampCollectionItems(playerCard, "spells", sessionId);
            }

            return objectMapper.writeValueAsString(obj);
        } catch (Exception e) {
            log.debug("Sanitizer: failed to sanitize response: {}", e.toString());
            return json;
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



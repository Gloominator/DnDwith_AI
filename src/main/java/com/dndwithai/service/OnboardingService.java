package com.dndwithai.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.ZonedDateTime;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

@Service
@Slf4j
@RequiredArgsConstructor
public class OnboardingService {

    private final ObjectMapper objectMapper;

    private final Map<String, Boolean> onboardingCompletedBySession = new ConcurrentHashMap<>();

    public boolean isOnboardingCompleted(String sessionId) {
        return Boolean.TRUE.equals(onboardingCompletedBySession.get(sessionId));
    }

    public void markOnboardingCompleted(String sessionId) {
        onboardingCompletedBySession.put(sessionId, true);
    }

    // ==== Character persistence by name (file-based for durability) ====

    private Path sessionDir(String sessionId) throws IOException {
        String base = "logs/characters/" + (sessionId == null ? "unknown" : sessionId);
        Path dir = Paths.get(base);
        if (!Files.exists(dir)) Files.createDirectories(dir);
        return dir;
    }

    private static String toSafeFileName(String name) {
        String s = (name == null ? "character" : name.trim());
        if (s.isEmpty()) s = "character";
        s = s.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9_-]", "-");
        return s.length() > 64 ? s.substring(0, 64) : s;
    }

    public record CharacterMeta(String id, String name, String cls, int lvl, String updatedAt) {}

    public List<CharacterMeta> listCharacters(String sessionId) {
        try {
            Path dir = sessionDir(sessionId);
            if (!Files.exists(dir)) return Collections.emptyList();
            List<CharacterMeta> out = new ArrayList<>();
            try (var stream = Files.list(dir)) {
                stream.filter(p -> p.getFileName().toString().endsWith(".json")).forEach(p -> {
                    try {
                        var node = objectMapper.readTree(Files.readString(p));
                        String id = p.getFileName().toString().replaceFirst("\\.json$", "");
                        String name = Optional.ofNullable(node.path("name").asText(null)).orElse(id);
                        String cls = node.path("class").asText("");
                        int lvl = node.path("level").asInt(0);
                        String updatedAt = Files.getLastModifiedTime(p).toString();
                        out.add(new CharacterMeta(id, name, cls, lvl, updatedAt));
                    } catch (Exception ignored) {}
                });
            }
            out.sort(Comparator.comparing((CharacterMeta m) -> m.updatedAt).reversed());
            return out;
        } catch (IOException e) {
            log.warn("Failed to list characters: {}", e.toString());
            return Collections.emptyList();
        }
    }

    public boolean characterExists(String sessionId, String name) {
        try {
            Path dir = sessionDir(sessionId);
            String fn = toSafeFileName(name) + ".json";
            return Files.exists(dir.resolve(fn));
        } catch (IOException e) {
            return false;
        }
    }

    public void saveCharacter(String sessionId, String name, String playerCardJson) throws IOException {
        Path dir = sessionDir(sessionId);
        String id = toSafeFileName(name);
        Path file = dir.resolve(id + ".json");
        // validate JSON structure (at least object)
        objectMapper.readTree(playerCardJson == null ? "{}" : playerCardJson);
        Files.writeString(file, playerCardJson);
        log.info("Saved character '{}' for session {} to {}", name, sessionId, file.toAbsolutePath());
    }
}



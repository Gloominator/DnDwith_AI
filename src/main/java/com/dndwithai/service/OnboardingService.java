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
        Boolean cached = onboardingCompletedBySession.get(sessionId);
        if (Boolean.TRUE.equals(cached)) return true;
        // Lazy-load from disk for durability across restarts
        boolean fromDisk = loadOnboardingCompletedFromDisk(sessionId);
        onboardingCompletedBySession.put(sessionId, fromDisk);
        return fromDisk;
    }

    public void markOnboardingCompleted(String sessionId) {
        onboardingCompletedBySession.put(sessionId, true);
        persistOnboardingCompleted(sessionId, true);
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

    private Path metaFile(String sessionId) throws IOException {
        return sessionDir(sessionId).resolve("_meta.json");
    }

    private boolean loadOnboardingCompletedFromDisk(String sessionId) {
        try {
            // meta.json authoritative if present
            Path meta = metaFile(sessionId);
            if (Files.exists(meta)) {
                var node = objectMapper.readTree(Files.readString(meta));
                return node.path("onboarding").asBoolean(false);
            }
            // Fallback heuristic: any character file implies onboarding completed
            Path dir = sessionDir(sessionId);
            if (!Files.exists(dir)) return false;
            try (var stream = Files.list(dir)) {
                return stream.anyMatch(p -> p.getFileName().toString().endsWith(".json") && !p.getFileName().toString().equals("_meta.json"));
            }
        } catch (IOException e) {
            return false;
        }
    }

    private void persistOnboardingCompleted(String sessionId, boolean completed) {
        try {
            Path meta = metaFile(sessionId);
            String json = objectMapper.writeValueAsString(Map.of(
                    "onboarding", completed,
                    "updatedAt", ZonedDateTime.now().toString()
            ));
            Files.writeString(meta, json);
        } catch (IOException ignored) {}
    }

    public record CharacterMeta(String id, String name, String cls, int lvl, String updatedAt) {}
    public record GlobalCharacterMeta(String sessionId, String id, String name, String cls, int lvl, String updatedAt) {}

    public List<CharacterMeta> listCharacters(String sessionId) {
        try {
            Path dir = sessionDir(sessionId);
            if (!Files.exists(dir)) return Collections.emptyList();
            List<CharacterMeta> out = new ArrayList<>();
            try (var stream = Files.list(dir)) {
                stream.filter(p -> p.getFileName().toString().endsWith(".json")
                        && !p.getFileName().toString().equals("_meta.json")
                        && !p.getFileName().toString().startsWith("_"))
                    .forEach(p -> {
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

    /**
     * List characters across all session folders under logs/characters, sorted by last modified desc.
     */
    public List<GlobalCharacterMeta> listAllCharacters() {
        try {
            Path base = Paths.get("logs/characters");
            if (!Files.exists(base)) return Collections.emptyList();
            List<GlobalCharacterMeta> out = new ArrayList<>();
            try (var sessions = Files.list(base)) {
                sessions.filter(Files::isDirectory).forEach(sessDir -> {
                    String sessionId = sessDir.getFileName().toString();
                    try (var files = Files.list(sessDir)) {
                        files.filter(p -> p.getFileName().toString().endsWith(".json")
                                && !p.getFileName().toString().equals("_meta.json")
                                && !p.getFileName().toString().startsWith("_"))
                            .forEach(p -> {
                            try {
                                var node = objectMapper.readTree(Files.readString(p));
                                String id = p.getFileName().toString().replaceFirst("\\.json$", "");
                                String name = Optional.ofNullable(node.path("name").asText(null)).orElse(id);
                                String cls = node.path("class").asText("");
                                int lvl = node.path("level").asInt(0);
                                String updatedAt = Files.getLastModifiedTime(p).toString();
                                out.add(new GlobalCharacterMeta(sessionId, id, name, cls, lvl, updatedAt));
                            } catch (Exception ignored) {}
                        });
                    } catch (IOException ignored) {}
                });
            }
            out.sort(Comparator.comparing((GlobalCharacterMeta m) -> m.updatedAt).reversed());
            return out;
        } catch (IOException e) {
            log.warn("Failed to list all characters: {}", e.toString());
            return Collections.emptyList();
        }
    }

    public Optional<String> readCharacter(String sessionId, String id) {
        try {
            Path dir = sessionDir(sessionId);
            Path file = dir.resolve((id == null ? "" : id.trim()) + ".json");
            if (!Files.exists(file)) return Optional.empty();
            return Optional.of(Files.readString(file));
        } catch (IOException e) {
            return Optional.empty();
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



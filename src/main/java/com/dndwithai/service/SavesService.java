package com.dndwithai.service;

import com.dndwithai.model.save.SaveData;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.*;

@Service
@Slf4j
@RequiredArgsConstructor
public class SavesService {

    private final ObjectMapper objectMapper;

    // Use a single global directory for all saves. Keep legacy directories readable.
    private Path globalDir() throws IOException {
        Path dir = Paths.get("logs/saves");
        if (!Files.exists(dir)) Files.createDirectories(dir);
        return dir;
    }

    private List<Path> listAllSaveFiles() throws IOException {
        Path root = globalDir();
        List<Path> files = new ArrayList<>();
        if (!Files.exists(root)) return files;
        // Include files in root (new global layout)
        try (var stream = Files.list(root)) {
            stream.filter(p -> Files.isRegularFile(p) && p.getFileName().toString().endsWith(".json"))
                  .forEach(files::add);
        }
        // Include files in legacy per-session subdirectories (one level deep)
        try (var dirs = Files.list(root)) {
            dirs.filter(Files::isDirectory).forEach(sub -> {
                try (var stream = Files.list(sub)) {
                    stream.filter(p -> Files.isRegularFile(p) && p.getFileName().toString().endsWith(".json"))
                          .forEach(files::add);
                } catch (IOException ignored) {}
            });
        }
        return files;
    }

    public List<SaveData> list(String sessionId) {
        try {
            // Aggregate global and legacy saves; dedupe by id keeping most recent lastPlayed
            List<Path> files = listAllSaveFiles();
            Map<String, SaveData> byId = new HashMap<>();
            for (Path p : files) {
                try {
                    String json = Files.readString(p);
                    SaveData data = objectMapper.readValue(json, SaveData.class);
                    if (data == null || data.getId() == null || data.getId().isBlank()) continue;
                    SaveData existing = byId.get(data.getId());
                    if (existing == null || Optional.ofNullable(data.getLastPlayed()).orElse(0L) > Optional.ofNullable(existing.getLastPlayed()).orElse(0L)) {
                        byId.put(data.getId(), data);
                    }
                } catch (Exception ignored) {}
            }
            List<SaveData> out = new ArrayList<>(byId.values());
            out.sort(Comparator.comparingLong(s -> -1L * Optional.ofNullable(s.getLastPlayed()).orElse(0L)));
            return out;
        } catch (IOException e) {
            log.warn("Failed to list saves: {}", e.toString());
            return Collections.emptyList();
        }
    }

    public Optional<SaveData> read(String sessionId, String id) {
        try {
            // Prefer global file first
            Path globalFile = globalDir().resolve(id + ".json");
            if (Files.exists(globalFile)) {
                String json = Files.readString(globalFile);
                return Optional.of(objectMapper.readValue(json, SaveData.class));
            }
            // Fallback: search legacy subdirectories
            for (Path p : listAllSaveFiles()) {
                if (p.getFileName().toString().equals(id + ".json")) {
                    try {
                        String json = Files.readString(p);
                        return Optional.of(objectMapper.readValue(json, SaveData.class));
                    } catch (Exception ignored) {}
                }
            }
            return Optional.empty();
        } catch (IOException e) {
            return Optional.empty();
        }
    }

    public SaveData createOrUpdate(String sessionId, SaveData payload) throws IOException {
        if (payload == null || payload.getId() == null || payload.getId().isBlank()) {
            throw new IllegalArgumentException("id is required");
        }
        Path file = globalDir().resolve(payload.getId() + ".json");
        String json = objectMapper.writeValueAsString(payload);
        Files.writeString(file, json);
        return payload;
    }

    public boolean delete(String sessionId, String id) {
        try {
            boolean deleted = false;
            Path globalFile = globalDir().resolve(id + ".json");
            if (Files.exists(globalFile)) { Files.delete(globalFile); deleted = true; }
            // Also remove any legacy copies to avoid ghosts
            for (Path p : listAllSaveFiles()) {
                if (p.getFileName().toString().equals(id + ".json") && Files.exists(p)) {
                    try { Files.delete(p); deleted = true; } catch (IOException ignored) {}
                }
            }
            return deleted;
        } catch (IOException e) {
            return false;
        }
    }

    public String exportAll(String sessionId) {
        try {
            List<SaveData> list = list(sessionId);
            return objectMapper.writeValueAsString(list);
        } catch (Exception e) {
            return "[]";
        }
    }

    public List<SaveData> importAll(String sessionId, String json) throws IOException {
        List<SaveData> incoming = objectMapper.readValue(json == null ? "[]" : json, new TypeReference<List<SaveData>>(){});
        for (SaveData s : incoming) {
            if (s.getId() == null || s.getId().isBlank()) {
                s.setId(UUID.randomUUID().toString());
            }
            createOrUpdate(sessionId, s);
        }
        return list(sessionId);
    }
}



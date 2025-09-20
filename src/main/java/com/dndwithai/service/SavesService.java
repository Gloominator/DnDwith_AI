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

    private Path baseDir(String sessionId) throws IOException {
        String base = "logs/saves/" + (sessionId == null ? "unknown" : sessionId);
        Path dir = Paths.get(base);
        if (!Files.exists(dir)) Files.createDirectories(dir);
        return dir;
    }

    public List<SaveData> list(String sessionId) {
        try {
            Path dir = baseDir(sessionId);
            if (!Files.exists(dir)) return Collections.emptyList();
            List<SaveData> out = new ArrayList<>();
            try (var stream = Files.list(dir)) {
                stream.filter(p -> p.getFileName().toString().endsWith(".json")).forEach(p -> {
                    try {
                        String json = Files.readString(p);
                        SaveData data = objectMapper.readValue(json, SaveData.class);
                        out.add(data);
                    } catch (Exception ignored) {}
                });
            }
            out.sort(Comparator.comparingLong(s -> -1L * Optional.ofNullable(s.getLastPlayed()).orElse(0L)));
            return out;
        } catch (IOException e) {
            log.warn("Failed to list saves: {}", e.toString());
            return Collections.emptyList();
        }
    }

    public Optional<SaveData> read(String sessionId, String id) {
        try {
            Path file = baseDir(sessionId).resolve(id + ".json");
            if (!Files.exists(file)) return Optional.empty();
            String json = Files.readString(file);
            return Optional.of(objectMapper.readValue(json, SaveData.class));
        } catch (IOException e) {
            return Optional.empty();
        }
    }

    public SaveData createOrUpdate(String sessionId, SaveData payload) throws IOException {
        if (payload == null || payload.getId() == null || payload.getId().isBlank()) {
            throw new IllegalArgumentException("id is required");
        }
        Path file = baseDir(sessionId).resolve(payload.getId() + ".json");
        String json = objectMapper.writeValueAsString(payload);
        Files.writeString(file, json);
        return payload;
    }

    public boolean delete(String sessionId, String id) {
        try {
            Path file = baseDir(sessionId).resolve(id + ".json");
            if (Files.exists(file)) Files.delete(file);
            return true;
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



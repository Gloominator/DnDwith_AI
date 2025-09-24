package com.dndwithai.controller;

import com.dndwithai.model.save.SaveData;
import com.dndwithai.service.SavesService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;
import java.util.Optional;

@RestController
@RequiredArgsConstructor
@Slf4j
public class SavesController {

    private final SavesService savesService;

    @GetMapping("/saves")
    public List<SaveData> list(@RequestParam String sessionId) {
        return savesService.list(sessionId);
    }

    @GetMapping("/saves/read")
    public ResponseEntity<SaveData> read(@RequestParam String sessionId, @RequestParam String id) {
        Optional<SaveData> data = savesService.read(sessionId, id);
        return data.map(ResponseEntity::ok).orElseGet(() -> ResponseEntity.notFound().build());
    }

    @PostMapping("/saves/upsert")
    public ResponseEntity<SaveData> upsert(@RequestParam String sessionId, @RequestBody SaveData payload) {
        try {
            SaveData saved = savesService.createOrUpdate(sessionId, payload);
            return ResponseEntity.ok(saved);
        } catch (Exception e) {
            return ResponseEntity.badRequest().build();
        }
    }

    @DeleteMapping("/saves")
    public ResponseEntity<?> delete(@RequestParam String sessionId, @RequestParam String id) {
        boolean ok = savesService.delete(sessionId, id);
        return ok ? ResponseEntity.ok(Map.of("success", true)) : ResponseEntity.internalServerError().body(Map.of("success", false));
    }

    @GetMapping("/saves/export")
    public ResponseEntity<String> exportAll(@RequestParam String sessionId) {
        return ResponseEntity.ok(savesService.exportAll(sessionId));
    }

    @PostMapping("/saves/import")
    public ResponseEntity<List<SaveData>> importAll(@RequestParam String sessionId, @RequestBody String json) {
        try {
            return ResponseEntity.ok(savesService.importAll(sessionId, json));
        } catch (Exception e) {
            return ResponseEntity.badRequest().body(List.of());
        }
    }
}



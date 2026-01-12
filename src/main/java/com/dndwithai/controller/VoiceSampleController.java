package com.dndwithai.controller;

import com.dndwithai.model.VoiceSample;
import com.dndwithai.repository.VoiceSampleRepository;
import com.dndwithai.service.TextToSpeechService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

@RestController
@RequestMapping("/api/voice-samples")
@RequiredArgsConstructor
@Slf4j
public class VoiceSampleController {

    private final VoiceSampleRepository voiceSampleRepository;

    // Valid voice names from TTS service
    private static final Set<String> VALID_VOICE_NAMES = TextToSpeechService.getAvailableVoices()
            .stream()
            .map(TextToSpeechService.VoiceInfo::name)
            .collect(Collectors.toSet());

    /**
     * List all voices with their sample status.
     * Returns which voices have samples uploaded.
     */
    @GetMapping
    public ResponseEntity<List<VoiceSampleInfo>> listVoiceSamples() {
        log.info("[VoiceSamples] GET /api/voice-samples");
        
        Set<String> voicesWithSamples = voiceSampleRepository.findAllVoiceNames()
                .stream()
                .collect(Collectors.toSet());

        List<VoiceSampleInfo> result = TextToSpeechService.getAvailableVoices()
                .stream()
                .map(v -> new VoiceSampleInfo(
                        v.name(),
                        v.description(),
                        voicesWithSamples.contains(v.name())
                ))
                .toList();

        return ResponseEntity.ok(result);
    }

    /**
     * Get audio sample for a specific voice.
     */
    @GetMapping("/{voiceName}")
    public ResponseEntity<byte[]> getVoiceSample(@PathVariable String voiceName) {
        log.info("[VoiceSamples] GET /api/voice-samples/{}", voiceName);

        return voiceSampleRepository.findById(voiceName)
                .map(sample -> {
                    HttpHeaders headers = new HttpHeaders();
                    headers.setContentType(MediaType.parseMediaType(
                            sample.getContentType() != null ? sample.getContentType() : "audio/wav"
                    ));
                    headers.setContentLength(sample.getAudioData().length);
                    headers.set(HttpHeaders.CONTENT_DISPOSITION, 
                            "inline; filename=\"" + voiceName + ".wav\"");
                    return new ResponseEntity<>(sample.getAudioData(), headers, HttpStatus.OK);
                })
                .orElse(ResponseEntity.notFound().build());
    }

    /**
     * Upload a voice sample for a specific voice.
     */
    @PostMapping("/{voiceName}")
    public ResponseEntity<?> uploadVoiceSample(
            @PathVariable String voiceName,
            @RequestParam("file") MultipartFile file) {
        
        log.info("[VoiceSamples] POST /api/voice-samples/{} - file: {}, size: {}", 
                voiceName, file.getOriginalFilename(), file.getSize());

        // Validate voice name
        if (!VALID_VOICE_NAMES.contains(voiceName)) {
            log.warn("[VoiceSamples] Invalid voice name: {}", voiceName);
            return ResponseEntity.badRequest()
                    .body(Map.of("error", "Invalid voice name: " + voiceName));
        }

        // Validate file
        if (file.isEmpty()) {
            return ResponseEntity.badRequest()
                    .body(Map.of("error", "File is empty"));
        }

        // Validate content type (accept wav)
        String contentType = file.getContentType();
        if (contentType == null || !contentType.contains("audio")) {
            log.warn("[VoiceSamples] Invalid content type: {}", contentType);
            return ResponseEntity.badRequest()
                    .body(Map.of("error", "File must be an audio file (WAV)"));
        }

        try {
            VoiceSample sample = new VoiceSample();
            sample.setVoiceName(voiceName);
            sample.setAudioData(file.getBytes());
            sample.setContentType(contentType);
            sample.setFileSize(file.getSize());
            sample.setUploadedAt(LocalDateTime.now());

            voiceSampleRepository.save(sample);

            log.info("[VoiceSamples] Saved sample for voice: {}, size: {} bytes", voiceName, file.getSize());

            return ResponseEntity.ok(Map.of(
                    "success", true,
                    "voiceName", voiceName,
                    "fileSize", file.getSize()
            ));

        } catch (Exception e) {
            log.error("[VoiceSamples] Failed to save sample for voice: {}", voiceName, e);
            return ResponseEntity.internalServerError()
                    .body(Map.of("error", "Failed to save voice sample: " + e.getMessage()));
        }
    }

    /**
     * Delete a voice sample.
     */
    @DeleteMapping("/{voiceName}")
    public ResponseEntity<?> deleteVoiceSample(@PathVariable String voiceName) {
        log.info("[VoiceSamples] DELETE /api/voice-samples/{}", voiceName);

        if (!voiceSampleRepository.existsByVoiceName(voiceName)) {
            return ResponseEntity.notFound().build();
        }

        voiceSampleRepository.deleteById(voiceName);
        log.info("[VoiceSamples] Deleted sample for voice: {}", voiceName);

        return ResponseEntity.ok(Map.of("success", true, "voiceName", voiceName));
    }

    /**
     * DTO for voice sample info listing.
     */
    public record VoiceSampleInfo(String name, String description, boolean hasSample) {}
}

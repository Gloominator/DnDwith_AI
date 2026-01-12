package com.dndwithai.model;

import jakarta.persistence.*;
import lombok.Data;
import lombok.NoArgsConstructor;
import lombok.AllArgsConstructor;

import java.time.LocalDateTime;

/**
 * Entity storing voice sample audio files for TTS voice preview.
 * Audio is stored as a blob in the database for portability.
 */
@Entity
@Table(name = "voice_samples")
@Data
@NoArgsConstructor
@AllArgsConstructor
public class VoiceSample {

    @Id
    @Column(name = "voice_name", length = 50)
    private String voiceName;

    @Lob
    @Column(name = "audio_data", nullable = false)
    private byte[] audioData;

    @Column(name = "content_type", length = 50)
    private String contentType;

    @Column(name = "file_size")
    private Long fileSize;

    @Column(name = "uploaded_at", nullable = false)
    private LocalDateTime uploadedAt;

    @PrePersist
    protected void onCreate() {
        if (this.uploadedAt == null) {
            this.uploadedAt = LocalDateTime.now();
        }
    }
}

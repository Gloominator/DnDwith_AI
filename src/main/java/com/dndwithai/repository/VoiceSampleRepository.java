package com.dndwithai.repository;

import com.dndwithai.model.VoiceSample;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.stereotype.Repository;

import java.util.List;

@Repository
public interface VoiceSampleRepository extends JpaRepository<VoiceSample, String> {

    /**
     * Get list of voice names that have samples uploaded (without loading audio data).
     */
    @Query("SELECT v.voiceName FROM VoiceSample v")
    List<String> findAllVoiceNames();

    /**
     * Check if a sample exists for a given voice.
     */
    boolean existsByVoiceName(String voiceName);
}

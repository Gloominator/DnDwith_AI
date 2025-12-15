package com.dndwithai.repository;

import com.dndwithai.model.CustomScript;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

@Repository
public interface CustomScriptRepository extends JpaRepository<CustomScript, String> {
    
    /**
     * Find all scripts for a user, ordered by creation date (newest first)
     */
    List<CustomScript> findByUserIdOrderByCreatedAtDesc(Long userId);
    
    /**
     * Find a script by slug for a specific user
     */
    Optional<CustomScript> findBySlugAndUserId(String slug, Long userId);
    
    /**
     * Find a script by ID for a specific user
     */
    Optional<CustomScript> findByIdAndUserId(String id, Long userId);
    
    /**
     * Check if a slug exists for a user
     */
    boolean existsBySlugAndUserId(String slug, Long userId);
    
    /**
     * Delete a script by ID for a specific user
     */
    void deleteByIdAndUserId(String id, Long userId);
    
    /**
     * Count scripts for a user
     */
    long countByUserId(Long userId);
}


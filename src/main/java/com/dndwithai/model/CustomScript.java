package com.dndwithai.model;

import jakarta.persistence.*;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * Custom Script - User-created adventure scripts
 * These scripts function like premade adventures but are created by users
 */
@Entity
@Table(name = "custom_scripts")
@Data
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class CustomScript {
    
    @Id
    @Column(name = "id", nullable = false, length = 36)
    private String id;
    
    @Column(name = "user_id", nullable = false)
    private Long userId;
    
    @Column(name = "slug", nullable = false, length = 100)
    private String slug;
    
    @Column(name = "title", nullable = false, length = 255)
    private String title;
    
    @Column(name = "blurb", length = 500)
    private String blurb;
    
    @Column(name = "synopsis", columnDefinition = "TEXT")
    @Lob
    private String synopsis;
    
    @Column(name = "created_at", nullable = false)
    private Long createdAt;
    
    @Column(name = "updated_at")
    private Long updatedAt;
}


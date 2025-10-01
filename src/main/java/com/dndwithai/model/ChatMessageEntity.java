package com.dndwithai.model;

import jakarta.persistence.*;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

@Entity
@Table(name = "chat_messages")
@Data
@NoArgsConstructor
@AllArgsConstructor
public class ChatMessageEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false)
    private String role; // "user", "assistant", "system"

    @Column(columnDefinition = "TEXT", nullable = false)
    private String content;

    @Column(nullable = false)
    private LocalDateTime timestamp;

    @Column(nullable = false)
    private Integer messageIndex; // порядок в беседе

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "campaign_id", nullable = false)
    private Campaign campaign;

    @PrePersist
    protected void onCreate() {
        if (timestamp == null) {
            timestamp = LocalDateTime.now();
        }
    }

    // Conversion methods
    public ChatMessage toDto() {
        return new ChatMessage(role, content);
    }

    public static ChatMessageEntity fromDto(ChatMessage dto, Campaign campaign, Integer messageIndex) {
        ChatMessageEntity entity = new ChatMessageEntity();
        entity.setRole(dto.getRole());
        entity.setContent(dto.getContent());
        entity.setCampaign(campaign);
        entity.setMessageIndex(messageIndex);
        return entity;
    }
}
package com.dndwithai.repository;

import com.dndwithai.model.Campaign;
import com.dndwithai.model.ChatMessageEntity;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;

@Repository
public interface ChatMessageRepository extends JpaRepository<ChatMessageEntity, Long> {
    
    List<ChatMessageEntity> findByCampaignOrderByMessageIndexAsc(Campaign campaign);
    
    /**
     * Get the most recent N messages for display (ordered descending, caller should reverse).
     * Used to cap chat history at 100 messages for performance.
     */
    List<ChatMessageEntity> findTop100ByCampaignOrderByMessageIndexDesc(Campaign campaign);
    
    void deleteByCampaign(Campaign campaign);
}

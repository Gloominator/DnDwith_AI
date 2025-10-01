package com.dndwithai.repository;

import com.dndwithai.model.Campaign;
import com.dndwithai.model.ChatMessageEntity;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;

@Repository
public interface ChatMessageRepository extends JpaRepository<ChatMessageEntity, Long> {
    
    List<ChatMessageEntity> findByCampaignOrderByMessageIndexAsc(Campaign campaign);
    
    void deleteByCampaign(Campaign campaign);
}

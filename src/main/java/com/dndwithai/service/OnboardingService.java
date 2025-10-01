package com.dndwithai.service;

import com.dndwithai.model.Campaign;
import com.dndwithai.model.User;
import com.dndwithai.model.game.PlayerCard;
import com.dndwithai.repository.CampaignRepository;
import com.dndwithai.repository.PlayerCardRepository;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.*;

@Service
@Slf4j
@RequiredArgsConstructor
public class OnboardingService {

    private final ObjectMapper objectMapper;
    private final PlayerCardRepository playerCardRepository;
    private final CampaignRepository campaignRepository;
    private final CampaignService campaignService;

    public record CharacterMeta(String id, String name, String cls, int lvl, String updatedAt) {}

    // ==== Onboarding tracking - DATABASE ONLY ====

    public boolean isOnboardingCompleted(String sessionId) {
        try {
            Optional<Campaign> campaign = campaignService.getCampaignBySessionId(sessionId);
            return campaign.isPresent() && Boolean.TRUE.equals(campaign.get().getOnboardingCompleted());
        } catch (Exception e) {
            log.warn("Could not check campaign onboarding status for session {}", sessionId, e);
            return false;
        }
    }

    public void markOnboardingCompleted(String sessionId) {
        try {
            campaignService.markOnboardingCompleted(sessionId);
            log.info("Marked onboarding completed for session: {}", sessionId);
        } catch (Exception e) {
            log.error("Failed to mark onboarding completed for session {}", sessionId, e);
        }
    }

    // ==== Character persistence (for new character creation flow - uses database) ====

    @Transactional(readOnly = true)
    public List<CharacterMeta> listCharacters(User user) {
        List<PlayerCard> playerCards = playerCardRepository.findByUserOrderByIdDesc(user);
        List<CharacterMeta> out = new ArrayList<>();
        
        for (PlayerCard pc : playerCards) {
            String id = pc.getId().toString();
            String name = pc.getName() != null ? pc.getName() : "Unknown";
            String cls = pc.getPlayerClass() != null ? pc.getPlayerClass() : "";
            int lvl = pc.getLevel() != null ? pc.getLevel() : 0;
            String updatedAt = java.time.Instant.now().toString();
            out.add(new CharacterMeta(id, name, cls, lvl, updatedAt));
        }
        
        return out;
    }

    @Transactional(readOnly = true)
    public Optional<String> readCharacter(User user, String id) {
        try {
            Long playerCardId = Long.parseLong(id);
            Optional<PlayerCard> pcOpt = playerCardRepository.findById(playerCardId);
            
            if (pcOpt.isEmpty()) {
                return Optional.empty();
            }
            
            PlayerCard pc = pcOpt.get();
            if (!pc.getUser().getId().equals(user.getId())) {
                return Optional.empty();
            }
            
            String json = objectMapper.writeValueAsString(pc);
            return Optional.of(json);
        } catch (Exception e) {
            log.error("Failed to read character", e);
            return Optional.empty();
        }
    }

    @Transactional(readOnly = true)
    public boolean characterExists(User user, String name) {
        return playerCardRepository.existsByUserAndName(user, name);
    }

    @Transactional
    public PlayerCard saveCharacter(User user, String sessionId, String name, String playerCardJson) throws Exception {
        PlayerCard playerCard = objectMapper.readValue(playerCardJson, PlayerCard.class);
        playerCard.setUser(user);
        
        Optional<Campaign> campaignOpt = campaignRepository.findBySessionId(sessionId);
        if (campaignOpt.isPresent() && campaignOpt.get().getUser().getId().equals(user.getId())) {
            playerCard.setCampaign(campaignOpt.get());
        }
        
        PlayerCard saved = playerCardRepository.save(playerCard);
        log.info("Saved character '{}' for user {}", name, user.getUsername());
        return saved;
    }

    @Transactional
    public PlayerCard saveCampaignOnlyCharacter(User user, String sessionId, String playerCardJson) throws Exception {
        PlayerCard playerCard = objectMapper.readValue(playerCardJson, PlayerCard.class);
        playerCard.setUser(user);
        Optional<Campaign> campaignOpt = campaignRepository.findBySessionId(sessionId);
        if (campaignOpt.isPresent() && campaignOpt.get().getUser().getId().equals(user.getId())) {
            playerCard.setCampaign(campaignOpt.get());
        }
        playerCard.setCampaignOnly(Boolean.TRUE);
        PlayerCard saved = playerCardRepository.save(playerCard);
        log.info("Saved campaign-only character for session {} and user {}", sessionId, user.getUsername());
        return saved;
    }

    @Transactional
    public Optional<PlayerCard> updateActivePlayerCardFromJson(User user, String sessionId, String playerCardJson) {
        try {
            Optional<Campaign> campaignOpt = campaignRepository.findBySessionId(sessionId);
            if (campaignOpt.isEmpty()) return Optional.empty();
            Campaign campaign = campaignOpt.get();
            if (!campaign.getUser().getId().equals(user.getId())) return Optional.empty();
            PlayerCard active = campaign.getActivePlayerCard();
            if (active == null) return Optional.empty();

            // Merge incoming JSON into existing entity
            objectMapper.readerForUpdating(active).readValue(playerCardJson);
            if (active.getCampaignOnly() == null) active.setCampaignOnly(Boolean.TRUE);
            PlayerCard saved = playerCardRepository.save(active);
            return Optional.of(saved);
        } catch (Exception e) {
            log.warn("Failed to update active player card from JSON for session {}", sessionId, e);
            return Optional.empty();
        }
    }
}



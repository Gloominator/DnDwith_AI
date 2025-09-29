package com.dndwithai.controller;

import com.dndwithai.model.Campaign;
import com.dndwithai.model.User;
import com.dndwithai.model.dto.CampaignCreateRequest;
import com.dndwithai.model.dto.CampaignResponse;
import com.dndwithai.service.CampaignService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Optional;

@RestController
@RequestMapping("/api/campaigns")
@RequiredArgsConstructor
@Slf4j
public class CampaignController {

    private final CampaignService campaignService;

    @GetMapping
    public ResponseEntity<List<CampaignResponse>> getUserCampaigns(Authentication authentication) {
        User user = (User) authentication.getPrincipal();
        log.info("Getting campaigns for user: {}", user.getUsername());

        List<Campaign> campaigns = campaignService.getUserCampaigns(user);
        List<CampaignResponse> responses = campaigns.stream()
                .map(this::convertToResponse)
                .toList();

        return ResponseEntity.ok(responses);
    }

    @GetMapping("/{id}")
    public ResponseEntity<CampaignResponse> getCampaign(@PathVariable Long id, Authentication authentication) {
        User user = (User) authentication.getPrincipal();
        log.info("Getting campaign {} for user: {}", id, user.getUsername());

        Optional<Campaign> campaignOpt = campaignService.getCampaignById(id);
        if (campaignOpt.isEmpty()) {
            return ResponseEntity.notFound().build();
        }

        Campaign campaign = campaignOpt.get();

        // Check ownership
        if (!campaignService.isCampaignOwnedByUser(id, user)) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN).build();
        }

        return ResponseEntity.ok(convertToResponse(campaign));
    }

    @GetMapping("/by-session/{sessionId}")
    public ResponseEntity<CampaignResponse> getCampaignBySessionId(@PathVariable String sessionId, Authentication authentication) {
        User user = (User) authentication.getPrincipal();
        log.info("Getting campaign by sessionId '{}' for user: {}", sessionId, user.getUsername());

        Optional<Campaign> campaignOpt = campaignService.getCampaignBySessionIdAndUser(sessionId, user);
        if (campaignOpt.isEmpty()) {
            return ResponseEntity.notFound().build();
        }

        return ResponseEntity.ok(convertToResponse(campaignOpt.get()));
    }

    @PostMapping
    public ResponseEntity<CampaignResponse> createCampaign(@Valid @RequestBody CampaignCreateRequest request,
                                                          Authentication authentication) {
        User user = (User) authentication.getPrincipal();
        log.info("Creating campaign '{}' for user: {}", request.getName(), user.getUsername());

        try {
            Campaign campaign = convertToEntity(request);
            Campaign created = campaignService.createCampaign(user, campaign);
            return ResponseEntity.status(HttpStatus.CREATED).body(convertToResponse(created));

        } catch (IllegalArgumentException e) {
            log.warn("Failed to create campaign: {}", e.getMessage());
            return ResponseEntity.badRequest().build();
        }
    }

    @PutMapping("/{id}")
    public ResponseEntity<CampaignResponse> updateCampaign(@PathVariable Long id,
                                                          @Valid @RequestBody CampaignCreateRequest request,
                                                          Authentication authentication) {
        User user = (User) authentication.getPrincipal();
        log.info("Updating campaign {} for user: {}", id, user.getUsername());

        // Check ownership
        if (!campaignService.isCampaignOwnedByUser(id, user)) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN).build();
        }

        try {
            Optional<Campaign> existingOpt = campaignService.getCampaignById(id);
            if (existingOpt.isEmpty()) {
                return ResponseEntity.notFound().build();
            }

            Campaign existing = existingOpt.get();
            updateCampaignFromRequest(existing, request);
            Campaign updated = campaignService.updateCampaign(existing);
            return ResponseEntity.ok(convertToResponse(updated));

        } catch (IllegalArgumentException e) {
            log.warn("Failed to update campaign: {}", e.getMessage());
            return ResponseEntity.badRequest().build();
        }
    }

    @DeleteMapping("/{id}")
    public ResponseEntity<Void> deleteCampaign(@PathVariable Long id, Authentication authentication) {
        User user = (User) authentication.getPrincipal();
        log.info("Deleting campaign {} for user: {}", id, user.getUsername());

        // Check ownership
        if (!campaignService.isCampaignOwnedByUser(id, user)) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN).build();
        }

        try {
            campaignService.deleteCampaign(id);
            return ResponseEntity.noContent().build();

        } catch (Exception e) {
            log.warn("Failed to delete campaign: {}", e.getMessage());
            return ResponseEntity.badRequest().build();
        }
    }

    @GetMapping("/recent")
    public ResponseEntity<List<CampaignResponse>> getRecentCampaigns(@RequestParam(defaultValue = "5") int limit,
                                                                    Authentication authentication) {
        User user = (User) authentication.getPrincipal();
        log.info("Getting {} recent campaigns for user: {}", limit, user.getUsername());

        List<Campaign> campaigns = campaignService.getRecentUserCampaigns(user, limit);
        List<CampaignResponse> responses = campaigns.stream()
                .map(this::convertToResponse)
                .toList();

        return ResponseEntity.ok(responses);
    }

    @PostMapping("/{id}/set-active-player-card")
    public ResponseEntity<CampaignResponse> setActivePlayerCard(@PathVariable Long id,
                                                               @RequestParam Long playerCardId,
                                                               Authentication authentication) {
        User user = (User) authentication.getPrincipal();
        log.info("Setting active player card {} for campaign {} for user: {}", playerCardId, id, user.getUsername());

        try {
            Campaign updated = campaignService.setActivePlayerCard(id, playerCardId, user);
            return ResponseEntity.ok(convertToResponse(updated));

        } catch (IllegalArgumentException e) {
            log.warn("Failed to set active player card: {}", e.getMessage());
            return ResponseEntity.badRequest().build();
        }
    }

    // Conversion methods
    private Campaign convertToEntity(CampaignCreateRequest request) {
        Campaign campaign = new Campaign();
        campaign.setSessionId(request.getSessionId());
        campaign.setName(request.getName());
        campaign.setAdventureSlug(request.getAdventureSlug());
        campaign.setDescription(request.getDescription());
        campaign.setPreferences(request.getPreferences());
        campaign.setSynopsis(request.getSynopsis());
        return campaign;
    }

    private void updateCampaignFromRequest(Campaign campaign, CampaignCreateRequest request) {
        if (request.getName() != null) {
            campaign.setName(request.getName());
        }
        if (request.getAdventureSlug() != null) {
            campaign.setAdventureSlug(request.getAdventureSlug());
        }
        if (request.getDescription() != null) {
            campaign.setDescription(request.getDescription());
        }
        if (request.getPreferences() != null) {
            campaign.setPreferences(request.getPreferences());
        }
        if (request.getSynopsis() != null) {
            campaign.setSynopsis(request.getSynopsis());
        }
    }

    private CampaignResponse convertToResponse(Campaign campaign) {
        CampaignResponse response = new CampaignResponse();
        response.setId(campaign.getId());
        response.setSessionId(campaign.getSessionId());
        response.setName(campaign.getName());
        response.setAdventureSlug(campaign.getAdventureSlug());
        response.setDescription(campaign.getDescription());
        response.setCreatedAt(campaign.getCreatedAt());
        response.setLastPlayed(campaign.getLastPlayed());
        response.setPreferences(campaign.getPreferences());
        response.setSynopsis(campaign.getSynopsis());
        response.setSessionZeroCompleted(campaign.getSessionZeroCompleted());
        response.setOnboardingCompleted(campaign.getOnboardingCompleted());
        response.setAdventureSummary(campaign.getAdventureSummary());

        // Set active player card ID if present
        if (campaign.getActivePlayerCard() != null) {
            response.setActivePlayerCardId(campaign.getActivePlayerCard().getId());
        }

        return response;
    }
}
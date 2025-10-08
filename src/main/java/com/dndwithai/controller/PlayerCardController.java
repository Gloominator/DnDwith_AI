package com.dndwithai.controller;

import com.dndwithai.model.Campaign;
import com.dndwithai.model.User;
import com.dndwithai.model.dto.PlayerCardCreateRequest;
import com.dndwithai.model.dto.PlayerCardResponse;
import com.dndwithai.model.game.PlayerCard;
import com.dndwithai.service.CampaignService;
import com.dndwithai.service.PlayerCardService;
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
@RequestMapping("/api/player-cards")
@RequiredArgsConstructor
@Slf4j
public class PlayerCardController {

    private final PlayerCardService playerCardService;
    private final CampaignService campaignService;

    @GetMapping
    public ResponseEntity<List<PlayerCardResponse>> getUserPlayerCards(Authentication authentication) {
        User user = (User) authentication.getPrincipal();
        log.info("Getting player cards for user: {}", user.getUsername());

        List<PlayerCard> playerCards = playerCardService.getUserPlayerCards(user);
        List<PlayerCardResponse> responses = playerCards.stream()
                .map(this::convertToResponse)
                .toList();

        return ResponseEntity.ok(responses);
    }

    @GetMapping("/{id}")
    public ResponseEntity<PlayerCardResponse> getPlayerCard(@PathVariable Long id, Authentication authentication) {
        User user = (User) authentication.getPrincipal();
        log.info("Getting player card {} for user: {}", id, user.getUsername());

        Optional<PlayerCard> playerCardOpt = playerCardService.getPlayerCardById(id);
        if (playerCardOpt.isEmpty()) {
            return ResponseEntity.notFound().build();
        }

        PlayerCard playerCard = playerCardOpt.get();

        // Проверить, что персонаж принадлежит пользователю
        if (!playerCardService.isPlayerCardOwnedByUser(id, user.getId())) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN).build();
        }

        return ResponseEntity.ok(convertToResponse(playerCard));
    }

    @GetMapping("/by-name/{name}")
    public ResponseEntity<PlayerCardResponse> getPlayerCardByName(@PathVariable String name, Authentication authentication) {
        User user = (User) authentication.getPrincipal();
        log.info("Getting player card '{}' for user: {}", name, user.getUsername());

        Optional<PlayerCard> playerCardOpt = playerCardService.getUserPlayerCardByName(user, name);
        if (playerCardOpt.isEmpty()) {
            return ResponseEntity.notFound().build();
        }

        return ResponseEntity.ok(convertToResponse(playerCardOpt.get()));
    }

    @PostMapping
    public ResponseEntity<PlayerCardResponse> createPlayerCard(@Valid @RequestBody PlayerCardCreateRequest request,
                                                               Authentication authentication) {
        User user = (User) authentication.getPrincipal();
        log.info("Creating player card '{}' for user: {}", request.getName(), user.getUsername());

        try {
            PlayerCard playerCard = convertToEntity(request);
            PlayerCard created = playerCardService.createPlayerCard(user, playerCard);
            return ResponseEntity.status(HttpStatus.CREATED).body(convertToResponse(created));

        } catch (IllegalArgumentException e) {
            log.warn("Failed to create player card: {}", e.getMessage());
            return ResponseEntity.badRequest().build();
        }
    }

    @PutMapping("/{id}")
    public ResponseEntity<PlayerCardResponse> updatePlayerCard(@PathVariable Long id,
                                                               @Valid @RequestBody PlayerCardCreateRequest request,
                                                               Authentication authentication) {
        User user = (User) authentication.getPrincipal();
        log.info("Updating player card {} for user: {}", id, user.getUsername());

        try {
            PlayerCard playerCard = convertToEntity(request);
            PlayerCard updated = playerCardService.updatePlayerCard(user, id, playerCard);
            return ResponseEntity.ok(convertToResponse(updated));

        } catch (IllegalArgumentException e) {
            log.warn("Failed to update player card: {}", e.getMessage());
            return ResponseEntity.badRequest().build();
        }
    }

    @DeleteMapping("/{id}")
    public ResponseEntity<Void> deletePlayerCard(@PathVariable Long id, Authentication authentication) {
        User user = (User) authentication.getPrincipal();
        log.info("Deleting player card {} for user: {}", id, user.getUsername());

        try {
            playerCardService.deletePlayerCard(user, id);
            return ResponseEntity.noContent().build();

        } catch (IllegalArgumentException e) {
            log.warn("Failed to delete player card: {}", e.getMessage());
            return ResponseEntity.badRequest().build();
        }
    }

    @GetMapping("/recent")
    public ResponseEntity<List<PlayerCardResponse>> getRecentPlayerCards(@RequestParam(defaultValue = "5") int limit,
                                                                         Authentication authentication) {
        User user = (User) authentication.getPrincipal();
        log.info("Getting {} recent player cards for user: {}", limit, user.getUsername());

        List<PlayerCard> playerCards = playerCardService.getUserRecentPlayerCards(user, limit);
        List<PlayerCardResponse> responses = playerCards.stream()
                .map(this::convertToResponse)
                .toList();

        return ResponseEntity.ok(responses);
    }

    @GetMapping("/exists/{name}")
    public ResponseEntity<Boolean> checkPlayerCardExists(@PathVariable String name, Authentication authentication) {
        User user = (User) authentication.getPrincipal();
        boolean exists = playerCardService.existsPlayerCardWithName(user, name);
        return ResponseEntity.ok(exists);
    }

    // Конверсия методы
    private PlayerCard convertToEntity(PlayerCardCreateRequest request) {
        PlayerCard playerCard = new PlayerCard();
        playerCard.setName(request.getName());
        playerCard.setRace(request.getRace());
        playerCard.setPlayerClass(request.getPlayerClass());
        playerCard.setBackground(request.getBackground());
        playerCard.setLevel(request.getLevel());
        playerCard.setExp(request.getExp());
        playerCard.setHp(request.getHp());
        playerCard.setHpLog(request.getHpLog());
        playerCard.setAbilities(request.getAbilities());
        playerCard.setCurrency(request.getCurrency());
        playerCard.setCurrencyLog(request.getCurrencyLog());
        playerCard.setChargesLog(request.getChargesLog());
        playerCard.setExpLog(request.getExpLog());
        playerCard.setLoot(request.getLoot());
        playerCard.setSpells(request.getSpells());
        playerCard.setSkills(request.getSkills());
        playerCard.setDefensesManual(request.getDefensesManual());

        // Set campaign if campaignId is provided
        if (request.getCampaignId() != null) {
            Campaign campaign = campaignService.getCampaignById(request.getCampaignId())
                    .orElseThrow(() -> new IllegalArgumentException("Campaign not found: " + request.getCampaignId()));
            playerCard.setCampaign(campaign);
        }

        return playerCard;
    }

    private PlayerCardResponse convertToResponse(PlayerCard playerCard) {
        PlayerCardResponse response = new PlayerCardResponse();
        response.setId(playerCard.getId());
        response.setName(playerCard.getName());
        response.setRace(playerCard.getRace());
        response.setPlayerClass(playerCard.getPlayerClass());
        response.setBackground(playerCard.getBackground());
        response.setLevel(playerCard.getLevel());
        response.setExp(playerCard.getExp());
        response.setHp(playerCard.getHp());
        response.setHpLog(playerCard.getHpLog());
        response.setAbilities(playerCard.getAbilities());
        response.setCurrency(playerCard.getCurrency());
        response.setCurrencyLog(playerCard.getCurrencyLog());
        response.setChargesLog(playerCard.getChargesLog());
        response.setExpLog(playerCard.getExpLog());
        response.setLoot(playerCard.getLoot());
        // Build spells array: prefer flattening from spellSlots if present; fallback to legacy JSON spells
        List<com.dndwithai.model.game.SpellSlot> slots = playerCard.getSpellSlots();
        if (slots != null && !slots.isEmpty()) {
            List<com.dndwithai.model.game.Spell> flat = slots.stream().map(slot -> {
                com.dndwithai.model.game.Item it = slot.getItem();
                com.dndwithai.model.game.Spell s = new com.dndwithai.model.game.Spell();
                s.setId_suggestion(it != null ? it.getItemIdSuggestion() : null);
                s.setName(it != null ? it.getName() : null);
                s.setType(it != null ? it.getType() : null);
                s.setDescription(it != null ? it.getDescription() : null);
                s.setTemplate(it != null ? it.getTemplate() : null);
                try {
                    java.util.Map<String, Object> props = it != null ? it.getProperties() : null;
                    if (props != null) {
                        Object lvl = props.get("level");
                        if (lvl instanceof Number) s.setLevel(((Number) lvl).intValue());
                        Object pas = props.get("isPassive");
                        if (pas instanceof Boolean) s.setIsPassive((Boolean) pas);
                        Object ctype = props.get("castType");
                        if (ctype instanceof String) s.setCastType((String) ctype);
                        Object eff = props.get("effects");
                        if (eff instanceof java.util.List<?>) {
                            @SuppressWarnings("unchecked")
                            java.util.List<com.dndwithai.model.game.Effect> list = (java.util.List<com.dndwithai.model.game.Effect>) eff;
                            s.setEffects(list);
                        }
                    }
                } catch (Exception ignore) {}
                s.setArmorAsMainEquipped(Boolean.TRUE.equals(slot.getArmorAsMainEquipped()));
                s.setArmorAsMainEquippedAt(null);
                return s;
            }).toList();
            response.setSpells(flat);
        } else {
            response.setSpells(playerCard.getSpells());
        }
        response.setSkills(playerCard.getSkills());
        response.setDefensesManual(playerCard.getDefensesManual());
        response.setIsUpdated(playerCard.getIsUpdated());
        return response;
    }
}
package com.dndwithai.service;

import com.dndwithai.model.User;
import com.dndwithai.model.game.Item;
import com.dndwithai.model.game.PlayerCard;
import com.dndwithai.model.game.SpellSlot;
import com.dndwithai.repository.ItemRepository;
import com.dndwithai.repository.SpellSlotRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Optional;

@Service
@RequiredArgsConstructor
@Slf4j
public class SpellSlotServiceImpl implements SpellSlotService {

    private final SpellSlotRepository spellSlotRepository;
    private final PlayerCardService playerCardService;
    private final ItemRepository itemRepository;
    private final ItemService itemService;

    @Override
    @Transactional(readOnly = true)
    public List<SpellSlot> getSpellsByPlayerCardId(Long playerCardId) {
        return spellSlotRepository.findByPlayerCardId(playerCardId);
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<SpellSlot> getById(Long id) {
        return spellSlotRepository.findById(id);
    }

    @Override
    public SpellSlot addSpellToPlayer(Long playerCardId, Long itemId, Boolean armorAsMainEquipped, Boolean defensesEquipped, Boolean prepared, Boolean favorite) {
        log.info("Adding spell item {} to player {}", itemId, playerCardId);

        PlayerCard playerCard = playerCardService.getPlayerCardById(playerCardId)
                .orElseThrow(() -> new IllegalArgumentException("Player card not found: " + playerCardId));

        Item item = itemRepository.findById(itemId)
                .orElseThrow(() -> new IllegalArgumentException("Item not found: " + itemId));

        // Optional: Validate type is SPELL or ABILITY
        String type = String.valueOf(item.getType());
        if (!("SPELL".equalsIgnoreCase(type) || "ABILITY".equalsIgnoreCase(type))) {
            throw new IllegalArgumentException("Item type must be SPELL or ABILITY for SpellSlot");
        }

        SpellSlot slot = new SpellSlot();
        slot.setPlayerCard(playerCard);
        slot.setItem(item);
        slot.setArmorAsMainEquipped(armorAsMainEquipped != null ? armorAsMainEquipped : true);
        slot.setDefensesEquipped(defensesEquipped != null ? defensesEquipped : true);
        slot.setPrepared(prepared);
        slot.setFavorite(favorite != null ? favorite : false);

        return spellSlotRepository.save(slot);
    }

    @Override
    public SpellSlot updateSlot(Long slotId, Boolean armorAsMainEquipped, Boolean defensesEquipped, Boolean prepared, Boolean favorite) {
        log.info("Updating spell slot: {}", slotId);

        SpellSlot slot = spellSlotRepository.findById(slotId)
                .orElseThrow(() -> new IllegalArgumentException("Spell slot not found: " + slotId));

        if (armorAsMainEquipped != null) slot.setArmorAsMainEquipped(armorAsMainEquipped);
        if (defensesEquipped != null) slot.setDefensesEquipped(defensesEquipped);
        if (prepared != null) slot.setPrepared(prepared);
        if (favorite != null) slot.setFavorite(favorite);

        return spellSlotRepository.save(slot);
    }

    @Override
    public void removeSlot(Long slotId) {
        log.info("Removing spell slot: {}", slotId);

        if (!spellSlotRepository.existsById(slotId)) {
            throw new IllegalArgumentException("Spell slot not found: " + slotId);
        }

        spellSlotRepository.deleteById(slotId);
    }

    @Override
    @Transactional(readOnly = true)
    public boolean isSlotOwnedByPlayer(Long slotId, Long playerCardId) {
        return spellSlotRepository.findById(slotId)
                .map(slot -> slot.getPlayerCard().getId().equals(playerCardId))
                .orElse(false);
    }

    @Override
    @Transactional(readOnly = true)
    public boolean hasUserAccessToSlot(Long slotId, User user) {
        return spellSlotRepository.findById(slotId)
                .map(slot -> slot.getPlayerCard().getUser().getId().equals(user.getId()))
                .orElse(false);
    }

    @Override
    @Transactional
    public int migrateJsonSpellsToSlots(Long playerCardId, boolean clearJsonAfter) {
        PlayerCard playerCard = playerCardService.getPlayerCardById(playerCardId)
                .orElseThrow(() -> new IllegalArgumentException("Player card not found: " + playerCardId));

        List<com.dndwithai.model.game.Spell> legacy = playerCard.getSpells();
        if (legacy == null || legacy.isEmpty()) return 0;

        int migrated = 0;
        for (com.dndwithai.model.game.Spell sp : legacy) {
            if (sp == null) continue;
            String sugg = sp.getId_suggestion();
            String name = sp.getName();
            String type = sp.getType() != null ? sp.getType() : "SPELL";

            // Build CustomItem carrying spell fields in properties
            com.dndwithai.model.game.CustomItem ci = new com.dndwithai.model.game.CustomItem();
            ci.setPlayerCard(playerCard);
            ci.setItemIdSuggestion(sugg != null && !sugg.isBlank() ? sugg : (name != null ? name.toLowerCase().replaceAll("[^a-z0-9_-]", "_") : ("spell_"+System.currentTimeMillis())));
            ci.setName(name != null ? name : "Spell");
            ci.setType(type);
            ci.setDescription(sp.getDescription());
            ci.setTemplate(sp.getTemplate());

            java.util.Map<String, Object> props = new java.util.HashMap<>();
            if (sp.getLevel() != null) props.put("level", sp.getLevel());
            if (sp.getIsPassive() != null) props.put("isPassive", sp.getIsPassive());
            if (sp.getCastType() != null) props.put("castType", sp.getCastType());
            if (sp.getEffects() != null) props.put("effects", sp.getEffects());
            if (sp.getTags() != null) props.put("tags", sp.getTags());
            ci.setProperties(props);

            com.dndwithai.model.game.CustomItem saved = itemService.createCustomItem(ci);

            // Create SpellSlot
            SpellSlot slot = new SpellSlot();
            slot.setPlayerCard(playerCard);
            slot.setItem(saved);
            slot.setArmorAsMainEquipped(Boolean.TRUE.equals(sp.getArmorAsMainEquipped()));
            slot.setDefensesEquipped(true);
            spellSlotRepository.save(slot);
            migrated++;
        }

        if (clearJsonAfter) {
            playerCard.setSpells(java.util.Collections.emptyList());
        }

        return migrated;
    }
}



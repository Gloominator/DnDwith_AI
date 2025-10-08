package com.dndwithai.service;

import com.dndwithai.model.User;
import com.dndwithai.model.game.SpellSlot;

import java.util.List;
import java.util.Optional;

public interface SpellSlotService {

    List<SpellSlot> getSpellsByPlayerCardId(Long playerCardId);

    Optional<SpellSlot> getById(Long id);

    SpellSlot addSpellToPlayer(Long playerCardId, Long itemId, Boolean armorAsMainEquipped, Boolean defensesEquipped, Boolean prepared, Boolean favorite);

    SpellSlot updateSlot(Long slotId, Boolean armorAsMainEquipped, Boolean defensesEquipped, Boolean prepared, Boolean favorite);

    void removeSlot(Long slotId);

    boolean isSlotOwnedByPlayer(Long slotId, Long playerCardId);

    boolean hasUserAccessToSlot(Long slotId, User user);

    /**
     * Migrate legacy JSON spells on PlayerCard into SpellSlot + CustomItem entries.
     * Returns number of migrated spells.
     */
    int migrateJsonSpellsToSlots(Long playerCardId, boolean clearJsonAfter);
}



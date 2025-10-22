package com.dndwithai.repository;

import com.dndwithai.model.game.SpellSlot;
import com.dndwithai.model.game.PlayerCard;
import com.dndwithai.model.game.Item;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.List;

@Repository
public interface SpellSlotRepository extends JpaRepository<SpellSlot, Long> {

    List<SpellSlot> findByPlayerCard(PlayerCard playerCard);

    List<SpellSlot> findByPlayerCardId(Long playerCardId);

    void deleteByPlayerCard(PlayerCard playerCard);

    @Query("SELECT s FROM SpellSlot s WHERE s.item = :item")
    List<SpellSlot> findByItem(@Param("item") Item item);

    @Query("SELECT s FROM SpellSlot s WHERE s.item.id = :itemId")
    List<SpellSlot> findByItemId(@Param("itemId") Long itemId);
}



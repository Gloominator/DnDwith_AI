package com.dndwithai.model.game;

import com.fasterxml.jackson.annotation.JsonProperty;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;

@Data
@NoArgsConstructor
public class PlayerCard {
    private HP hp;
    private String hpLog;
    private Integer currency;
    private String currencyLog;
    private String chargesLog;
    private String name;
    private String race;
    
    @JsonProperty("class")  // 'class' is a Java keyword, so we need this annotation
    private String playerClass;
    
    private String background;
    private Integer level;
    private Integer exp;
    private String expLog;
    private Object loot; // Can be List<InventoryItem> or String "SAME"
    private Object spells; // Can be List<Spell> or String "SAME"
    private Abilities abilities;
    private Object skills; // Can be Skills or String "SAME"
    private String notes;
    private Boolean isUpdated;
}
package com.dndwithai.model.game;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@NoArgsConstructor
@JsonIgnoreProperties(ignoreUnknown = true)
public class InventoryItem {
    private String item_id_suggestion;
    private String name;
    private String type;
    private String description;
    private Integer quantity;
    private String template;
    private ItemProperties properties;
    private Boolean equipped;
    private Long equippedAt;
}
package com.dndwithai.model.game;

import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.Map;

@Data
@NoArgsConstructor
public class Effect {
    private String id;
    private String name;
    private String type;
    private Map<String, Object> properties;
    private Boolean isSystemEffect;
    private Integer order;
}
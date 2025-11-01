package com.dndwithai.model.game;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonSetter;
import com.fasterxml.jackson.annotation.Nulls;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.Map;

@Data
@NoArgsConstructor
@JsonIgnoreProperties(ignoreUnknown = true)
public class Effect {
    private String id;
    private String name;
    private String type;
    private Map<String, Object> properties;
    private Boolean isSystemEffect;
    private Integer order;

    // Default to empty string; coerce nulls to empty during deserialization
    @JsonSetter(nulls = Nulls.AS_EMPTY)
    private String description = "";
}
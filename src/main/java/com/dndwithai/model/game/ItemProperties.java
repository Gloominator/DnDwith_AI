package com.dndwithai.model.game;

import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;

@Data
@NoArgsConstructor
public class ItemProperties {
    private List<Effect> effects;
}
package com.dndwithai.model.game;

import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;

@Data
@NoArgsConstructor
public class ItemProperties {
    private List<Effect> effects;
    /**
     * Optional explicit tags for this item. These are author-provided and stored in JSON.
     * Runtime may add inferred tags on the frontend, but explicit tags should be persisted here.
     */
    private List<String> tags;
}
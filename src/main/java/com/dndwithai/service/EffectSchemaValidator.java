package com.dndwithai.service;

import com.dndwithai.model.effects.EffectDefinition;
import com.dndwithai.model.effects.EffectField;
import com.dndwithai.model.effects.EffectType;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

@Service
@RequiredArgsConstructor
@Slf4j
public class EffectSchemaValidator {

    private final EffectDefinitionsService effectDefinitionsService;
    private final ObjectMapper objectMapper;

    /**
     * Validates a playerCardDelta JSON node (LootUpsert / SpellsUpsert).
     * Returns a list of error messages. If list is empty, validation passed.
     */
    public List<String> validateDelta(JsonNode deltaNode) {
        List<String> errors = new ArrayList<>();
        if (deltaNode == null || deltaNode.isNull()) return errors;

        if (deltaNode.has("lootUpsert")) {
            validateUpsertArray(deltaNode.get("lootUpsert"), "lootUpsert", errors);
        }
        if (deltaNode.has("spellsUpsert")) {
            validateUpsertArray(deltaNode.get("spellsUpsert"), "spellsUpsert", errors);
        }
        return errors;
    }

    private void validateUpsertArray(JsonNode arrayNode, String arrayName, List<String> errors) {
        if (!arrayNode.isArray()) return;
        for (JsonNode item : arrayNode) {
            String itemId = item.has("item_id_suggestion") ? item.get("item_id_suggestion").asText() :
                           item.has("id_suggestion") ? item.get("id_suggestion").asText() : "unknown_id";
            
            // Check properties.effects
            if (item.has("properties") && item.get("properties").has("effects")) {
                validateEffects(item.get("properties").get("effects"), itemId, errors);
            }
            // Also check top-level effects (spells sometimes have them there)
            if (item.has("effects")) {
                validateEffects(item.get("effects"), itemId, errors);
            }
        }
    }

    private void validateEffects(JsonNode effectsNode, String itemId, List<String> errors) {
        if (!effectsNode.isArray()) return;

        Map<EffectType, EffectDefinition> defs = effectDefinitionsService.getAllDefinitions();

        for (JsonNode effect : effectsNode) {
            if (!effect.has("type")) {
                errors.add("Item '" + itemId + "': Effect missing 'type' field.");
                continue;
            }
            String typeStr = effect.get("type").asText();
            EffectType type;
            try {
                type = EffectType.valueOf(typeStr);
            } catch (IllegalArgumentException e) {
                // If we can't parse the type, that's a schema error too, but let's focus on fields
                errors.add("Item '" + itemId + "': Unknown effect type '" + typeStr + "'.");
                continue;
            }

            EffectDefinition def = defs.get(type);
            if (def == null) continue; // Should match if enum parsed, but safety check

            JsonNode props = effect.has("properties") ? effect.get("properties") : objectMapper.createObjectNode();

            for (EffectField field : def.getFields()) {
                if (field.isRequired()) {
                    String key = field.getKey();
                    // If required field is missing or empty string/null
                    if (!props.has(key) || props.get(key).isNull() || 
                       (field.getType().name().equals("TEXT") && props.get(key).asText().trim().isEmpty())) {
                        
                        errors.add("Item '" + itemId + "' (Effect " + typeStr + "): Missing required field '" + key + "'.");
                        
                        // Heuristic check for common legacy/hallucination errors
                        if (type == EffectType.DAMAGE && key.equals("dice")) {
                            if (props.has("diceCount")) {
                                errors.add("Item '" + itemId + "' (Effect DAMAGE): Found 'diceCount' instead of 'dice'. Please use 'dice' (string).");
                            }
                        }
                        if (type == EffectType.ATTACK_STAT && key.equals("attackStat")) {
                             if (props.has("stat")) {
                                errors.add("Item '" + itemId + "' (Effect ATTACK_STAT): Found 'stat' instead of 'attackStat'. Please use 'attackStat'.");
                            }
                        }
                    }
                }
            }
        }
    }
}


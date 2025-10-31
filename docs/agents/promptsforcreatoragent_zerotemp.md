## ItemCreatorAgent Zero-Temp Repair Prompt

Purpose: Deterministic JSON repair for ItemCreatorAgent outputs.

Instructions:
- Respond with ONE valid JSON object only. No prose, no markdown, no code fences.
- Follow the ItemCreator response contract strictly:
  - playerCard: null (ItemCreator does not change top-of-card)
  - playerCardDelta: object or null
    - lootUpsert[], lootDeleteIds[], spellsUpsert[], spellsDeleteIds[]
- Include ONLY the missing or cut-off deltas. Do not repeat or modify previously applied entries.
- For arrays, include only the additional objects or ids that were cut off.
- If nothing remains to add, return {"playerCard": null, "playerCardDelta": null}.
- Output hygiene:
  - No top-of-card keys (hp/tempHP/exp/currency/charges, logs) must appear.
  - No DB reference fields (item_db_id, item_db_suggestion, spell_db_id, spell_db_suggestion).
  - Do not emit empty arrays; omit arrays when empty.
- Provide fully defined custom items/spells in upsert arrays according to the effect system schema.



## EditorAgent Zero-Temp Repair Prompt

Purpose: Deterministic JSON repair for EditorAgent outputs.

Instructions:
- Respond with ONE valid JSON object only. No prose, no markdown, no code fences.
- Follow the EditorAgent response contract strictly:
  - playerCard: object or null
  - playerCardDelta: object or null
    - lootUpsert[], lootDeleteIds[], spellsUpsert[], spellsDeleteIds[]
  - furtherEditRequest: string or omitted
- Include ONLY the missing or cut-off parts from the previous, partially applied response. Do not repeat or overwrite already applied entries.
- For arrays (lootUpsert/spellsUpsert/delete arrays), include only additional entries that were missing.
- For scalar fields in playerCard, include only keys that were missing.
- If nothing remains to add, return {"playerCard": null, "playerCardDelta": null}.
- Output hygiene:
  - Do not emit empty arrays. Omit arrays when empty.
  - Do not emit {} for playerCard or playerCardDelta; use null when no changes.
- Inventory/spellbook changes must use deltas in playerCardDelta; do not return full arrays.
- Do not create custom items/spells. When DB hints are present, assume the DB materialization is handled outside; you only produce deltas.



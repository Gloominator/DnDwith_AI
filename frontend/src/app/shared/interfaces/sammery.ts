export interface AdventureUnitRange { startMessageIndex: number; endMessageIndex: number; }

export interface AdventureUnit { id: string; ts: number; text: string; range?: AdventureUnitRange }

export interface AdventureSummary {
  adventureHistory: string;
  keyRelationships: string;
  version?: number;
  lastSummarizedMessageIndex?: number;
  historyUnits?: AdventureUnit[];
  relationshipsUnits?: AdventureUnit[];
}

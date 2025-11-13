import { Component, inject, OnInit } from '@angular/core';
import { CommonModule } from '@angular/common';
import { DynamicDialogRef, DynamicDialogConfig } from 'primeng/dynamicdialog';
import { Spell } from '../../../shared/interfaces/spell.interface';
import { PlayerCardStateService } from '../../../services/player-card-state.service';
import { EffectEditorComponent } from '../../effect-editor/effect-editor.component';
import { ItemWithEffects, Effect } from '../../../shared/interfaces/effects.interface';
import { effectiveSpellTags } from '../../../shared/utils/tags.util';

@Component({
  selector: 'app-spell-editor',
  standalone: true,
  imports: [CommonModule, EffectEditorComponent],
  template: `
    <app-effect-editor 
      [item]="spell"
      [isSpell]="true"
      (itemChanged)="onSpellChanged($event)"
      (save)="save()"
      (cancel)="close()"
      (delete)="delete()">
    </app-effect-editor>
  `,
  styles: [`
    :host {
      display: block;
      width: 100%;
      height: 100%;
    }
  `]
})
export class SpellEditorComponent implements OnInit {
  spell: Spell;
  isNew: boolean = false;

  private playerCardStateService = inject(PlayerCardStateService);
  public dialogRef = inject(DynamicDialogRef);
  public config = inject(DynamicDialogConfig);

  ngOnInit(): void {
    this.spell = this.config.data.spell;
    this.isNew = this.config.data.isNew || false;
  }

  onSpellChanged(newSpell: ItemWithEffects | Spell): void {
    this.spell = newSpell as Spell;
  }

  save(): void {
    if (!this.spell) return;
    
    // Merge explicit + inferred tags for persistence
    const explicit: string[] = Array.isArray((this.spell as any)?.tags) ? ((this.spell as any).tags as string[]) : [];
    const inferred: string[] = effectiveSpellTags(this.spell as any);
    const mergedTags = Array.from(new Set([...(explicit || []), ...(inferred || [])]));
    const withTags = { ...this.spell, tags: mergedTags, properties: { ...(this.spell as any)?.properties, tags: mergedTags } } as any;
    // If derived, mark as userEdited to prevent DB upgrade overriding local edits
    const gb = (withTags as any)?.grantedBy;
    const patched = (gb && gb.isDerived) ? ({ ...withTags, grantedBy: { ...gb, userEdited: true } } as any) : withTags;

    if (this.isNew) {
      // For new spells, don't add to state here - let the parent component handle it
      console.log('[SpellEditor] Saving new spell -> return to parent', { id: patched.id_suggestion });
      this.dialogRef.close({ wasSaved: true, isNew: true, spell: patched });
    } else {
      // For existing spells, update the state as before
      const currentCard = this.playerCardStateService.playerCard$();
      if (!currentCard) return;

      if (Array.isArray(currentCard.spells)) {
        const updatedSpells = currentCard.spells.map(spell =>
          spell.id_suggestion === patched.id_suggestion ? patched : spell
        );
        const updatedPlayerCard = { ...currentCard, spells: updatedSpells };
        // Hint immediate backend save like item editor does
        try { (this.playerCardStateService as any)._immediateSaveHint = 'manual'; } catch {}
        this.playerCardStateService.updatePlayerCard(updatedPlayerCard);
      }

      console.log('[SpellEditor] Saved existing spell', { id: patched.id_suggestion });
      this.dialogRef.close({ wasSaved: true, isNew: false, spell: patched });
    }
  }

  close(): void {
    this.dialogRef.close();
  }

  delete(): void {
    if (!this.spell) { this.dialogRef.close({ deleted: true }); return; }
    const currentCard = this.playerCardStateService.playerCard$();
    if (!currentCard) { this.dialogRef.close({ deleted: true }); return; }
    const updated = Array.isArray(currentCard.spells) ? currentCard.spells.filter(s => s.id_suggestion !== this.spell.id_suggestion) : [];

    // Clear suppression keys that originated from this parent spell's ADD_CHILD_ENTITY effects
    const effects = Array.isArray((this.spell as any)?.effects)
      ? (this.spell as any).effects
      : (Array.isArray((this.spell as any)?.properties?.effects) ? (this.spell as any).properties.effects : []);
    const nextCard = (this.playerCardStateService as any).clearSuppressionsForParent
      ? (this.playerCardStateService as any).clearSuppressionsForParent({ ...currentCard, spells: updated }, { properties: { effects } })
      : ({ ...currentCard, spells: updated } as any);

    this.playerCardStateService.updatePlayerCard(nextCard as any);
    this.dialogRef.close({ deleted: true });
  }
}

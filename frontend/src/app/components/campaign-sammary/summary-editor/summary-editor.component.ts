import { Component, inject, OnInit, signal, WritableSignal } from '@angular/core';
import { CommonModule } from '@angular/common';
import { FormBuilder, FormGroup, FormArray, ReactiveFormsModule, Validators } from '@angular/forms';
import { DynamicDialogRef, DynamicDialogConfig } from 'primeng/dynamicdialog';
import { ButtonModule } from 'primeng/button';
import { TabViewModule } from 'primeng/tabview';
import { AdventureSummary, AdventureUnit } from '../../../shared/interfaces/sammery';
import { PlayerCardStateService } from '../../../services/player-card-state.service';
import { SavedGamesService } from '../../../services/saved-games.service';
import { InputTextarea } from 'primeng/inputtextarea';
import { MessageService } from 'primeng/api';
import { ToastModule } from 'primeng/toast';

@Component({
  selector: 'app-summary-editor',
  standalone: true,
  imports: [
    CommonModule, ReactiveFormsModule, ButtonModule,
    InputTextarea, TabViewModule, ToastModule
  ],
  providers: [MessageService],
  templateUrl: './summary-editor.component.html',
  styleUrls: ['./summary-editor.component.scss']
})
export class SummaryEditorComponent implements OnInit {
  summaryForm: FormGroup;
  initialData: AdventureSummary;
  initialStoryNotes: string = '';
  readonly STORY_NOTES_MAX = 2000;
  
  // Campaign ID for API calls
  campaignId: string | null = null;
  
  // Loading state for save operation
  isSaving: WritableSignal<boolean> = signal(false);
  saveError: WritableSignal<string | null> = signal(null);

  private fb = inject(FormBuilder);
  public dialogRef = inject(DynamicDialogRef);
  public config = inject(DynamicDialogConfig);
  private playerCardStateService = inject(PlayerCardStateService);
  private savedGamesService = inject(SavedGamesService);
  private messageService = inject(MessageService);

  // Track which chunks have content (for display purposes)
  historyChunks: AdventureUnit[] = [];
  relationshipsChunks: AdventureUnit[] = [];

  ngOnInit(): void {
    this.initialData = this.config.data.summary;
    this.initialStoryNotes = this.config.data.storyNotes || '';
    this.campaignId = this.config.data.campaignId || null;
    
    // Extract non-empty chunks
    this.historyChunks = (this.initialData?.historyUnits || []).filter(u => u && u.text && u.text.trim().length > 0);
    this.relationshipsChunks = (this.initialData?.relationshipsUnits || []).filter(u => u && u.text && u.text.trim().length > 0);
    
    this.buildForm();
  }

  private buildForm(): void {
    // Create form arrays for each chunk
    const historyControls = this.historyChunks.map(chunk => 
      this.fb.control(chunk.text || '', Validators.required)
    );
    const relationshipsControls = this.relationshipsChunks.map(chunk => 
      this.fb.control(chunk.text || '', Validators.required)
    );

    this.summaryForm = this.fb.group({
      historyUnits: this.fb.array(historyControls),
      relationshipsUnits: this.fb.array(relationshipsControls),
      storyNotes: [this.initialStoryNotes, Validators.maxLength(this.STORY_NOTES_MAX)],
    });
  }

  get historyUnitsArray(): FormArray {
    return this.summaryForm.get('historyUnits') as FormArray;
  }

  get relationshipsUnitsArray(): FormArray {
    return this.summaryForm.get('relationshipsUnits') as FormArray;
  }

  get storyNotesLength(): number {
    return (this.summaryForm.get('storyNotes')?.value || '').length;
  }

  save(): void {
    if (this.summaryForm.invalid) {
      return;
    }
    
    this.saveError.set(null);
    
    // If we have a campaign ID, use the new API endpoint
    if (this.campaignId) {
      this.isSaving.set(true);
      
      // Build updated units with edited text
      const editedHistoryUnits: AdventureUnit[] = this.historyChunks.map((chunk, index) => ({
        ...chunk,
        text: this.getControlValue(this.historyUnitsArray, index)
      }));
      
      const editedRelationshipsUnits: AdventureUnit[] = this.relationshipsChunks.map((chunk, index) => ({
        ...chunk,
        text: this.getControlValue(this.relationshipsUnitsArray, index)
      }));
      
      this.savedGamesService.updateSummaryUnits(
        this.campaignId,
        editedHistoryUnits,
        editedRelationshipsUnits
      ).subscribe({
        next: (updatedSummary) => {
          this.isSaving.set(false);
          // Update local state with the re-aggregated summary
          this.playerCardStateService.updateCampaignSummary(updatedSummary);
          this.dialogRef.close({ wasSaved: true, storyNotes: this.summaryForm.get('storyNotes')?.value });
        },
        error: (err) => {
          this.isSaving.set(false);
          const errorMsg = err?.error?.message || err?.message || 'Failed to save summary';
          this.saveError.set(errorMsg);
          this.messageService.add({
            severity: 'error',
            summary: 'Save Failed',
            detail: errorMsg,
            life: 5000
          });
        }
      });
    } else {
      // Fallback to old behavior (local-only save) if no campaign ID
      // This aggregates the edited chunks client-side
      const formValue = this.summaryForm.getRawValue();
      
      // Build updated units
      const updatedHistoryUnits = this.historyChunks.map((chunk, index) => ({
        ...chunk,
        text: formValue.historyUnits[index] || '',
        ts: Date.now()
      }));
      
      const updatedRelationshipsUnits = this.relationshipsChunks.map((chunk, index) => ({
        ...chunk,
        text: formValue.relationshipsUnits[index] || '',
        ts: Date.now()
      }));
      
      // Client-side aggregation
      const adventureHistory = updatedHistoryUnits
        .filter(u => u.text && u.text.trim())
        .map(u => u.text.trim())
        .join('\n\n');
      
      const keyRelationships = updatedRelationshipsUnits
        .filter(u => u.text && u.text.trim())
        .map(u => u.text.trim())
        .join('\n\n');
      
      const updatedSummary: AdventureSummary = {
        ...(this.initialData ?? ({} as AdventureSummary)),
        adventureHistory,
        keyRelationships,
        historyUnits: updatedHistoryUnits,
        relationshipsUnits: updatedRelationshipsUnits
      };
      
      this.playerCardStateService.updateCampaignSummary(updatedSummary);
      this.dialogRef.close({ wasSaved: true, storyNotes: formValue.storyNotes });
    }
  }

  close(): void {
    this.dialogRef.close({ wasSaved: false });
  }

  /**
   * Safely read a control's value from a form array.
   * FormArray.at can return null if the index is out of bounds.
   */
  private getControlValue(array: FormArray, index: number): string {
    const control = array.at(index);
    return (control?.value ?? '') as string;
  }
}

import {
  Component,
  computed,
  EventEmitter, inject,
  input,
  OnInit,
  Output,
  Signal,
  signal,
  WritableSignal
} from '@angular/core';
import { CommonModule } from '@angular/common';
import { FormBuilder, FormGroup, ReactiveFormsModule, Validators } from '@angular/forms';
import { TabsModule } from 'primeng/tabs';
import { ButtonModule } from 'primeng/button';
import { AdventureSummary } from '../../shared/interfaces/sammery';
import { PlayerCardStateService } from '../../services/player-card-state.service';
import { PlayerStoryNotesService } from '../../services/player-story-notes.service';
import { SavedGamesService } from '../../services/saved-games.service';
import { DialogService } from 'primeng/dynamicdialog';
import { SummaryEditorComponent } from './summary-editor/summary-editor.component';

@Component({
  selector: 'app-adventure-summary',
  standalone: true,
  imports: [
    CommonModule,
    ReactiveFormsModule,
    TabsModule,
    ButtonModule
  ],
  providers: [
    DialogService
  ],
  templateUrl: './adventure-summary.component.html',
  styleUrls: ['./adventure-summary.component.scss']
})
export class AdventureSummaryComponent implements OnInit {
  private dialogService = inject(DialogService);
  playerCardStateService: PlayerCardStateService = inject(PlayerCardStateService);
  private storyNotesService = inject(PlayerStoryNotesService);
  private savedGamesService = inject(SavedGamesService);
  readonly summaryData: Signal<AdventureSummary | null> = this.playerCardStateService.campaignSummary$;
  readonly playerStoryNotes = this.storyNotesService.storyNotes$();
  @Output() summaryChange = new EventEmitter<AdventureSummary>();
  summaryForm: FormGroup;
  selectedTab = signal<string>('general');

  constructor(private fb: FormBuilder) {}

  ngOnInit(): void {
    this.buildForm();

    computed(() => {
      const data = this.summaryData();
      if (data) {
        this.summaryForm.patchValue(data, { emitEvent: false });
      }
    });
  }

  private buildForm(): void {
    this.summaryForm = this.fb.group({
      general: [this.summaryData()?.adventureHistory || 'No story summary yet.', Validators.required],
      characters: [this.summaryData()?.keyRelationships || 'No character interactions recorded.', Validators.required]
    });
    this.summaryForm.disable();
  }

  openEditModal(): void {
    const campaignId = this.savedGamesService.activeSaveId();
    
    const ref = this.dialogService.open(SummaryEditorComponent, {
      header: 'Edit Adventure Summary',
      width: '70vw',
      maximizable: true,
      data: {
        summary: this.summaryData(),
        storyNotes: this.storyNotesService.getStoryNotes(),
        campaignId: campaignId
      }
    });

    ref.onClose.subscribe((result: { wasSaved: boolean; storyNotes?: string } | boolean) => {
      // Handle storyNotes update if saved
      if (result && typeof result === 'object' && result.wasSaved && result.storyNotes !== undefined) {
        this.storyNotesService.setStoryNotes(result.storyNotes);
      }
    });
  }
}

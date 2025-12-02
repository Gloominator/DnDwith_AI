import { Component, inject, OnInit } from '@angular/core';
import { CommonModule } from '@angular/common';
import { FormBuilder, FormGroup, ReactiveFormsModule } from '@angular/forms';
import { DynamicDialogRef, DynamicDialogConfig } from 'primeng/dynamicdialog';
import { ButtonModule } from 'primeng/button';
import { TabViewModule } from 'primeng/tabview';
import { InputTextarea } from 'primeng/inputtextarea';

@Component({
  selector: 'app-preferences-editor',
  standalone: true,
  imports: [
    CommonModule, ReactiveFormsModule, ButtonModule,
    InputTextarea, TabViewModule
  ],
  templateUrl: './preferences-editor.component.html',
  styleUrls: ['./preferences-editor.component.scss']
})
export class PreferencesEditorComponent implements OnInit {
  preferencesForm: FormGroup;
  initialPreferences: string = '';
  initialSynopsis: string = '';
  readonly COMBINED_MAX = 30000;

  private fb = inject(FormBuilder);
  public dialogRef = inject(DynamicDialogRef);
  public config = inject(DynamicDialogConfig);

  ngOnInit(): void {
    this.initialPreferences = this.config.data.preferences || '';
    this.initialSynopsis = this.config.data.synopsis || '';
    this.buildForm();
  }

  private buildForm(): void {
    this.preferencesForm = this.fb.group({
      preferences: [this.initialPreferences],
      synopsis: [this.initialSynopsis]
    });
  }

  get combinedLength(): number {
    const pref = this.preferencesForm?.get('preferences')?.value || '';
    const syn = this.preferencesForm?.get('synopsis')?.value || '';
    return pref.length + syn.length;
  }

  get preferencesLength(): number {
    return (this.preferencesForm?.get('preferences')?.value || '').length;
  }

  get synopsisLength(): number {
    return (this.preferencesForm?.get('synopsis')?.value || '').length;
  }

  clampPreferences(): void {
    const synLen = this.synopsisLength;
    const allowed = this.COMBINED_MAX - synLen;
    const current = this.preferencesForm.get('preferences')?.value || '';
    if (current.length > allowed) {
      this.preferencesForm.patchValue({ preferences: current.slice(0, allowed) });
    }
  }

  clampSynopsis(): void {
    const prefLen = this.preferencesLength;
    const allowed = this.COMBINED_MAX - prefLen;
    const current = this.preferencesForm.get('synopsis')?.value || '';
    if (current.length > allowed) {
      this.preferencesForm.patchValue({ synopsis: current.slice(0, allowed) });
    }
  }

  resetToDefault(): void {
    const defaultTemplate = this.config.data.defaultTemplate || '';
    this.preferencesForm.patchValue({ preferences: defaultTemplate });
  }

  save(): void {
    const formValue = this.preferencesForm.getRawValue();
    this.dialogRef.close({
      wasSaved: true,
      preferences: formValue.preferences,
      synopsis: formValue.synopsis
    });
  }

  close(): void {
    this.dialogRef.close({ wasSaved: false });
  }
}


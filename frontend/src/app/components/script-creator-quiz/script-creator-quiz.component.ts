import { Component, inject, signal, WritableSignal } from '@angular/core';
import { CommonModule } from '@angular/common';
import { FormsModule } from '@angular/forms';
import { Router } from '@angular/router';
import { RouteNames } from '../../shared/const/route-names';
import { CustomScriptsService } from '../../services/custom-scripts.service';

// Types for quiz options
type SettingType = 'urban' | 'wilderness' | 'dungeon' | 'coastal' | 'harsh' | 'otherworldly' | 'fallen';
type MagicLevel = 'low' | 'standard' | 'high';
type ConflictType = 'threat' | 'mystery' | 'retrieve' | 'escape' | 'factions' | 'heist' | 'monster';
type StakesScale = 'personal' | 'local' | 'regional' | 'world' | 'cosmic';
type AntagonistType = 'mastermind' | 'monster' | 'organization' | 'cosmic' | 'nature' | 'sympathetic' | 'hidden';
type AdventureLength = 'oneshot' | 'short' | 'campaign';

interface QuizOption<T> {
  value: T;
  label: string;
  description: string;
}

@Component({
  selector: 'app-script-creator-quiz',
  standalone: true,
  imports: [CommonModule, FormsModule],
  templateUrl: './script-creator-quiz.component.html',
  styleUrls: ['./script-creator-quiz.component.scss']
})
export class ScriptCreatorQuizComponent {
  private router = inject(Router);
  private scriptsService = inject(CustomScriptsService);
  
  // View mode: 'quiz' or 'paste' or 'preview'
  viewMode: WritableSignal<'quiz' | 'paste' | 'preview'> = signal('quiz');
  
  // Paste mode content
  pastedScript: WritableSignal<string> = signal('');
  
  // Generation state
  isGenerating: WritableSignal<boolean> = signal(false);
  generationError: WritableSignal<string | null> = signal(null);
  generatedScript: WritableSignal<string> = signal('');
  
  // Script title for saving
  scriptTitle: WritableSignal<string> = signal('');
  
  // Quiz selections
  setting: WritableSignal<SettingType | null> = signal(null);
  magicLevel: WritableSignal<MagicLevel> = signal('standard');
  conflictType: WritableSignal<ConflictType | null> = signal(null);
  stakesScale: WritableSignal<StakesScale> = signal('local');
  antagonistType: WritableSignal<AntagonistType | null> = signal(null);
  moralComplexity: WritableSignal<number> = signal(5); // 1-10 slider
  adventureLength: WritableSignal<AdventureLength> = signal('short');
  
  // Custom text overrides for each section (allows custom input instead of/in addition to selection)
  customSetting: WritableSignal<string> = signal('');
  customMagicLevel: WritableSignal<string> = signal('');
  customConflict: WritableSignal<string> = signal('');
  customStakes: WritableSignal<string> = signal('');
  customAntagonist: WritableSignal<string> = signal('');
  customThemeText: WritableSignal<string> = signal('');
  customTwistText: WritableSignal<string> = signal('');
  
  // Optional themes (multi-select, max 3)
  selectedThemes: WritableSignal<string[]> = signal([]);
  
  // Optional twists (multi-select)
  selectedTwists: WritableSignal<string[]> = signal([]);
  
  // Custom wishes
  customWishes: WritableSignal<string> = signal('');
  
  // Options data
  readonly settingOptions: QuizOption<SettingType>[] = [
    { value: 'urban', label: 'Urban', description: 'City, politics, factions' },
    { value: 'wilderness', label: 'Wilderness', description: 'Journey, survival, exploration' },
    { value: 'dungeon', label: 'Dungeon/Underground', description: 'Classic crawl' },
    { value: 'coastal', label: 'Coastal/Nautical', description: 'Ships, islands, pirates' },
    { value: 'harsh', label: 'Harsh Environment', description: 'Arctic, desert, swamp' },
    { value: 'otherworldly', label: 'Otherworldly', description: 'Feywild, Shadowfell, planes' },
    { value: 'fallen', label: 'Fallen Civilization', description: 'Ruins, lost kingdoms' }
  ];
  
  readonly magicLevelOptions: QuizOption<MagicLevel>[] = [
    { value: 'low', label: 'Low Magic', description: 'Magic is rare/feared. Monsters are legends.' },
    { value: 'standard', label: 'Standard D&D', description: 'Wizards are uncommon but known. Temples heal people.' },
    { value: 'high', label: 'High Magic', description: 'Flying cities, magic shops, everyone knows a cantrip.' }
  ];
  
  readonly conflictOptions: QuizOption<ConflictType>[] = [
    { value: 'threat', label: 'Stop the Threat', description: 'Villain is executing a plan; stop them' },
    { value: 'mystery', label: 'Solve the Mystery', description: 'Something is wrong; find out why' },
    { value: 'retrieve', label: 'Retrieve/Discover', description: 'Find the artifact, location, or person' },
    { value: 'escape', label: 'Escape/Survive', description: 'Get out alive against overwhelming odds' },
    { value: 'factions', label: 'Choose a Side', description: 'Factions in conflict; your choice matters' },
    { value: 'heist', label: 'Heist/Infiltration', description: 'Plan and execute a complex operation' },
    { value: 'monster', label: 'Slay the Monster', description: 'A legendary creature terrorizes the land' }
  ];
  
  readonly stakesOptions: QuizOption<StakesScale>[] = [
    { value: 'personal', label: 'Personal', description: "Party members' backstories, loved ones" },
    { value: 'local', label: 'Local', description: 'A village, a guild, a neighborhood' },
    { value: 'regional', label: 'Regional', description: 'A kingdom, a major city' },
    { value: 'world', label: 'World-Threatening', description: 'Apocalyptic, cataclysmic' },
    { value: 'cosmic', label: 'Cosmic/Planar', description: 'Gods, planes, reality itself' }
  ];
  
  readonly antagonistOptions: QuizOption<AntagonistType>[] = [
    { value: 'mastermind', label: 'Mastermind', description: 'Cunning humanoid: cult leader, corrupt noble, archmage' },
    { value: 'monster', label: 'Monster', description: 'Dragon, beholder, lich - a legendary creature' },
    { value: 'organization', label: 'Organization', description: "Thieves' guild, cult, evil empire" },
    { value: 'cosmic', label: 'Cosmic Entity', description: 'Aberration, demon lord, eldritch power' },
    { value: 'nature', label: 'Nature/Environment', description: 'The land itself, a curse, a plague' },
    { value: 'sympathetic', label: 'Sympathetic Villain', description: 'Understandable motives, morally grey' },
    { value: 'hidden', label: 'Hidden/Unknown', description: 'Revealed through play' }
  ];
  
  readonly lengthOptions: QuizOption<AdventureLength>[] = [
    { value: 'oneshot', label: 'One-Shot', description: 'Single session adventure' },
    { value: 'short', label: 'Short Arc', description: '3-5 sessions' },
    { value: 'campaign', label: 'Campaign Arc', description: 'Extended multi-session story' }
  ];
  
  readonly themeOptions: string[] = [
    'Betrayal & Trust',
    'Family & Legacy',
    'Death & Resurrection',
    'Revenge',
    'Greed & Corruption',
    'Redemption',
    'Unlikely Alliances',
    'Forbidden Knowledge',
    'Time (prophecy, countdown, time travel)',
    'Power & Its Cost'
  ];
  
  readonly twistOptions: string[] = [
    'A major NPC is not what they seem',
    "There's a time limit",
    'The villain has a personal connection to a PC',
    'A beloved NPC will die',
    'The "enemy" may become an ally',
    "It's a trap/setup from the beginning"
  ];
  
  // Toggle theme selection (max 3)
  toggleTheme(theme: string): void {
    const current = this.selectedThemes();
    if (current.includes(theme)) {
      this.selectedThemes.set(current.filter(t => t !== theme));
    } else if (current.length < 3) {
      this.selectedThemes.set([...current, theme]);
    }
  }
  
  isThemeSelected(theme: string): boolean {
    return this.selectedThemes().includes(theme);
  }
  
  // Toggle twist selection
  toggleTwist(twist: string): void {
    const current = this.selectedTwists();
    if (current.includes(twist)) {
      this.selectedTwists.set(current.filter(t => t !== twist));
    } else {
      this.selectedTwists.set([...current, twist]);
    }
  }
  
  isTwistSelected(twist: string): boolean {
    return this.selectedTwists().includes(twist);
  }
  
  // Switch to paste mode
  switchToPasteMode(): void {
    this.viewMode.set('paste');
  }
  
  // Switch back to quiz mode
  switchToQuizMode(): void {
    this.viewMode.set('quiz');
  }
  
  // Get moral complexity label
  getMoralComplexityLabel(): string {
    const val = this.moralComplexity();
    if (val <= 3) return 'Clear Good vs Evil';
    if (val <= 7) return 'Some moral ambiguity';
    return 'Morally Grey/Complex';
  }
  
  // Check if quiz is valid for submission
  // Either selection OR custom text is valid for each required field
  isQuizValid(): boolean {
    const hasSetting = this.setting() !== null || this.customSetting().trim().length > 0;
    const hasConflict = this.conflictType() !== null || this.customConflict().trim().length > 0;
    const hasAntagonist = this.antagonistType() !== null || this.customAntagonist().trim().length > 0;
    return hasSetting && hasConflict && hasAntagonist;
  }
  
  // Check if paste is valid
  isPasteValid(): boolean {
    return this.pastedScript().trim().length >= 100; // Minimum 100 chars
  }
  
  // Build quiz answers object for generation
  // Custom text takes priority over selection if provided
  buildQuizAnswers(): Record<string, any> {
    const customSettingVal = this.customSetting().trim();
    const customMagicVal = this.customMagicLevel().trim();
    const customConflictVal = this.customConflict().trim();
    const customStakesVal = this.customStakes().trim();
    const customAntagonistVal = this.customAntagonist().trim();
    const customThemeVal = this.customThemeText().trim();
    const customTwistVal = this.customTwistText().trim();
    
    return {
      // Setting: custom text if provided, otherwise selection label
      setting: customSettingVal || this.settingOptions.find(o => o.value === this.setting())?.label || '',
      settingIsCustom: customSettingVal.length > 0,
      
      // Magic Level: custom text if provided, otherwise selection label
      magicLevel: customMagicVal || this.magicLevelOptions.find(o => o.value === this.magicLevel())?.label || '',
      magicLevelIsCustom: customMagicVal.length > 0,
      
      // Conflict: custom text if provided, otherwise selection label
      conflictType: customConflictVal || this.conflictOptions.find(o => o.value === this.conflictType())?.label || '',
      conflictIsCustom: customConflictVal.length > 0,
      
      // Stakes: custom text if provided, otherwise selection label
      stakesScale: customStakesVal || this.stakesOptions.find(o => o.value === this.stakesScale())?.label || '',
      stakesIsCustom: customStakesVal.length > 0,
      
      // Antagonist: custom text if provided, otherwise selection label
      antagonistType: customAntagonistVal || this.antagonistOptions.find(o => o.value === this.antagonistType())?.label || '',
      antagonistIsCustom: customAntagonistVal.length > 0,
      
      // Moral complexity (no custom option)
      moralComplexity: this.moralComplexity(),
      moralComplexityLabel: this.getMoralComplexityLabel(),
      
      // Adventure length (no custom option)
      adventureLength: this.adventureLength(),
      lengthLabel: this.lengthOptions.find(o => o.value === this.adventureLength())?.label || '',
      
      // Themes: selected chips + custom text
      themes: this.selectedThemes(),
      customTheme: customThemeVal,
      
      // Twists: selected chips + custom text
      twists: this.selectedTwists(),
      customTwist: customTwistVal,
      
      // General custom wishes
      customWishes: this.customWishes().trim()
    };
  }
  
  // Submit quiz and generate script
  submitQuiz(): void {
    if (!this.isQuizValid()) return;
    
    const answers = this.buildQuizAnswers();
    console.log('[ScriptCreatorQuiz] Submitting quiz answers:', answers);
    
    // Store answers for potential regeneration
    try {
      sessionStorage.setItem('SCRIPT_QUIZ_ANSWERS', JSON.stringify(answers));
    } catch {}
    
    // Call the generation API
    this.isGenerating.set(true);
    this.generationError.set(null);
    
    this.scriptsService.generateScript(answers).subscribe({
      next: (response) => {
        this.isGenerating.set(false);
        if (response.success && response.script) {
          console.log('[ScriptCreatorQuiz] Script generated successfully, length:', response.script.length);
          this.generatedScript.set(response.script);
          this.viewMode.set('preview');
        } else {
          this.generationError.set(response.error || 'Failed to generate script');
        }
      },
      error: (err) => {
        this.isGenerating.set(false);
        console.error('[ScriptCreatorQuiz] Generation error:', err);
        this.generationError.set(err.error?.error || 'Failed to generate script. Please try again.');
      }
    });
  }
  
  // Regenerate the script with same answers
  regenerateScript(): void {
    try {
      const savedAnswers = sessionStorage.getItem('SCRIPT_QUIZ_ANSWERS');
      if (savedAnswers) {
        const answers = JSON.parse(savedAnswers);
        this.isGenerating.set(true);
        this.generationError.set(null);
        
        this.scriptsService.generateScript(answers).subscribe({
          next: (response) => {
            this.isGenerating.set(false);
            if (response.success && response.script) {
              this.generatedScript.set(response.script);
            } else {
              this.generationError.set(response.error || 'Failed to regenerate script');
            }
          },
          error: (err) => {
            this.isGenerating.set(false);
            this.generationError.set(err.error?.error || 'Failed to regenerate script. Please try again.');
          }
        });
      }
    } catch {}
  }
  
  // Save the generated script
  saveScript(): void {
    const script = this.generatedScript();
    const title = this.scriptTitle().trim() || 'Generated Adventure';
    
    if (!script) return;
    
    // Create a blurb from the first non-header line
    const blurb = script.split('\n')
      .filter(line => line.trim() && !line.startsWith('#'))
      .slice(0, 1)
      .join('')
      .substring(0, 100) + '...';
    
    this.scriptsService.create({
      title,
      blurb,
      synopsis: script
    }).subscribe({
      next: () => {
        console.log('[ScriptCreatorQuiz] Script saved successfully');
        void this.router.navigate([RouteNames.startJourney]);
      },
      error: (err) => {
        console.error('[ScriptCreatorQuiz] Save error:', err);
        this.generationError.set('Failed to save script. Please try again.');
      }
    });
  }
  
  // Submit pasted script
  submitPastedScript(): void {
    if (!this.isPasteValid()) return;
    
    const script = this.pastedScript().trim();
    console.log('[ScriptCreatorQuiz] Submitting pasted script, length:', script.length);
    
    // Show preview with pasted content
    this.generatedScript.set(script);
    this.viewMode.set('preview');
  }
  
  // Go back - behavior depends on current view
  goBack(): void {
    if (this.viewMode() === 'preview') {
      // From preview, go back to quiz or paste mode
      const wasPaste = this.pastedScript().trim().length > 0;
      this.viewMode.set(wasPaste ? 'paste' : 'quiz');
    } else {
      void this.router.navigate([RouteNames.startJourney]);
    }
  }
  
  // Edit script in preview
  editScriptInPreview(): void {
    // Go back to quiz to modify answers
    this.viewMode.set('quiz');
  }
}


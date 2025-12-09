import { Component, OnInit, OnDestroy, AfterViewInit, ViewChild, ElementRef, ViewEncapsulation } from '@angular/core';
import { CommonModule } from '@angular/common';
import { RouterModule } from '@angular/router';
import { IconButtonComponent } from '../../../components/icon-button/icon-button.component';
import { RecordingButtonComponent } from '../../../components/recording-button/recording-button.component';
import { StatBlockComponent } from '../../../components/stat-block/stat-block.component';
import { SkillRowComponent } from '../../../components/skill-row/skill-row.component';
import { TooltipIconComponent } from '../../../components/tooltip-icon/tooltip-icon.component';
import { ProficiencyLabelComponent } from '../../../components/proficiency-label/proficiency-label.component';
import { LevelBadgeComponent } from '../../../components/level-badge/level-badge.component';
import { HpBadgeComponent } from '../../../components/hp-badge/hp-badge.component';

@Component({
  selector: 'app-layout-demo',
  standalone: true,
  imports: [CommonModule, RouterModule, IconButtonComponent, RecordingButtonComponent, StatBlockComponent, SkillRowComponent, TooltipIconComponent, ProficiencyLabelComponent, LevelBadgeComponent, HpBadgeComponent],
  templateUrl: './layout-demo.component.html',
  styleUrls: [
    '../../../styles/ui-kit.scss',
    './layout-demo.component.scss'
  ],
  encapsulation: ViewEncapsulation.None
})
export class LayoutDemoComponent implements OnInit, AfterViewInit, OnDestroy {
  @ViewChild('chatColumn') chatColumn!: ElementRef<HTMLDivElement>;

  activeTab: 'skills' | 'actions' | 'backpack' | 'spells' | 'summary' = 'skills';

  ngOnInit() {
    document.body.style.backgroundColor = '#15191B';
    document.body.style.margin = '0';
    document.body.style.padding = '0';
  }

  ngAfterViewInit() {
    // Scroll to bottom on load to show newest messages
    this.scrollToBottom();
  }

  ngOnDestroy() {
    document.body.style.backgroundColor = '';
    document.body.style.margin = '';
    document.body.style.padding = '';
  }

  setActiveTab(tab: 'skills' | 'actions' | 'backpack' | 'spells' | 'summary') {
    this.activeTab = tab;
  }

  private scrollToBottom(): void {
    if (this.chatColumn) {
      const element = this.chatColumn.nativeElement;
      element.scrollTop = element.scrollHeight;
    }
  }
}
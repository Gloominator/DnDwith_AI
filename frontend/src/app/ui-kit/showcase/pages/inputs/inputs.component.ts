import { Component } from '@angular/core';
import { ProficiencyLabelComponent } from '../../../components/proficiency-label/proficiency-label.component';
import { SkillRowComponent } from '../../../components/skill-row/skill-row.component';
import { StatBlockComponent } from '../../../components/stat-block/stat-block.component';
import { TooltipIconComponent } from '../../../components/tooltip-icon/tooltip-icon.component';

@Component({
  selector: 'app-inputs',
  imports: [ProficiencyLabelComponent, SkillRowComponent, StatBlockComponent, TooltipIconComponent],
  templateUrl: './inputs.component.html',
  styleUrl: './inputs.component.scss'
})
export class InputsComponent {

}

import { Component } from '@angular/core';
import { CommonModule } from '@angular/common';
import { IconButtonComponent } from '../../../components/icon-button/icon-button.component';
import { RecordingButtonComponent } from '../../../components/recording-button/recording-button.component';

@Component({
  selector: 'app-buttons',
  standalone: true,
  imports: [CommonModule, IconButtonComponent, RecordingButtonComponent],
  templateUrl: './buttons.component.html',
  styleUrls: ['./buttons.component.scss']
})
export class ButtonsComponent {
}
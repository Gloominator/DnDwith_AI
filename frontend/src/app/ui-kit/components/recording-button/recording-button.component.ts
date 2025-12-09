import { Component, Output, EventEmitter } from '@angular/core';
import { CommonModule } from '@angular/common';
import { IconButtonComponent } from '../icon-button/icon-button.component';

@Component({
  selector: 'ui-recording-button',
  standalone: true,
  imports: [CommonModule, IconButtonComponent],
  templateUrl: './recording-button.component.html',
  styleUrl: './recording-button.component.scss'
})
export class RecordingButtonComponent {
  @Output() clicked = new EventEmitter<void>();

  recording: boolean = false;
  recordingTime: number = 0;
  private interval: any;

  onClick() {
    this.recording = !this.recording;

    if (this.recording) {
      this.recordingTime = 0;
      this.interval = setInterval(() => {
        this.recordingTime++;
      }, 1000);
    } else {
      if (this.interval) {
        clearInterval(this.interval);
      }
      this.recordingTime = 0;
    }

    this.clicked.emit();
  }

  get formattedTime(): string {
    const minutes = Math.floor(this.recordingTime / 60);
    const seconds = this.recordingTime % 60;
    return `${minutes}:${seconds.toString().padStart(2, '0')}`;
  }
}
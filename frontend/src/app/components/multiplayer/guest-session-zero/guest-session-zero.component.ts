import { Component, OnInit, inject, signal, ElementRef, ViewChild, AfterViewChecked } from '@angular/core';
import { CommonModule } from '@angular/common';
import { FormsModule } from '@angular/forms';
import { Router, ActivatedRoute } from '@angular/router';
import { HttpClient } from '@angular/common/http';
import { environment } from '../../../../environment/environment';
import { ButtonDirective } from 'primeng/button';
import { InputTextarea } from 'primeng/inputtextarea';
import { Toast } from 'primeng/toast';
import { MessageService } from 'primeng/api';

interface ChatMessage {
  role: 'user' | 'assistant';
  content: string;
}

interface HostContext {
  gameName: string;
  hostName: string;
  synopsis: string;
  preferences: string;
  adventureSummary: string;
  adventureSlug: string;
}

/**
 * Guest Session 0 component for multiplayer.
 * Allows guests to chat with the DM to adapt their character before joining the game.
 * 
 * Route: /join/:gameId/:participantId/session-zero
 */
@Component({
  selector: 'app-guest-session-zero',
  standalone: true,
  imports: [CommonModule, FormsModule, ButtonDirective, InputTextarea, Toast],
  providers: [MessageService],
  templateUrl: './guest-session-zero.component.html',
  styleUrls: ['./guest-session-zero.component.scss']
})
export class GuestSessionZeroComponent implements OnInit, AfterViewChecked {
  @ViewChild('chatContainer') private chatContainer!: ElementRef;

  private router = inject(Router);
  private route = inject(ActivatedRoute);
  private http = inject(HttpClient);
  private messageService = inject(MessageService);

  gameId = signal<number | null>(null);
  participantId = signal<number | null>(null);
  
  // Host context
  hostContext = signal<HostContext | null>(null);
  
  // Chat state
  messages = signal<ChatMessage[]>([]);
  userInput = signal('');
  isLoading = signal(true);
  isSending = signal(false);
  error = signal<string | null>(null);
  
  // Edit request tracking
  pendingEditRequest = signal<string | null>(null);
  isApplyingEdit = signal(false);
  
  // Auto-scroll flag
  private shouldScroll = false;

  ngOnInit(): void {
    // Extract route parameters
    const params = this.route.snapshot.params;
    const gameId = params['gameId'] ? parseInt(params['gameId'], 10) : null;
    const participantId = params['participantId'] ? parseInt(params['participantId'], 10) : null;

    if (!gameId || !participantId) {
      this.error.set('Invalid route parameters');
      this.isLoading.set(false);
      return;
    }

    this.gameId.set(gameId);
    this.participantId.set(participantId);

    // Fetch host context
    this.fetchHostContext(gameId);
  }

  ngAfterViewChecked(): void {
    if (this.shouldScroll) {
      this.scrollToBottom();
      this.shouldScroll = false;
    }
  }

  private scrollToBottom(): void {
    try {
      if (this.chatContainer) {
        this.chatContainer.nativeElement.scrollTop = this.chatContainer.nativeElement.scrollHeight;
      }
    } catch (err) {}
  }

  private fetchHostContext(gameId: number): void {
    const url = `${environment.apiUrl}/multiplayer/game/${gameId}/context`;
    
    this.http.get<any>(url).subscribe({
      next: (context) => {
        this.hostContext.set({
          gameName: context.gameName || 'Unknown Game',
          hostName: context.hostName || 'Unknown Host',
          synopsis: context.synopsis || '',
          preferences: context.preferences || '',
          adventureSummary: context.adventureSummary || '',
          adventureSlug: context.adventureSlug || ''
        });
        this.isLoading.set(false);
        
        // Send initial greeting message
        this.sendInitialGreeting();
      },
      error: (err) => {
        console.error('[GuestSession0] Failed to fetch host context:', err);
        this.error.set('Failed to load game context. Please try again.');
        this.isLoading.set(false);
      }
    });
  }

  /**
   * Send an initial empty message to get the DM's greeting.
   */
  private sendInitialGreeting(): void {
    this.sendChatMessage("Hi, I'm joining this adventure with my character. Can you help me prepare?");
  }

  /**
   * Send a chat message to the backend.
   */
  sendMessage(): void {
    const input = this.userInput().trim();
    if (!input || this.isSending()) return;

    this.sendChatMessage(input);
    this.userInput.set('');
  }

  private sendChatMessage(content: string): void {
    const gameId = this.gameId();
    if (!gameId) return;

    // Add user message to chat
    this.messages.update(msgs => [...msgs, { role: 'user', content }]);
    this.shouldScroll = true;
    this.isSending.set(true);
    this.error.set(null);

    const url = `${environment.apiUrl}/multiplayer/game/${gameId}/session0/chat`;
    const payload = {
      messages: this.messages().map(m => ({ role: m.role, content: m.content }))
    };

    this.http.post<any>(url, payload).subscribe({
      next: (response) => {
        // Add assistant response
        this.messages.update(msgs => [...msgs, { role: 'assistant', content: response.message }]);
        this.shouldScroll = true;
        this.isSending.set(false);

        // Check for edit request
        if (response.hasEditRequest && response.editRequest) {
          this.pendingEditRequest.set(response.editRequest);
          this.messageService.add({
            severity: 'info',
            summary: 'Character Update Available',
            detail: 'The DM suggested changes to your character. Click "Apply Changes" to update.',
            life: 6000
          });
        }
      },
      error: (err) => {
        console.error('[GuestSession0] Chat error:', err);
        this.error.set('Failed to send message. Please try again.');
        this.isSending.set(false);
        // Remove the failed user message
        this.messages.update(msgs => msgs.slice(0, -1));
      }
    });
  }

  /**
   * Apply the pending edit request to the character.
   */
  applyEditRequest(): void {
    const gameId = this.gameId();
    const editRequest = this.pendingEditRequest();
    if (!gameId || !editRequest) return;

    this.isApplyingEdit.set(true);

    const url = `${environment.apiUrl}/multiplayer/game/${gameId}/session0/apply-edit`;
    const payload = { editRequest };

    this.http.post<any>(url, payload).subscribe({
      next: (response) => {
        this.isApplyingEdit.set(false);
        this.pendingEditRequest.set(null);
        
        this.messageService.add({
          severity: 'success',
          summary: 'Character Updated',
          detail: 'Your character has been updated successfully.',
          life: 4000
        });

        // TODO: In a full implementation, we would update the local player card state here
        // and potentially show a diff of what changed
      },
      error: (err) => {
        console.error('[GuestSession0] Apply edit error:', err);
        this.isApplyingEdit.set(false);
        this.messageService.add({
          severity: 'error',
          summary: 'Update Failed',
          detail: 'Failed to apply character changes. Please try again.',
          life: 5000
        });
      }
    });
  }

  /**
   * Skip the pending edit request.
   */
  skipEditRequest(): void {
    this.pendingEditRequest.set(null);
  }

  /**
   * Handle Enter key in textarea.
   */
  onKeyDown(event: KeyboardEvent): void {
    if (event.key === 'Enter' && !event.shiftKey) {
      event.preventDefault();
      this.sendMessage();
    }
  }

  /**
   * Join the game and navigate to the campaign.
   */
  joinGame(): void {
    const gameId = this.gameId();
    if (!gameId) {
      this.error.set('No game ID');
      return;
    }

    // Navigate to the game
    this.router.navigate(['/campaign', gameId], {
      queryParams: { gameId: gameId }
    });
  }

  /**
   * Go back to character selection.
   */
  goBack(): void {
    const gameId = this.gameId();
    if (gameId) {
      this.router.navigate(['/join', gameId]);
    } else {
      this.router.navigate(['/join-game']);
    }
  }
}

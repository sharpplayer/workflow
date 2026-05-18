import { CommonModule, DatePipe } from '@angular/common';
import { HttpClient } from '@angular/common/http';
import { Component, OnInit, inject, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { firstValueFrom } from 'rxjs';

interface BuildInfo {
  builtAt: string;
  builtAtEpochMs: number;
}

@Component({
  selector: 'admin-config',
  standalone: true,
  imports: [CommonModule, DatePipe, FormsModule],
  template: `
    <section class="config-panel">
      <div class="config-row">
        <div class="config-label">Frontend build time</div>
        <div class="config-value">
          @if (buildInfo(); as info) {
            {{ info.builtAt | date:'dd/MM/yyyy HH:mm:ss' }}
          } @else if (error()) {
            {{ error() }}
          } @else {
            Loading...
          }
        </div>
      </div>

      @if (buildInfo(); as info) {
        <div class="config-row">
          <div class="config-label">Build timestamp</div>
          <div class="config-value">{{ info.builtAt }}</div>
        </div>
      }

      <div class="config-row">
        <div class="config-label">Debug window</div>
        <div class="config-value">
          <label class="toggle-row">
            <input
              type="checkbox"
              [ngModel]="debugEnabled()"
              (ngModelChange)="setDebugEnabled($event)"
            />
            <span>{{ debugEnabled() ? 'Enabled' : 'Disabled' }}</span>
          </label>
        </div>
      </div>
    </section>
  `,
  styles: `
    .config-panel {
      max-width: 720px;
    }

    .config-row {
      display: grid;
      grid-template-columns: 220px minmax(0, 1fr);
      border: 1px solid #d9dfe7;
      border-bottom: 0;
    }

    .config-row:last-child {
      border-bottom: 1px solid #d9dfe7;
    }

    .config-label,
    .config-value {
      padding: 0.75rem 1rem;
    }

    .config-label {
      background: #000;
      color: #fff;
      font-weight: 700;
      text-transform: uppercase;
    }

    .config-value {
      background: #fff;
      color: #000;
      font-weight: 600;
      word-break: break-word;
    }

    .toggle-row {
      display: inline-flex;
      align-items: center;
      gap: 0.5rem;
    }

    .toggle-row input {
      width: 1.2rem;
      height: 1.2rem;
    }
  `
})
export class AdminConfigComponent implements OnInit {
  private readonly http = inject(HttpClient);

  readonly buildInfo = signal<BuildInfo | null>(null);
  readonly error = signal<string | null>(null);
  readonly debugEnabled = signal(localStorage.getItem('matchboardDebugEnabled') === '1');

  async ngOnInit(): Promise<void> {
    try {
      this.buildInfo.set(await firstValueFrom(
        this.http.get<BuildInfo>(`/build-info.json?t=${Date.now()}`)
      ));
    } catch (err) {
      console.error('Failed to load build info', err);
      this.error.set('Build time unavailable');
    }
  }

  setDebugEnabled(enabled: boolean): void {
    this.debugEnabled.set(enabled);
    window.matchboardSetDebug?.(enabled);
  }
}

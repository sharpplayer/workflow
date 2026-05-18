import { Injectable, NgZone, inject } from '@angular/core';
import { API_BASE_URL } from '../../app.config';

export interface ScheduleChangedEvent {
  type: 'SCHEDULE_CHANGED';
  jobId: number | null;
  jobPartId: number | null;
  scheduledDate: string | null;
  machineIds: number[];
  roles: string[];
  affectsActivity: boolean;
}

export interface JobPartChangedEvent {
  type: 'JOB_PART_CHANGED';
  jobId: number;
  jobPartId: number;
  activePhaseId: number | null;
  status: number;
}

type Unsubscribe = () => void;

@Injectable({
  providedIn: 'root'
})
export class RealtimeEventsService {
  private readonly zone = inject(NgZone);

  subscribeSchedule(handler: (event: ScheduleChangedEvent) => void): Unsubscribe {
    const url = `${API_BASE_URL}/api/events/schedule`;
    const source = this.openEventSource(url);

    this.addDebugListener(source, 'connected');
    this.addDebugListener(source, 'heartbeat');

    source.addEventListener('schedule', event => {
      this.zone.run(() => {
        const parsed = JSON.parse((event as MessageEvent).data) as ScheduleChangedEvent;
        window.matchboardDebug?.('SSE schedule event', parsed);
        handler(parsed);
      });
    });

    return () => source.close();
  }

  subscribeJobPart(
    jobId: number,
    jobPartId: number,
    handler: (event: JobPartChangedEvent) => void
  ): Unsubscribe {
    const url = `${API_BASE_URL}/api/events/jobs/${jobId}/parts/${jobPartId}`;
    const source = this.openEventSource(url);

    this.addDebugListener(source, 'connected');
    this.addDebugListener(source, 'heartbeat');

    source.addEventListener('job-part', event => {
      this.zone.run(() => {
        const parsed = JSON.parse((event as MessageEvent).data) as JobPartChangedEvent;
        window.matchboardDebug?.('SSE job part event', parsed);
        handler(parsed);
      });
    });

    return () => source.close();
  }

  private openEventSource(url: string): EventSource {
    window.matchboardDebug?.('Opening SSE stream', { url });
    const source = new EventSource(url, { withCredentials: true });

    source.onopen = () => {
      window.matchboardDebug?.('SSE stream opened', { url });
    };

    source.onerror = error => {
      console.warn('Realtime event stream disconnected', error);
      window.matchboardDebug?.('SSE stream disconnected', { url });
    };

    return source;
  }

  private addDebugListener(source: EventSource, eventName: string): void {
    source.addEventListener(eventName, event => {
      this.zone.run(() => {
        window.matchboardDebug?.(`SSE ${eventName}`, (event as MessageEvent).data);
      });
    });
  }
}

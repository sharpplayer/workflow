// main.ts - clean and simple
import { bootstrapApplication } from '@angular/platform-browser';
import { App } from './app/app';
import { appConfig } from './app/app.config';

const debugParams = new URLSearchParams(window.location.search);

if (debugParams.has('debug')) {
  if (debugParams.get('debug') === '0' || debugParams.get('debug') === 'false') {
    localStorage.removeItem('matchboardDebugEnabled');
  } else {
    localStorage.setItem('matchboardDebugEnabled', '1');
  }
}

let debugEnabled = localStorage.getItem('matchboardDebugEnabled') === '1';
let debugPanel: HTMLPreElement | undefined;
const debugLines: string[] = [];

declare global {
  interface Window {
    matchboardDebug?: (message: string, detail?: unknown) => void;
    matchboardSetDebug?: (enabled: boolean) => void;
  }
}

function appendDebugMessage(message: string, detail?: unknown): void {
  if (!debugEnabled) {
    return;
  }

  debugLines.push(`${new Date().toLocaleTimeString()} ${message}`);

  if (detail !== undefined) {
    const detailText = detail instanceof Error
      ? `${detail.name}: ${detail.message}\n${detail.stack ?? ''}`
      : typeof detail === 'string'
        ? detail
        : JSON.stringify(detail, null, 2);
    debugLines.push(detailText);
  }

  debugLines.push('');

  if (debugLines.length > 300) {
    debugLines.splice(0, debugLines.length - 300);
  }

  if (!debugPanel) {
    debugPanel = document.createElement('pre');
    debugPanel.style.cssText = [
      'position:fixed',
      'left:8px',
      'bottom:8px',
      'z-index:2147483647',
      'margin:0',
      'width:min(92vw,720px)',
      'max-height:38vh',
      'padding:10px',
      'overflow:auto',
      'white-space:pre-wrap',
      'background:rgba(17,17,17,0.92)',
      'color:#f5f5f5',
      'border:1px solid rgba(255,255,255,0.25)',
      'border-radius:6px',
      'font:11px/1.35 ui-monospace, SFMono-Regular, Consolas, monospace'
    ].join(';');
    document.body.appendChild(debugPanel);
  }

  debugPanel.textContent = debugLines.join('\n');
  debugPanel.scrollTop = debugPanel.scrollHeight;
}

function showDebugMessage(title: string, detail: unknown): void {
  if (!debugEnabled) {
    return;
  }

  const message = detail instanceof Error
    ? `${detail.name}: ${detail.message}\n${detail.stack ?? ''}`
    : String(detail);

  appendDebugMessage(title, message);
}

window.matchboardDebug = appendDebugMessage;
window.matchboardSetDebug = (enabled: boolean): void => {
  debugEnabled = enabled;

  if (enabled) {
    localStorage.setItem('matchboardDebugEnabled', '1');
    appendDebugMessage('Debug mode enabled');
    return;
  }

  localStorage.removeItem('matchboardDebugEnabled');
  debugLines.length = 0;
  debugPanel?.remove();
  debugPanel = undefined;
};

if (debugEnabled) {
  appendDebugMessage('Debug mode enabled');

  window.addEventListener('error', (event) => {
    showDebugMessage('Unhandled browser error', event.error ?? event.message);
  });

  window.addEventListener('unhandledrejection', (event) => {
    showDebugMessage('Unhandled promise rejection', event.reason);
  });
}

appendDebugMessage('Starting Angular bootstrap');

bootstrapApplication(App, appConfig).catch((err) => {
  console.error(err);
  showDebugMessage('Angular bootstrap failed', err);
});

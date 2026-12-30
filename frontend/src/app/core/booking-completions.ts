import { Injectable, computed, inject } from '@angular/core';
import { takeUntilDestroyed, toObservable } from '@angular/core/rxjs-interop';
import { EMPTY, Observable, share, switchMap } from 'rxjs';
import { Session } from './api';

// A null id asks each screen to catch up on completions missed while disconnected.
function connect() {
  return new Observable<string | null>(subscriber => {
    const protocol = location.protocol === 'https:' ? 'wss:' : 'ws:';
    const url = protocol + '//' + location.host + '/api/ws/booking-completions';
    let socket: WebSocket | undefined;
    let retry: number | undefined;
    let delay = 2000;

    function reconnect() {
      retry = window.setTimeout(() => {
        if (!document.hidden) subscriber.next(null);
        open();
      }, delay);
      delay = Math.min(delay * 2, 30000);
    }

    function open() {
      try {
        socket = new WebSocket(url);
      } catch {
        reconnect();
        return;
      }
      socket.onmessage = ({ data }) => {
        delay = 2000;
        subscriber.next(data === 'READY' ? null : data);
      };
      socket.onclose = ({ code }) => {
        if (!subscriber.closed && code !== 1008) reconnect();
      };
    }

    open();
    return () => {
      window.clearTimeout(retry);
      socket?.close();
    };
  });
}

@Injectable({ providedIn: 'root' })
export class BookingCompletions {
  private readonly session = inject(Session);
  private readonly account = computed(() => {
    const user = this.session.user();
    return user?.mustChangePassword ? null : user?.id;
  });
  readonly changes = toObservable(this.account).pipe(
    switchMap(id => id ? connect() : EMPTY),
    share(),
  );
}

export function onBookingCompleted(refresh: (id: string | null) => void) {
  inject(BookingCompletions).changes.pipe(takeUntilDestroyed()).subscribe(refresh);
}

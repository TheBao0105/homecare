import { Component, DestroyRef, HostListener, computed, effect, inject, signal, untracked } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { NavigationEnd, Router } from '@angular/router';
import { HomeCareApi, Session, message } from '../../core/api';
import { localStamp } from '../../core/booking';
import { onBookingCompleted } from '../../core/booking-completions';

interface Notice {
  id: string; type: string; bookingId: string | null; complaintId?: string | null; message: string; createdMs: number; read: boolean;
}
interface Inbox { items: Notice[]; unread: number; total: number }
const empty: Inbox = { items: [], unread: 0, total: 0 };

@Component({
  selector: 'hc-notifications',
  templateUrl: './notifications.html',
  styleUrl: './notifications.css',
})
export class Notifications {
  private readonly api = inject(HomeCareApi);
  private readonly router = inject(Router);
  private readonly session = inject(Session);
  private readonly userId = computed(() => this.session.user()?.id);
  readonly inbox = signal<Inbox>(empty);
  readonly stamp = localStamp;
  readonly open = signal(false);
  readonly loading = signal(false);
  readonly error = signal('');
  readonly page = signal(0);
  readonly busy = signal(false);
  private version = 0;

  constructor() {
    onBookingCompleted(id => {
      if (id && !this.busy()) void this.load();
    });
    effect(() => {
      const user = this.userId();
      this.version++;
      this.inbox.set(empty);
      this.open.set(false);
      this.error.set('');
      this.page.set(0);
      if (user) untracked(() => void this.load(0));
    });
    const timer = window.setInterval(() => {
      if (!document.hidden && !this.busy() && !this.loading()) void this.load();
    }, 30000);
    inject(DestroyRef).onDestroy(() => { window.clearInterval(timer); this.version++; });
    this.router.events.pipe(takeUntilDestroyed()).subscribe(event => {
      if (event instanceof NavigationEnd) {
        this.open.set(false);
        void this.load(0);
      }
    });
  }

  @HostListener('document:keydown.escape')
  close() { this.open.set(false); }

  toggle() {
    this.open.update(value => !value);
    if (this.open()) void this.load(0);
  }

  async load(page = this.page()) {
    const user = this.userId();
    if (!user) return;
    const version = ++this.version;
    this.loading.set(true);
    try {
      const inbox = await this.api.get<Inbox>(`/account/notifications?page=${page}&size=10`);
      if (version !== this.version || user !== this.userId()) return;
      this.inbox.set(inbox);
      this.page.set(page);
      this.error.set('');
    } catch (e) {
      if (version === this.version) this.error.set(message(e, 'Không tải được thông báo.'));
    } finally {
      if (version === this.version) this.loading.set(false);
    }
  }

  async visit(item: Notice) {
    const user = this.session.user();
    if (!user || this.busy()) return;
    this.busy.set(true);
    try {
      if (!item.read) {
        await this.api.mutate('PATCH', '/account/notifications/' + item.id + '/read');
        if (user.id !== this.userId()) return;
        this.inbox.update(data => ({ ...data, unread: Math.max(0, data.unread - 1),
          items: data.items.map(row => row.id === item.id ? { ...row, read: true } : row) }));
      }
      if (!item.bookingId) return;
      this.open.set(false);
      const id = item.bookingId;
      if (user.role === 'CUSTOMER') {
        await this.router.navigate(['/lich-hen', id], { queryParams: { notice: item.id, ticket: item.complaintId } });
      } else {
        const target = user.role === 'TECHNICIAN' ? '/cong-viec'
          : ['COMPLAINT_OPEN', 'REWORK_CANCELLED'].includes(item.type) ? '/khieu-nai' : '/dieu-phoi';
        await this.router.navigate([target], {
          queryParams: { order: id, notice: item.id, ticket: item.complaintId, done: item.type === 'COMPLETED' ? 1 : null },
        });
      }
    } catch (e) {
      if (this.userId() === user.id) this.error.set(message(e, 'Không mở được thông báo.'));
    } finally {
      this.busy.set(false);
    }
  }
}

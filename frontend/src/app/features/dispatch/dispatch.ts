import { CurrencyPipe } from '@angular/common';
import { Component, inject, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { RouterLink } from '@angular/router';
import { Area, HomeCareApi, message } from '../../core/api';
import {
  Booking, BookingDetail, BookingPage, BookingStatus, PAYMENT_LABEL, STATUS_LABEL, slot, stamp,
} from '../../core/booking';

const BASE = '/admin/dispatch/bookings/';
const PAGE_SIZE = 10;

@Component({
  selector: 'hc-dispatch',
  imports: [CurrencyPipe, FormsModule, RouterLink],
  templateUrl: './dispatch.html',
  styleUrl: './dispatch.css',
})
export class DispatchPage {
  private readonly api = inject(HomeCareApi);
  readonly statusLabel = STATUS_LABEL;
  readonly paymentLabel = PAYMENT_LABEL;
  readonly slot = slot;
  readonly stamp = stamp;
  readonly statuses = Object.keys(STATUS_LABEL) as BookingStatus[];
  readonly presets = ['Kỹ thuật viên nghỉ', 'Kỹ thuật viên có việc đột xuất', 'Khách yêu cầu đổi người', 'Lý do khác'];

  readonly areas = signal<Area[]>([]);
  readonly bookings = signal<Booking[]>([]);
  readonly total = signal(0);
  readonly page = signal(0);
  readonly loading = signal(false);
  readonly busy = signal(false);
  readonly error = signal('');
  readonly feedback = signal('');
  readonly detail = signal<BookingDetail | null>(null);

  readonly date = signal('');
  readonly areaId = signal('');
  readonly status = signal<BookingStatus | ''>('PENDING');
  readonly reassignReason = signal('');
  readonly cancelReason = signal('');
  readonly collected = signal(0);

  constructor() {
    void this.api.get<Area[]>('/admin/areas').then(rows => this.areas.set(rows)).catch(() => {});
    void this.load();
  }

  get lastPage() { return Math.max(0, Math.ceil(this.total() / PAGE_SIZE) - 1); }

  async load(page = this.page()) {
    this.loading.set(true);
    this.error.set('');
    const params = new URLSearchParams({ page: String(page), size: String(PAGE_SIZE) });
    if (this.date()) params.set('date', this.date());
    if (this.areaId()) params.set('areaId', this.areaId());
    if (this.status()) params.set('status', this.status());
    try {
      const result = await this.api.get<BookingPage>(`${BASE.slice(0, -1)}?${params}`);
      this.bookings.set(result.items);
      this.total.set(result.total);
      this.page.set(page);
    } catch (e) {
      this.error.set(message(e, 'Không tải được danh sách đơn.'));
    } finally {
      this.loading.set(false);
    }
  }

  search() { void this.load(0); }

  clear() {
    this.date.set('');
    this.areaId.set('');
    this.status.set('');
    void this.load(0);
  }

  async open(id: string) {
    this.error.set('');
    this.feedback.set('');
    this.busy.set(true);
    try {
      this.show(await this.api.get<BookingDetail>(BASE + id));
    } catch (e) {
      this.error.set(message(e, 'Không mở được đơn.'));
    } finally {
      this.busy.set(false);
    }
  }

  private show(detail: BookingDetail) {
    this.detail.set(detail);
    this.reassignReason.set('');
    this.cancelReason.set('');
    this.collected.set(detail.booking.priceVnd);
  }

  preset(text: string) {
    this.reassignReason.set(text === 'Lý do khác' ? '' : text);
  }

  private async act(path: string, body: unknown, done: string, id: string) {
    if (this.busy()) return;
    this.busy.set(true);
    this.error.set('');
    this.feedback.set('');
    try {
      this.show(await this.api.mutate<BookingDetail>('POST', BASE + id + path, body));
      this.feedback.set(done);
    } catch (e) {
      this.error.set(message(e, 'Không thực hiện được thao tác.'));
      // The order may have changed elsewhere. Reload it so the choices on screen stay accurate.
      try { this.show(await this.api.get<BookingDetail>(BASE + id)); } catch { /* keep the previous view */ }
    } finally {
      this.busy.set(false);
    }
    await this.load();
  }

  assign(id: string, technicianId: string, name: string) {
    return this.act('/assign', { technicianId }, `Đã phân công ${name}.`, id);
  }

  reassign(id: string, technicianId: string, name: string) {
    const reason = this.reassignReason().trim();
    if (!reason) return Promise.resolve();
    return this.act('/reassign', { technicianId, reason }, `Đã đổi sang ${name}.`, id);
  }

  advance(id: string, status: BookingStatus, done: string) {
    return this.act('/status', { status }, done, id);
  }

  cancel(id: string) {
    const reason = this.cancelReason().trim();
    if (!reason) return Promise.resolve();
    return this.act('/status', { status: 'CANCELLED', reason }, 'Đã hủy đơn.', id);
  }

  collect(id: string) {
    const amount = this.collected();
    if (!Number.isInteger(amount) || amount < 0) return Promise.resolve();
    return this.act('/payment', { amountVnd: amount }, 'Đã ghi nhận tiền thu.', id);
  }
}

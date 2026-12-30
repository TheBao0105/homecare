import { CurrencyPipe } from '@angular/common';
import { HttpParams } from '@angular/common/http';
import { Component, inject, signal } from '@angular/core';
import { RouterLink } from '@angular/router';
import { HomeCareApi, message } from '../../core/api';
import { onBookingCompleted } from '../../core/booking-completions';
import { BookingPage, BookingStatus, STATUS_LABEL, slot } from './booking-shared';
import { StatusBadge } from './status-badge';

const FILTERS: { value: BookingStatus | ''; label: string }[] = [
  { value: '', label: 'Tất cả' },
  ...(Object.keys(STATUS_LABEL) as BookingStatus[]).map(value => ({ value, label: STATUS_LABEL[value] })),
];

/** Lịch sử đặt lịch của khách, lọc theo trạng thái và phân trang. */
@Component({
  imports: [CurrencyPipe, RouterLink, StatusBadge],
  templateUrl: './my-bookings.html',
  styleUrl: './my-bookings.css',
})
export class MyBookingsPage {
  private readonly api = inject(HomeCareApi);
  readonly filters = FILTERS;
  readonly slot = slot;
  readonly status = signal<BookingStatus | ''>('');
  readonly page = signal<BookingPage | null>(null);
  readonly error = signal('');
  private version = 0;
  private requestedPage = 0;

  constructor() {
    onBookingCompleted(() => void this.go(this.requestedPage));
    void this.go(0);
  }

  filter(status: BookingStatus | '') {
    this.status.set(status);
    void this.go(0);
  }

  pages(result: BookingPage) {
    return Math.max(1, Math.ceil(result.total / result.size));
  }

  async go(page: number) {
    const version = ++this.version;
    this.requestedPage = page;
    this.error.set('');
    const params = new HttpParams().set('status', this.status()).set('page', page).set('size', 10);
    try {
      const result = await this.api.get<BookingPage>('/bookings?' + params.toString());
      if (version !== this.version) return;
      const last = this.pages(result) - 1;
      if (page > last) return void this.go(last);
      this.page.set(result);
    } catch (error) {
      if (version === this.version) this.error.set(message(error, 'Không tải được lịch hẹn.'));
    }
  }
}

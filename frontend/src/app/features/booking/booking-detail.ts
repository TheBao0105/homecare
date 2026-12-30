import { CurrencyPipe } from '@angular/common';
import { Component, DestroyRef, inject, signal } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { FormsModule } from '@angular/forms';
import { ActivatedRoute, RouterLink } from '@angular/router';
import { combineLatest, distinctUntilChanged, map } from 'rxjs';
import { Aftercare } from './aftercare';
import { WorkPhotos } from './work-photos';
import { VisitPicker } from './visit-picker';
import { Quotes } from './quotes';
import { HomeCareApi, message } from '../../core/api';
import { onBookingCompleted } from '../../core/booking-completions';
import { BookingDetail, slot } from './booking-shared';
import { StatusBadge } from './status-badge';
import { BookingHistory } from './booking-history';

@Component({
  imports: [CurrencyPipe, FormsModule, RouterLink, StatusBadge, BookingHistory, Aftercare, WorkPhotos, VisitPicker, Quotes],
  templateUrl: './booking-detail.html',
  styleUrl: './booking-detail.css',
})
export class BookingDetailPage {
  private readonly api = inject(HomeCareApi);
  readonly slot = slot;
  readonly detail = signal<BookingDetail | null>(null);
  readonly error = signal('');
  readonly feedback = signal('');
  readonly busy = signal(false);
  readonly created = signal(false);
  reason = '';
  private version = 0;

  constructor() {
    const route = inject(ActivatedRoute);
    inject(DestroyRef).onDestroy(() => this.version++);
    onBookingCompleted(id => {
      const current = route.snapshot.paramMap.get('id');
      if (current && (!id || id === current) && this.detail()?.booking.status !== 'COMPLETED') {
        void this.load(current, true);
      }
    });
    combineLatest([route.paramMap, route.queryParamMap]).pipe(
      map(() => route.snapshot.paramMap.get('id')! + '/' + (route.snapshot.queryParamMap.get('notice') ?? '')),
      distinctUntilChanged(), takeUntilDestroyed(),
    ).subscribe(() => {
      this.created.set(route.snapshot.queryParamMap.has('moi'));
      void this.load(route.snapshot.paramMap.get('id')!);
    });
  }

  moved(result: BookingDetail) {
    if (result.booking.id !== this.detail()?.booking.id) return;
    this.created.set(false);
    this.detail.set(result);
    this.feedback.set('Đã chuyển lịch sang ' + slot(result.booking) + '.');
    this.error.set('');
  }

  async refresh(id: string) {
    await this.load(id);
    if (this.detail()?.booking.id === id) this.error.set('Lịch đã thay đổi. Vui lòng kiểm tra thông tin vừa cập nhật.');
  }

  private async load(id: string, background = false) {
    const version = ++this.version;
    if (!background) {
      this.detail.set(null);
      this.error.set('');
      this.feedback.set('');
    }
    try {
      const detail = await this.api.get<BookingDetail>('/bookings/' + id);
      if (version !== this.version) return;
      if (background && this.detail() && detail.booking.status !== 'COMPLETED') return;
      this.error.set('');
      this.feedback.set('');
      this.detail.set(detail);
    } catch (error) {
      if (version === this.version) this.error.set(message(error, 'Không tải được lịch hẹn.'));
    }
  }

  async cancel(id: string) {
    if (this.busy()) return;
    this.busy.set(true);
    this.error.set('');
    this.created.set(false);
    try {
      this.detail.set(await this.api.mutate<BookingDetail>('POST', `/bookings/${id}/cancel`, { reason: this.reason.trim() }));
      this.feedback.set('Đã hủy lịch hẹn.');
      this.reason = '';
    } catch (error) {
      this.error.set(message(error, 'Không hủy được lịch hẹn.'));
      const latest = await this.api.get<BookingDetail>('/bookings/' + id).catch(() => null);
      if (latest) this.detail.set(latest);
    } finally {
      this.busy.set(false);
    }
  }
}

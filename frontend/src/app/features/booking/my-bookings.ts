import { CurrencyPipe } from '@angular/common';
import { HttpParams } from '@angular/common/http';
import { Component, DestroyRef, inject, signal } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { FormsModule } from '@angular/forms';
import { ActivatedRoute, RouterLink } from '@angular/router';
import { HomeCareApi, message } from '../../core/api';
import {
  BookingDetail, BookingHistory, BookingPage, BookingStatus, STATUS_LABEL, StatusBadge, slot,
} from './booking-shared';

const FILTERS: { value: BookingStatus | ''; label: string }[] = [
  { value: '', label: 'Tất cả' },
  ...(Object.keys(STATUS_LABEL) as BookingStatus[]).map(value => ({ value, label: STATUS_LABEL[value] })),
];

/** Lịch sử đặt lịch của khách, lọc theo trạng thái và phân trang. */
@Component({
  imports: [CurrencyPipe, RouterLink, StatusBadge],
  template: `
    <div class="section-heading">
      <h1>Lịch hẹn của tôi</h1>
      <a class="button button-gold" routerLink="/dich-vu">Đặt lịch mới</a>
    </div>
    <div class="tabs" role="group" aria-label="Lọc theo trạng thái">
      @for (f of filters; track f.value) {
        <button type="button" [attr.aria-pressed]="status() === f.value" (click)="filter(f.value)">{{ f.label }}</button>
      }
    </div>
    @if (error()) { <p class="notice error" role="alert">{{ error() }}</p> }
    <section class="panel">
      @if (page(); as result) {
        <ul class="items">
          @for (b of result.items; track b.id) {
            <li>
              <div>
                <strong>{{ b.serviceName }}</strong> <hc-booking-status [status]="b.status" />
                <p>{{ slot(b) }} · {{ b.addressLabel }}, {{ b.streetAddress }}</p>
                <p>{{ b.priceVnd | currency:'VND':'symbol':'1.0-0' }} / {{ b.unit }}
                  @if (b.technician) { · Kỹ thuật viên {{ b.technician.fullName }} }</p>
              </div>
              <a class="button button-outline" [routerLink]="['/lich-hen', b.id]">Chi tiết</a>
            </li>
          } @empty {
            <li>Chưa có lịch hẹn nào{{ status() ? ' ở trạng thái này' : '' }}.</li>
          }
        </ul>
        @if (result.total > result.size) {
          <div class="actions">
            <button class="button button-outline" type="button" [disabled]="result.page === 0" (click)="go(result.page - 1)">Trang trước</button>
            <span class="muted">Trang {{ result.page + 1 }}/{{ pages(result) }}</span>
            <button class="button button-outline" type="button" [disabled]="result.page + 1 >= pages(result)" (click)="go(result.page + 1)">Trang sau</button>
          </div>
        }
      } @else if (!error()) {
        <p role="status">Đang tải lịch hẹn…</p>
      }
    </section>
  `,
})
export class MyBookingsPage {
  private readonly api = inject(HomeCareApi);
  readonly filters = FILTERS;
  readonly slot = slot;
  readonly status = signal<BookingStatus | ''>('');
  readonly page = signal<BookingPage | null>(null);
  readonly error = signal('');
  private version = 0;

  constructor() {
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
    this.error.set('');
    const params = new HttpParams().set('status', this.status()).set('page', page).set('size', 10);
    try {
      const result = await this.api.get<BookingPage>('/bookings?' + params.toString());
      if (version === this.version) this.page.set(result);
    } catch (error) {
      if (version === this.version) this.error.set(message(error, 'Không tải được lịch hẹn.'));
    }
  }
}

/** Chi tiết một đơn: thông tin đã chốt, kỹ thuật viên, kết quả, lịch sử xử lý và hủy khi đủ điều kiện. */
@Component({
  imports: [CurrencyPipe, FormsModule, RouterLink, StatusBadge, BookingHistory],
  template: `
    <a class="text-link" routerLink="/lich-hen">← Lịch hẹn của tôi</a>
    <section class="panel detail">
      @if (created()) {
        <p class="notice success" role="status">Đã gửi yêu cầu đặt lịch. HomeCare sẽ xác nhận và phân công kỹ thuật viên.</p>
      }
      @if (feedback()) { <p class="notice success" role="status">{{ feedback() }}</p> }
      @if (error()) { <p class="notice error" role="alert">{{ error() }}</p> }
      @if (detail(); as d) {
        <div class="section-heading">
          <h1>{{ d.booking.serviceName }}</h1>
          <hc-booking-status [status]="d.booking.status" />
        </div>
        <dl class="facts">
          <dt>Thời gian</dt><dd>{{ slot(d.booking) }}</dd>
          <dt>Địa chỉ</dt><dd>{{ d.booking.addressLabel }} · {{ d.booking.streetAddress }} · {{ d.booking.areaName }}</dd>
          <dt>Giá đã chốt</dt>
          <dd>{{ d.booking.priceVnd | currency:'VND':'symbol':'1.0-0' }} / {{ d.booking.unit }} · {{ d.booking.durationMinutes }} phút</dd>
          <dt>Kỹ thuật viên</dt>
          <dd>{{ d.booking.technician ? d.booking.technician.fullName + (d.booking.technician.phone ? ' · ' + d.booking.technician.phone : '') : 'Đang chờ phân công' }}</dd>
          @if (d.booking.customerNote) { <dt>Ghi chú</dt><dd>{{ d.booking.customerNote }}</dd> }
          @if (d.booking.resultNote) { <dt>Kết quả</dt><dd>{{ d.booking.resultNote }}</dd> }
        </dl>
        <h2>Lịch sử xử lý</h2>
        <hc-booking-history [events]="d.history" />
        @if (d.customerMayCancel) {
          <details class="cancel">
            <summary>Hủy lịch hẹn</summary>
            <form (ngSubmit)="cancel(d.booking.id)">
              <label>Lý do hủy <small>Không bắt buộc</small>
                <textarea name="reason" rows="2" maxlength="500" [(ngModel)]="reason"></textarea>
              </label>
              <button class="button button-danger" type="submit" [disabled]="busy()">
                {{ busy() ? 'Đang hủy…' : 'Xác nhận hủy' }}
              </button>
            </form>
          </details>
        } @else if (d.booking.status === 'CONFIRMED') {
          <p class="notice">Lịch hẹn đã sát giờ nên không thể tự hủy. Vui lòng liên hệ HomeCare nếu cần thay đổi.</p>
        }
      } @else if (!error()) {
        <p role="status">Đang tải lịch hẹn…</p>
      }
    </section>
  `,
  styles: `
    .facts { display: grid; grid-template-columns: max-content 1fr; gap: .55rem 1.2rem; margin: 0 0 1.5rem; }
    dt { font-weight: 600; color: var(--muted); }
    dd { margin: 0; }
    .cancel { margin-top: 1.5rem; border-top: 1px solid var(--line); padding-top: 1rem; }
    summary { cursor: pointer; font-weight: 600; color: #972d24; margin-bottom: 1rem; }
    @media (max-width: 490px) { .facts { grid-template-columns: 1fr; } dd { margin-bottom: .4rem; } }
  `,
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
    route.paramMap.pipe(takeUntilDestroyed()).subscribe(params => {
      this.created.set(route.snapshot.queryParamMap.has('moi'));
      void this.load(params.get('id')!);
    });
  }

  private async load(id: string) {
    const version = ++this.version;
    this.detail.set(null);
    this.error.set('');
    this.feedback.set('');
    try {
      const detail = await this.api.get<BookingDetail>('/bookings/' + id);
      if (version === this.version) this.detail.set(detail);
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

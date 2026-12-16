import { CurrencyPipe } from '@angular/common';
import { Component, inject, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { ActivatedRoute, Router, RouterLink } from '@angular/router';
import { Address, HomeCareApi, Offering, message } from '../../core/api';
import { HttpErrorResponse } from '@angular/common/http';

/** Step after the address is confirmed: pick a time, add a note and create the order. */
@Component({
  selector: 'hc-booking-time',
  imports: [CurrencyPipe, FormsModule, RouterLink],
  template: `
    <h1>Chọn giờ hẹn</h1>
    @if (error()) { <p class="notice error" role="alert">{{ error() }}</p> }
    @if (offer(); as service) {
      <section class="panel editor">
        <h2>{{ service.name }}</h2>
        <p class="muted">{{ service.priceVnd | currency:'VND':'symbol':'1.0-0' }} / {{ service.unit }} · {{ service.durationMinutes }} phút</p>
        @if (address(); as place) { <p>Địa chỉ: {{ place.streetAddress }} · {{ place.areaName }}</p> }
        <form (ngSubmit)="submit()">
          <label>Ngày giờ bắt đầu
            <input type="datetime-local" name="startsAt" step="900" [min]="min" required
              [ngModel]="startsAt()" (ngModelChange)="startsAt.set($event)">
          </label>
          <label>Ghi chú cho kỹ thuật viên (không bắt buộc)
            <textarea name="note" rows="3" maxlength="500" [ngModel]="note()" (ngModelChange)="note.set($event)"></textarea>
          </label>
          <div class="actions">
            <button type="submit" class="button button-gold" [disabled]="busy() || !startsAt()">Gửi yêu cầu đặt lịch</button>
            <a class="button button-outline" routerLink="/dich-vu">Quay lại</a>
          </div>
        </form>
      </section>
    }
  `,
})
export class BookingTimePage {
  private readonly api = inject(HomeCareApi);
  private readonly router = inject(Router);
  private readonly query = inject(ActivatedRoute).snapshot.queryParamMap;
  readonly offer = signal<Offering | null>(null);
  readonly address = signal<Address | null>(null);
  readonly error = signal('');
  readonly busy = signal(false);
  readonly startsAt = signal('');
  readonly note = signal('');
  readonly min = new Date(Date.now() + 3_600_000 - new Date().getTimezoneOffset() * 60_000).toISOString().slice(0, 16);

  constructor() { void this.load(); }

  private async load() {
    const serviceId = this.query.get('serviceId');
    const addressId = this.query.get('addressId');
    if (!serviceId || !addressId) {
      this.error.set('Thiếu dịch vụ hoặc địa chỉ. Hãy chọn lại từ trang dịch vụ.');
      return;
    }
    try {
      const [offer, address] = await Promise.all([
        this.api.get<Offering>('/services/' + serviceId), this.api.get<Address>('/account/addresses/' + addressId)]);
      this.offer.set(offer);
      this.address.set(address);
    } catch (e) { this.error.set(message(e, 'Không tải được thông tin đặt lịch.')); }
  }

  async submit() {
    const service = this.offer();
    if (!service || this.busy() || !this.startsAt()) return;
    this.busy.set(true);
    this.error.set('');
    try {
      await this.api.mutate('POST', '/account/bookings', {
        serviceId: service.id, addressId: this.query.get('addressId'),
        revision: Number(this.query.get('revision') ?? service.revision),
        startsAt: this.startsAt(), note: this.note().trim() || null,
      });
      await this.router.navigateByUrl('/don-cua-toi');
    } catch (e) {
      this.error.set(message(e, 'Không tạo được đơn. Kiểm tra giờ hẹn rồi thử lại.'));
      if (e instanceof HttpErrorResponse && e.error?.service) this.offer.set(e.error.service);
    } finally { this.busy.set(false); }
  }
}

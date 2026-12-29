import { Component, computed, inject, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { ActivatedRoute, Router, RouterLink } from '@angular/router';
import { Address, HomeCareApi, Offering, message } from '../../core/api';
import { ServiceFacts } from '../catalog/catalog';
import { BookingDetail, BookingRequest, BookingRules, changedService } from './booking-shared';

const ZONE = 'Asia/Ho_Chi_Minh';

/** Ngày và giờ hiện tại tại Việt Nam dạng "YYYY-MM-DD" và số phút trong ngày. */
function vietnamNow(now = new Date()) {
  const day = now.toLocaleDateString('sv-SE', { timeZone: ZONE });
  const [h, m] = now.toLocaleTimeString('en-GB', { timeZone: ZONE, hour12: false }).split(':').map(Number);
  return { day, minutes: (h % 24) * 60 + m };
}

function addDays(day: string, days: number) {
  const date = new Date(day + 'T00:00:00Z');
  date.setUTCDate(date.getUTCDate() + days);
  return date.toISOString().slice(0, 10);
}

const toMinutes = (time: string) => Number(time.slice(0, 2)) * 60 + Number(time.slice(3, 5));
const toTime = (minutes: number) =>
  `${String(Math.floor(minutes / 60)).padStart(2, '0')}:${String(minutes % 60).padStart(2, '0')}`;

/**
 * Màn hình chọn giờ của TV2. Trang /dat-lich/:id của TV1 chuyển tới đây kèm serviceId, addressId và revision
 * sau khi khách xác nhận địa chỉ (biến HOMECARE_BOOKING_PATH).
 */
@Component({
  imports: [FormsModule, RouterLink, ServiceFacts],
  template: `
    <a class="text-link" routerLink="/dich-vu">← Danh mục dịch vụ</a>
    <section class="panel detail">
      <h1>Chọn ngày giờ</h1>
      @if (error()) { <p class="notice error" role="alert">{{ error() }}</p> }
      @if (offer(); as service) {
        @if (address(); as place) {
          <h2>{{ service.name }}</h2>
          <hc-service-facts [offer]="service" />
          @if (priceUpdated()) {
            <p class="notice" role="status">Giá hoặc thời lượng vừa được cập nhật. Vui lòng xem lại trước khi gửi.</p>
          }
          <p><strong>Địa chỉ:</strong> {{ place.label }} · {{ place.streetAddress }} · {{ place.areaName }}</p>
          <form (ngSubmit)="submit()">
            <div class="field-row">
              <label>Ngày hẹn
                <input type="date" name="date" required [min]="minDate()" [max]="maxDate()"
                       [ngModel]="date()" (ngModelChange)="pickDate($event)">
              </label>
              <label>Giờ bắt đầu
                <select name="time" required [(ngModel)]="time" [disabled]="!slots().length">
                  @for (t of slots(); track t) { <option [value]="t">{{ t }}</option> }
                </select>
              </label>
            </div>
            @if (date() && !slots().length) {
              <p class="notice">Ngày này không còn khung giờ nhận đặt. Vui lòng chọn ngày khác.</p>
            }
            @if (rules(); as r) {
              <p class="muted">
                @if (time) { Dự kiến hoàn thành lúc {{ ends() }}. }
                Nhận đặt trong khung {{ r.openTime.slice(0, 5) }}–{{ r.closeTime.slice(0, 5) }},
                trước giờ hẹn ít nhất {{ hours(r.leadMinutes) }}.
              </p>
            }
            <label>Ghi chú cho kỹ thuật viên <small>Không bắt buộc, tối đa 500 ký tự</small>
              <textarea name="note" rows="3" maxlength="500" [(ngModel)]="note"
                        placeholder="Ví dụ: máy lạnh phòng ngủ tầng 2, gọi trước khi đến"></textarea>
            </label>
            <div class="actions">
              <button class="button button-gold" type="submit" [disabled]="busy() || !time">
                {{ busy() ? 'Đang gửi…' : 'Gửi yêu cầu đặt lịch' }}
              </button>
              <a class="button button-outline" [routerLink]="['/dat-lich', service.id]"
                 [queryParams]="{ address: place.id }">Đổi địa chỉ</a>
            </div>
          </form>
        }
      } @else if (!error()) {
        <p class="notice" role="status">Đang tải dịch vụ và địa chỉ…</p>
      }
    </section>
  `,
})
export class NewBookingPage {
  private readonly api = inject(HomeCareApi);
  private readonly router = inject(Router);
  readonly offer = signal<Offering | null>(null);
  readonly address = signal<Address | null>(null);
  readonly rules = signal<BookingRules | null>(null);
  readonly error = signal('');
  readonly busy = signal(false);
  readonly priceUpdated = signal(false);
  readonly date = signal('');
  readonly now = signal(vietnamNow());
  time = '';
  note = '';

  readonly minDate = computed(() => this.now().day);
  readonly maxDate = computed(() => addDays(this.now().day, this.rules()?.horizonDays ?? 60));

  readonly slots = computed(() => this.slotsFor(this.date()));

  /** Các giờ bắt đầu hợp lệ: trong giờ phục vụ, đủ thời lượng và cách hiện tại ít nhất leadMinutes. */
  slotsFor(day: string): string[] {
    const rules = this.rules();
    const service = this.offer();
    if (!rules || !service || !day || day < this.minDate() || day > this.maxDate()) return [];
    const { day: today, minutes } = this.now();
    const earliest = day === today ? minutes + rules.leadMinutes
      : day === addDays(today, 1) ? minutes + rules.leadMinutes - 1440 : 0;
    const result: string[] = [];
    for (let t = toMinutes(rules.openTime); t + service.durationMinutes <= toMinutes(rules.closeTime); t += rules.slotMinutes) {
      if (t >= earliest) result.push(toTime(t));
    }
    return result;
  }

  constructor() {
    const query = inject(ActivatedRoute).snapshot.queryParamMap;
    const serviceId = query.get('serviceId');
    const addressId = query.get('addressId');
    const revision = Number(query.get('revision'));
    if (!serviceId || !addressId) {
      this.error.set('Vui lòng chọn dịch vụ và địa chỉ trước khi chọn giờ.');
      return;
    }
    void this.load(serviceId, addressId, revision);
  }

  hours(minutes: number) {
    return minutes % 60 === 0 ? `${minutes / 60} giờ` : `${minutes} phút`;
  }

  pickDate(day: string) {
    this.date.set(day);
    this.now.set(vietnamNow());
    if (!this.slots().includes(this.time)) this.time = this.slots()[0] ?? '';
  }

  ends() {
    const service = this.offer();
    return service && this.time ? toTime(toMinutes(this.time) + service.durationMinutes) : '';
  }

  private async load(serviceId: string, addressId: string, revision: number) {
    try {
      const [offer, addresses, rules] = await Promise.all([
        this.api.get<Offering>('/services/' + serviceId),
        this.api.get<Address[]>('/account/addresses'),
        this.api.get<BookingRules>('/bookings/rules'),
      ]);
      const address = addresses.find(a => a.id === addressId);
      if (!address || !address.serviceable) {
        this.error.set('Địa chỉ không còn trong sổ địa chỉ hoặc chưa được phục vụ. Vui lòng chọn lại địa chỉ.');
        return;
      }
      this.rules.set(rules);
      this.address.set(address);
      this.offer.set(offer);
      this.priceUpdated.set(Number.isFinite(revision) && offer.revision !== revision);
      // Mở sẵn ngày gần nhất còn khung giờ trống.
      const days = [0, 1, 2].map(n => addDays(this.minDate(), n));
      this.pickDate(days.find(day => this.slotsFor(day).length > 0) ?? this.minDate());
    } catch (error) {
      this.error.set(message(error, 'Không tải được dịch vụ. Dịch vụ có thể đã ngừng nhận đặt.'));
    }
  }

  async submit() {
    const service = this.offer();
    const address = this.address();
    if (!service || !address || !this.time || this.busy()) return;
    this.busy.set(true);
    this.error.set('');
    const request: BookingRequest = {
      serviceId: service.id, addressId: address.id, revision: service.revision,
      startsAt: `${this.date()}T${this.time}:00`, note: this.note.trim(),
    };
    try {
      const created = await this.api.mutate<BookingDetail>('POST', '/bookings', request);
      await this.router.navigate(['/lich-hen', created.booking.id], { queryParams: { moi: 1 } });
    } catch (error) {
      const updated = changedService(error);
      if (updated) {
        this.offer.set(updated);
        this.priceUpdated.set(true);
        this.pickDate(this.date());
      }
      this.error.set(message(error, 'Không gửi được yêu cầu đặt lịch.'));
    } finally {
      this.busy.set(false);
    }
  }
}

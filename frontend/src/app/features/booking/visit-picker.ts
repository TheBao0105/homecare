import { HttpErrorResponse } from '@angular/common/http';
import { Component, inject, input, output, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { Router } from '@angular/router';
import { HomeCareApi, message } from '../../core/api';
import { addDays, dayOf, timeOf, todayVN } from '../../core/booking';
import { AvailableDay, Booking, BookingDetail, BookingRules, Slot, slot } from './booking-shared';

@Component({
  selector: 'hc-visit-picker',
  imports: [FormsModule],
  templateUrl: './visit-picker.html',
  styleUrl: './visit-picker.css',
})
export class VisitPicker {
  private readonly api = inject(HomeCareApi);
  private readonly router = inject(Router);
  readonly booking = input.required<Booking>();
  readonly purpose = input.required<'RESCHEDULE' | 'REPAIR' | 'REWORK'>();
  readonly version = input<number>();
  readonly approvedVnd = input<number | null>();
  readonly complaintId = input<string>();
  readonly changed = output<BookingDetail>();
  readonly reload = output<void>();
  readonly title = { RESCHEDULE: 'Đổi lịch', REPAIR: 'Đặt lịch sửa chữa', REWORK: 'Đặt lịch làm lại miễn phí' };
  readonly slot = slot;
  readonly dayOf = dayOf;
  readonly timeOf = timeOf;
  readonly min = todayVN();
  readonly max = signal(addDays(this.min, 60));
  readonly date = signal('');
  readonly slots = signal<Slot[]>([]);
  readonly selected = signal('');
  readonly open = signal(false);
  readonly loading = signal(false);
  readonly saving = signal(false);
  readonly error = signal('');
  private request = 0;
  reason = '';

  async show() {
    this.open.set(true);
    const date = this.booking().startsAt.slice(0, 10);
    this.loading.set(true);
    const request = ++this.request;
    try {
      const rules = await this.api.get<BookingRules>('/bookings/rules');
      if (request !== this.request) return;
      this.max.set(addDays(this.min, rules.horizonDays));
      await this.load(this.purpose() === 'RESCHEDULE' && date >= this.min && date <= this.max()
        ? date : rules.horizonDays > 0 ? addDays(this.min, 1) : this.min);
    } catch (e) {
      if (request === this.request) {
        this.error.set(message(e, 'Chưa lấy được thời hạn đặt lịch.'));
        this.loading.set(false);
      }
    }
  }

  close() { this.request++; this.open.set(false); this.error.set(''); this.selected.set(''); }

  async load(date: string, keepError = false) {
    const request = ++this.request;
    this.date.set(date);
    this.slots.set([]);
    this.selected.set('');
    this.loading.set(false);
    if (!keepError) this.error.set('');
    if (!date || date < this.min || date > this.max()) return;
    this.loading.set(true);
    try {
      const booking = this.booking();
      const data = await this.api.get<AvailableDay>(`/bookings/${booking.id}/availability?date=${date}&purpose=${this.purpose()}`);
      if (request === this.request) {
        this.slots.set(data.slots.filter(t => this.purpose() !== 'RESCHEDULE' ||
          t.startsAt.slice(0, 16) !== booking.startsAt.slice(0, 16)));
      }
    } catch (e) {
      if (request === this.request) this.error.set(message(e, 'Không tải được lịch trống.'));
    } finally {
      if (request === this.request) this.loading.set(false);
    }
  }

  async save() {
    const startsAt = this.selected();
    if (!this.slots().some(t => t.startsAt === startsAt) || this.saving()) return;
    const path = '/bookings/' + this.booking().id;
    this.error.set('');
    this.saving.set(true);
    try {
      if (this.purpose() === 'RESCHEDULE') {
        const detail = await this.api.mutate<BookingDetail>('POST', path + '/reschedule',
          { startsAt, expectedRevision: this.booking().revision, reason: this.reason.trim() });
        this.close();
        this.reason = '';
        this.changed.emit(detail);
      } else {
        const repair = this.purpose() === 'REPAIR';
        const linked = await this.api.mutate<{ id: string }>('POST', path + (repair ? '/repair-booking' : '/rework'),
          repair ? { startsAt, version: this.version() } : { startsAt, complaintId: this.complaintId() });
        await this.router.navigate(repair && this.approvedVnd()
          ? ['/don-cua-toi', linked.id, 'thanh-toan'] : ['/lich-hen', linked.id],
          { queryParams: { moi: 1 } });
      }
    } catch (e) {
      this.error.set(message(e, 'Không lưu được lịch hẹn.'));
      if (e instanceof HttpErrorResponse && e.status === 409) {
        if (['STALE_BOOKING', 'STALE_QUOTE', 'CANNOT_RESCHEDULE'].includes(e.error?.code)) this.reload.emit();
        else await this.load(this.date(), true);
      }
    } finally {
      this.saving.set(false);
    }
  }
}

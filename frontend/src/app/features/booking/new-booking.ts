import { Component, DestroyRef, computed, inject, signal, viewChild } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { combineLatest, distinctUntilChanged, map } from 'rxjs';
import { HttpErrorResponse } from '@angular/common/http';
import { PhotoPicker } from './photo-picker';
import { FormsModule } from '@angular/forms';
import { ActivatedRoute, Router, RouterLink } from '@angular/router';
import { Address, HomeCareApi, Offering, message } from '../../core/api';
import { addDays, timeOf, todayVN } from '../../core/booking';
import { AddressForm } from '../account/address-form';
import { ServiceFacts } from '../catalog/service-facts';
import { AvailableDay, BookingDetail, BookingRequest, BookingRules, changedService } from './booking-shared';

const toMinutes = (time: string) => Number(time.slice(0, 2)) * 60 + Number(time.slice(3, 5));
const toTime = (minutes: number) =>
  `${String(Math.floor(minutes / 60)).padStart(2, '0')}:${String(minutes % 60).padStart(2, '0')}`;

@Component({
  imports: [FormsModule, RouterLink, ServiceFacts, PhotoPicker, AddressForm],
  templateUrl: './new-booking.html',
  styleUrl: './new-booking.css',
})
export class NewBookingPage {
  private readonly api = inject(HomeCareApi);
  private readonly router = inject(Router);
  readonly offer = signal<Offering | null>(null);
  readonly addresses = signal<Address[]>([]);
  readonly addingAddress = signal(false);
  readonly address = signal<Address | null>(null);
  readonly createdId = signal('');
  private version = 0;
  readonly rules = signal<BookingRules | null>(null);
  readonly error = signal('');
  readonly busy = signal(false);
  readonly priceUpdated = signal(false);
  readonly date = signal('');
  readonly images = viewChild(PhotoPicker);
  readonly slots = signal<string[]>([]);
  readonly loadingSlots = signal(false);
  readonly slotError = signal('');
  private sequence = 0;
  time = '';
  note = '';

  readonly minDate = signal(todayVN());
  readonly maxDate = computed(() => addDays(this.minDate(), this.rules()?.horizonDays ?? 60));

  constructor() {
    const route = inject(ActivatedRoute);
    inject(DestroyRef).onDestroy(() => { this.version++; this.sequence++; });
    // Both the catalog and legacy booking links open this form.
    combineLatest([route.paramMap, route.queryParamMap]).pipe(
      map(() => route.snapshot),
      distinctUntilChanged(),
      takeUntilDestroyed(),
    ).subscribe(snapshot => {
      const query = snapshot.queryParamMap;
      void this.load(snapshot.paramMap.get('id') ?? query.get('serviceId'),
        query.get('address') ?? query.get('addressId'), query.get('revision'));
    });
  }

  addressSaved(address: Address) {
    this.addingAddress.set(false);
    this.error.set('');
    this.addresses.update(list => [...list, address]);
    this.address.set(address);
    void this.pickDate(this.date() || todayVN(), this.date() ? 0 : 2);
  }

  chooseAddress(id: string) {
    if (this.busy()) return;
    this.address.set(this.addresses().find(a => a.id === id && a.serviceable) ?? null);
    void this.pickDate(this.date() || todayVN());
  }

  hours(minutes: number) {
    return minutes % 60 === 0 ? `${minutes / 60} giờ` : `${minutes} phút`;
  }

  async pickDate(day: string, lookAhead = 0) {
    const version = ++this.sequence;
    this.minDate.set(todayVN());
    this.date.set(day);
    this.slots.set([]);
    this.time = '';
    this.slotError.set('');
    this.loadingSlots.set(false);
    const service = this.offer();
    const place = this.address();
    if (!service || !place || !day || day < this.minDate() || day > this.maxDate()) return;
    this.loadingSlots.set(true);
    try {
      const params = new URLSearchParams({ serviceId: service.id, addressId: place.id, date: day });
      const result = await this.api.get<AvailableDay>('/bookings/availability?' + params);
      if (version !== this.sequence) return;
      if (!result.slots.length && lookAhead > 0 && day < this.maxDate()) {
        return void this.pickDate(addDays(day, 1), lookAhead - 1);
      }
      this.slots.set(result.slots.map(t => timeOf(t.startsAt)));
    } catch (e) {
      if (version === this.sequence) this.slotError.set(message(e, 'Không kiểm tra được lịch làm việc.'));
    } finally {
      if (version === this.sequence) this.loadingSlots.set(false);
    }
  }

  get timeAvailable() {
    return this.slots().includes(this.time);
  }

  ends() {
    const service = this.offer();
    return service && this.time ? toTime(toMinutes(this.time) + service.durationMinutes) : '';
  }

  private async load(serviceId: string | null, addressId: string | null, revision: string | null) {
    const version = ++this.version;
    this.sequence++;
    this.offer.set(null);
    this.address.set(null);
    this.addresses.set([]);
    this.addingAddress.set(false);
    this.busy.set(false);
    this.error.set('');
    this.createdId.set('');
    this.note = '';
    this.time = '';
    this.slots.set([]);
    this.date.set('');
    if (!serviceId) {
      this.error.set('Vui lòng chọn dịch vụ trước khi đặt lịch.');
      return;
    }
    try {
      const [offer, addresses, rules] = await Promise.all([
        this.api.get<Offering>('/services/' + serviceId),
        this.api.get<Address[]>('/account/addresses'),
        this.api.get<BookingRules>('/bookings/rules'),
      ]);
      if (version !== this.version) return;
      const available = addresses.filter(a => a.serviceable);
      const selected = available.find(a => a.id === addressId);
      this.rules.set(rules);
      this.addresses.set(addresses);
      this.address.set(selected ?? available[0] ?? null);
      this.offer.set(offer);
      this.priceUpdated.set(revision !== null && offer.revision !== Number(revision));
      if (addressId && !selected && available.length) {
        this.error.set('Địa chỉ vừa chọn không còn khả dụng. Vui lòng kiểm tra lại địa chỉ bên dưới.');
      }
      if (this.address()) void this.pickDate(todayVN(), 2);
    } catch (error) {
      if (version === this.version) this.error.set(message(error, 'Không tải được thông tin đặt lịch.'));
    }
  }

  async submit() {
    const service = this.offer();
    const address = this.address();
    const version = this.version;
    if (this.createdId() || this.addingAddress() || !service || !address?.serviceable || !this.timeAvailable || this.busy()
        || this.loadingSlots() || this.images()?.ready() === false) return;
    this.busy.set(true);
    this.error.set('');
    const request: BookingRequest = {
      serviceId: service.id, addressId: address.id, revision: service.revision,
      startsAt: `${this.date()}T${this.time}:00`, note: this.note.trim(), attachmentIds: this.images()?.ids() ?? [],
    };
    try {
      const created = await this.api.mutate<BookingDetail>('POST', '/bookings', request);
      if (version !== this.version) return;
      const booking = created.booking;
      this.createdId.set(booking.id);
      await this.router.navigate(booking.priceVnd > 0
        ? ['/don-cua-toi', booking.id, 'thanh-toan'] : ['/lich-hen', booking.id],
        { queryParams: { moi: 1 }, replaceUrl: true });
    } catch (error) {
      if (version !== this.version || this.createdId()) return;
      const updated = changedService(error);
      if (updated) {
        this.offer.set(updated);
        this.priceUpdated.set(true);
      }
      if (error instanceof HttpErrorResponse && error.status === 409) void this.pickDate(this.date());
      this.error.set(message(error, 'Không gửi được yêu cầu đặt lịch.'));
    } finally {
      if (version === this.version) this.busy.set(false);
    }
  }
}

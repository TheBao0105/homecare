import { CurrencyPipe } from '@angular/common';
import { Component, Injector, afterNextRender, computed, effect, inject, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { ActivatedRoute, RouterLink } from '@angular/router';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { WorkPhotos } from '../booking/work-photos';
import { Quotes } from '../booking/quotes';
import { Coverage } from '../booking/coverage';
import { Warranty } from '../booking/aftercare-shared';
import { Area, HomeCareApi, message } from '../../core/api';
import { onBookingCompleted } from '../../core/booking-completions';
import {
  Booking, BookingDetail, BookingPage, BookingStatus, METHOD_LABEL, PAYMENT_LABEL, STATUS_LABEL, localStamp, slot, stamp,
} from '../../core/booking';

const BASE = '/admin/dispatch/bookings/';
const PAGE_SIZE = 10;
interface Attempts {
  enabled: boolean;
  attempts: {id:string; outcome:string; detail:string; createdMs:number}[];
}

@Component({
  selector: 'hc-dispatch',
  imports: [CurrencyPipe, FormsModule, RouterLink, WorkPhotos, Quotes, Coverage],
  templateUrl: './dispatch.html',
  styleUrl: './dispatch.css',
})
export class DispatchPage {
  private readonly api = inject(HomeCareApi);
  private readonly injector = inject(Injector);
  readonly statusLabel = STATUS_LABEL;
  readonly paymentLabel = PAYMENT_LABEL;
  readonly methodLabel = METHOD_LABEL;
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
  readonly status = signal<BookingStatus | ''>('ASSIGNED');
  readonly reassignReason = signal('');
  readonly cancelReason = signal('');
  readonly collected = signal<number | null>(null);
  readonly editingAmount = signal(false);
  readonly confirmingCash = signal(false);
  readonly paymentNotice = signal('');
  readonly validAmount = computed(() => {
    const amount = this.collected();
    return amount !== null && Number.isInteger(amount) && amount > 0 && amount <= 1_000_000_000;
  });
  readonly auto = signal<Attempts | null>(null);
  readonly warranty = signal<Warranty | null>(null);
  readonly needsDispatch = signal(false);
  readonly localStamp = localStamp;
  private extraVersion = 0;
  private listVersion = 0;
  private appliedFilters = new URLSearchParams();

  constructor() {
    // A completion can arrive while the dispatcher is opening or updating this order.
    const checkDetail = signal(false);
    onBookingCompleted(id => {
      void this.fetchList(true);
      if (!id || this.busy() || id === this.detail()?.booking.id) checkDetail.set(true);
    });
    effect(() => {
      if (!checkDetail() || this.busy()) return;
      checkDetail.set(false);
      const current = this.detail();
      if (current && current.booking.status !== 'CANCELLED' && (current.booking.status !== 'COMPLETED' || current.payment.status === 'UNPAID')) {
        void this.checkBooking(current);
      }
    });
    inject(ActivatedRoute).queryParamMap.pipe(takeUntilDestroyed()).subscribe(params => {
      const order = params.get('order');
      if (order) void this.open(encodeURIComponent(order));
    });
    void this.api.get<Area[]>('/admin/areas').then(rows => this.areas.set(rows)).catch(() => {});
    void this.load();
  }

  get lastPage() { return Math.max(0, Math.ceil(this.total() / PAGE_SIZE) - 1); }

  load(page = this.page()) {
    this.loading.set(true);
    this.error.set('');
    const params = new URLSearchParams({ page: String(page), size: String(PAGE_SIZE) });
    if (this.date()) params.set('date', this.date());
    if (this.areaId()) params.set('areaId', this.areaId());
    if (this.status()) params.set('status', this.status());
    if (this.needsDispatch()) params.set('needsDispatch', 'true');
    this.appliedFilters = params;
    return this.fetchList(false);
  }

  private async fetchList(background: boolean) {
    const version = ++this.listVersion;
    const params = this.appliedFilters;
    const page = Number(params.get('page'));
    try {
      const result = await this.api.get<BookingPage>(`${BASE.slice(0, -1)}?${params}`);
      if (version !== this.listVersion) return;
      this.total.set(result.total);
      if (page > this.lastPage) {
        params.set('page', String(this.lastPage));
        return void this.fetchList(background);
      }
      this.bookings.set(result.items);
      this.page.set(page);
    } catch (e) {
      if (version === this.listVersion && (!background || !this.error())) {
        this.error.set(message(e, 'Không tải được danh sách đơn.'));
      }
    } finally {
      if (version === this.listVersion) this.loading.set(false);
    }
  }

  private async checkBooking(current: BookingDetail) {
    try {
      const latest = await this.api.get<BookingDetail>(BASE + current.booking.id);
      if (this.detail() !== current) return;
      if (latest.booking.status === 'COMPLETED' && current.booking.status !== 'COMPLETED') {
        this.show(latest);
        this.feedback.set('Đã hoàn thành đơn.');
      } else if (latest.booking.cashRequested !== current.booking.cashRequested ||
                 latest.payment.status !== current.payment.status) {
        this.showPayment(latest);
      }
    } catch (e) {
      if (this.detail() === current) this.error.set(message(e, 'Không cập nhật được trạng thái đơn.'));
    }
  }

  search() { void this.load(0); }

  clear() {
    this.needsDispatch.set(false);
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
      const detail = await this.api.get<BookingDetail>(BASE + id);
      this.show(detail);
      if (window.innerWidth < 841) {
        afterNextRender(() => {
          if (this.detail()?.booking.id !== id) return;
          const payment = document.getElementById('order-payment');
          (payment ?? document.getElementById('detail-title'))?.scrollIntoView?.({ block: payment ? 'center' : 'start' });
        }, { injector: this.injector });
      }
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
    this.resetAmount();
    this.auto.set(null);
    this.warranty.set(null);
    const version = ++this.extraVersion;
    const path = '/admin/bookings/' + detail.booking.id;
    if (!detail.booking.workKind) return;
    this.api.get<Attempts>(path + '/auto-assign').then(result => {
      if (version === this.extraVersion) this.auto.set(result);
    }).catch(e => { if (version === this.extraVersion) this.error.set(message(e, 'Chưa tải được lịch sử tự phân công.')); });
    if (detail.booking.status === 'COMPLETED') {
      this.api.get<Warranty>(path + '/warranty').then(result => {
        if (version === this.extraVersion) this.warranty.set(result);
      }).catch(e => { if (version === this.extraVersion) this.error.set(message(e, 'Chưa tải được bảo hành.')); });
    }
  }

  private beginAction() {
    if (this.busy()) return false;
    this.busy.set(true);
    this.error.set('');
    this.feedback.set('');
    return true;
  }

  async retry(id: string) {
    if (!this.beginAction()) return;
    try {
      const result = await this.api.mutate<Attempts>('POST', '/admin/bookings/' + id + '/auto-assign');
      this.show(await this.api.get<BookingDetail>(BASE + id));
      this.feedback.set(result.attempts[0]?.detail ?? 'Đã kiểm tra phân công.');
      await this.load();
    } catch (e) {
      this.error.set(message(e, 'Không tự phân công được.'));
    } finally {
      this.busy.set(false);
    }
  }

  preset(text: string) {
    this.reassignReason.set(text === 'Lý do khác' ? '' : text);
  }

  private async act(path: string, body: unknown, done: string, id: string) {
    if (!this.beginAction()) return;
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

  resetAmount() {
    this.collected.set(this.detail()?.booking.priceVnd ?? null);
    this.editingAmount.set(false);
    this.confirmingCash.set(false);
    this.paymentNotice.set('');
  }

  private showPayment(updated: BookingDetail) {
    const id = updated.booking.id;
    if (this.detail()?.booking.id !== id) return;
    this.show(updated);
    this.bookings.update(list => list.map(item => item.id === id ? updated.booking : item));
  }

  async refreshPayment(id: string, confirmCash = false) {
    if (this.busy() || (confirmCash && !this.validAmount())) return;
    this.busy.set(true);
    this.paymentNotice.set('');
    try {
      const updated = await this.api.get<BookingDetail>(BASE + id);
      const current = this.detail()?.booking;
      if (current?.id !== id) return;
      if (updated.payment.status !== 'UNPAID' || !updated.booking.cashRequested || !current.cashRequested ||
          updated.booking.priceVnd !== current.priceVnd) {
        this.showPayment(updated);
      } else if (confirmCash) {
        this.confirmingCash.set(true);
      } else {
        this.paymentNotice.set('Chưa ghi nhận thanh toán cho đơn này.');
      }
    } catch (e) {
      this.paymentNotice.set(message(e, 'Không kiểm tra được thanh toán. Vui lòng thử lại.'));
    } finally {
      this.busy.set(false);
    }
  }

  async collect(id: string) {
    const detail = this.detail();
    if (!this.confirmingCash() || !detail || detail.booking.id !== id || !detail.booking.cashRequested ||
        detail.payment.status !== 'UNPAID' || !detail.booking.priceVnd || !this.validAmount()) return;
    if (!this.beginAction()) return;
    const amountVnd = this.collected();
    try {
      this.showPayment(await this.api.mutate<BookingDetail>('POST', BASE + id + '/payment', { amountVnd }));
    } catch (e) {
      // A transfer may have just arrived, or the cash response may have been lost.
      const latest = await this.api.get<BookingDetail>(BASE + id).catch(() => null);
      if (this.detail()?.booking.id !== id) return;
      this.confirmingCash.set(false);
      if (latest?.payment.status === 'PAID') this.showPayment(latest);
      else this.paymentNotice.set(message(e, 'Chưa xác nhận được tiền thu. Hãy kiểm tra lại trước khi thử tiếp.'));
    } finally {
      this.busy.set(false);
    }
  }
}

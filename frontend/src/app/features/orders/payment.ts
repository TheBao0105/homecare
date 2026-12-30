import { CurrencyPipe } from '@angular/common';
import { HttpErrorResponse } from '@angular/common/http';
import { Component, DestroyRef, computed, effect, inject, signal } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { ActivatedRoute, RouterLink } from '@angular/router';
import { HomeCareApi, message } from '../../core/api';
import { METHOD_LABEL, Order, PaymentMethod, SePayCheckout, loadOrder, needsPayment, slot, stamp } from '../../core/booking';

@Component({
  imports: [CurrencyPipe, RouterLink],
  templateUrl: './payment.html',
  styleUrl: './payment.css',
})
export class PaymentPage {
  private readonly api = inject(HomeCareApi);
  private readonly route = inject(ActivatedRoute);
  readonly created = signal(false);
  private id = '';
  private version = 0;
  private copyTimer?: number;
  readonly order = signal<Order | null>(null);
  readonly due = computed(() => {
    const order = this.order();
    return order && needsPayment(order) ? order.id : null;
  });
  readonly method = signal<PaymentMethod>('CASH');
  readonly sendingCash = signal(false);
  readonly waiting = computed(() => this.method() === 'SEPAY' || this.order()?.cashRequested);
  readonly checkout = signal<SePayCheckout | null>(null);
  readonly transferFields = computed(() => {
    const qr = this.checkout();
    return qr ? [
      { label: 'Số tài khoản', value: qr.account },
      { label: 'Số tiền', value: qr.amountVnd },
      { label: 'Nội dung chuyển khoản', value: qr.content },
    ] : [];
  });
  readonly loadingQr = signal(false);
  readonly qrError = signal('');
  readonly imageFailed = signal(false);
  readonly copyResult = signal<{ label: string; success: boolean } | null>(null);
  readonly checking = signal(false);
  readonly checked = signal(false);
  readonly disconnected = signal(false);
  private checkPending = false;
  readonly error = signal('');
  readonly labels = METHOD_LABEL;
  readonly slot = slot;
  readonly stamp = stamp;

  constructor() {
    this.route.paramMap.pipe(takeUntilDestroyed()).subscribe(params => {
      this.id = params.get('id')!;
      this.created.set(this.route.snapshot?.queryParamMap.get('moi') === '1');
      void this.open();
    });
    inject(DestroyRef).onDestroy(() => {
      this.version++;
      window.clearTimeout(this.copyTimer);
    });
    effect(onCleanup => {
      const id = this.due();
      if (id) onCleanup(this.watchPayment(id));
    });
  }

  private watchPayment(id: string) {
    const protocol = location.protocol === 'https:' ? 'wss:' : 'ws:';
    const url = protocol + '//' + location.host + '/api/ws/payments/' + encodeURIComponent(id);
    let socket: WebSocket | undefined;
    let retry: number | undefined;
    let delay = 1000;
    const connect = () => {
      let connection: WebSocket;
      try {
        connection = new WebSocket(url);
      } catch {
        this.disconnected.set(true);
        return;
      }
      socket = connection;
      connection.onmessage = ({ data }) => {
        if (socket !== connection || id !== this.due()) return;
        delay = 1000;
        const reconnected = this.disconnected();
        this.disconnected.set(false);
        // Revalidate the amount and SePay mode after a backend restart, even for the same status.
        if (reconnected || data !== this.order()?.status) void this.check();
      };
      connection.onclose = ({ code }) => {
        if (socket !== connection || id !== this.due()) return;
        this.disconnected.set(true);
        if (code === 1008) {
          void this.check();
          return;
        }
        // Retry the socket only. Never schedule an HTTP status request.
        retry = window.setTimeout(connect, delay);
        delay = Math.min(delay * 2, 30000);
      };
    };
    connect();
    return () => {
      window.clearTimeout(retry);
      const current = socket;
      socket = undefined;
      current?.close();
    };
  }

  async open() {
    const version = ++this.version;
    this.order.set(null);
    this.sendingCash.set(false);
    this.resetTransfer();
    this.error.set('');
    this.checked.set(false);
    this.checking.set(false);
    this.checkPending = false;
    this.disconnected.set(false);
    try {
      const order = await loadOrder(this.api, this.id);
      if (version !== this.version) return;
      if (!order) return this.error.set('Không tìm thấy đơn của bạn.');
      this.order.set(order);
      this.method.set(order.canPaySePay && !order.cashRequested ? 'SEPAY' : 'CASH');
      if (this.due() && this.method() === 'SEPAY') await this.loadQr();
    } catch (e) {
      if (version === this.version) this.error.set(message(e, 'Không tải được thông tin thanh toán.'));
    }
  }

  private resetTransfer() {
    this.checkout.set(null);
    this.loadingQr.set(false);
    this.qrError.set('');
    this.imageFailed.set(false);
    this.copyResult.set(null);
  }

  select(method: PaymentMethod) {
    if (!this.due() || this.sendingCash() || this.order()?.cashRequested || method === this.method()) return;
    this.copyResult.set(null);
    this.method.set(method);
    if (method === 'SEPAY' && !this.checkout()) void this.loadQr();
  }

  async requestCash() {
    const id = this.due();
    if (!id || this.sendingCash() || this.method() !== 'CASH' || this.order()?.cashRequested) return;
    const version = this.version;
    this.sendingCash.set(true);
    this.error.set('');
    try {
      await this.api.mutate<void>('POST', '/bookings/' + encodeURIComponent(id) + '/cash-request');
      if (version !== this.version || id !== this.due()) return;
      this.checked.set(false);
      await this.check();
    } catch (e) {
      if (version !== this.version || id !== this.due()) return;
      await this.check();
      if (version === this.version && this.due() && !this.order()?.cashRequested) {
        this.error.set(message(e, 'Chưa gửi được yêu cầu thanh toán tiền mặt. Vui lòng thử lại.'));
      }
    } finally {
      if (version === this.version) this.sendingCash.set(false);
    }
  }

  async loadQr() {
    const id = this.due();
    if (!id || !this.order()?.canPaySePay || this.loadingQr()) return;
    const version = this.version;
    this.resetTransfer();
    this.loadingQr.set(true);
    try {
      const qr = await this.api.mutate<SePayCheckout>('POST', '/account/orders/' + encodeURIComponent(id) + '/sepay');
      if (version !== this.version || id !== this.due() || this.order()?.cashRequested || !this.order()?.canPaySePay) return;
      if (qr.bookingId !== id || qr.amountVnd !== this.order()?.priceVnd || qr.mode !== this.order()?.sePayMode
          || (qr.mode !== 'TEST' && qr.mode !== 'LIVE') || (qr.mode === 'LIVE' && !qr.qrUrl)) {
        this.qrError.set('Thông tin chuyển khoản không khớp với đơn. Vui lòng kiểm tra lại.');
        return;
      }
      this.checkout.set(qr);
    } catch (e) {
      if (version !== this.version || id !== this.due()) return;
      this.qrError.set(message(e, 'Không lấy được thông tin thanh toán. Vui lòng thử lại.'));
      if (e instanceof HttpErrorResponse && (e.status === 409 || e.status === 404)) await this.check();
    } finally {
      if (version === this.version) this.loadingQr.set(false);
    }
  }

  async check(manual = false) {
    if (!this.due()) return;
    if (this.checking()) {
      // A payment may commit after the in-flight request read UNPAID.
      if (!manual) this.checkPending = true;
      return;
    }
    const version = this.version;
    this.checking.set(true);
    try {
      const updated = await loadOrder(this.api, this.id);
      if (version !== this.version) return;
      const changed = updated?.priceVnd !== this.order()?.priceVnd || updated?.sePayMode !== this.order()?.sePayMode;
      this.order.set(updated);
      this.error.set(updated ? '' : 'Không tìm thấy đơn của bạn.');
      if (manual) this.checked.set(true);
      if (!this.due() || !updated?.canPaySePay || updated.cashRequested || changed) {
        this.resetTransfer();
        this.method.set('CASH');
      }
    } catch (e) {
      if (version !== this.version) return;
      if (e instanceof HttpErrorResponse && [401, 403, 404].includes(e.status)) {
        this.order.set(null);
        this.resetTransfer();
      }
      this.error.set(message(e, 'Chưa kiểm tra được thanh toán. Vui lòng thử lại.'));
    } finally {
      if (version === this.version) {
        this.checking.set(false);
        if (this.checkPending) {
          this.checkPending = false;
          await this.check();
        }
      }
    }
  }

  async copy(value: string | number, label: string) {
    const current = this.checkout();
    if (!current) return;
    let success = true;
    try {
      await navigator.clipboard.writeText(String(value));
    } catch {
      success = false;
    }
    if (current !== this.checkout() || this.method() !== 'SEPAY') return;
    this.copyResult.set({ label, success });
    window.clearTimeout(this.copyTimer);
    this.copyTimer = window.setTimeout(() => this.copyResult.set(null), success ? 3000 : 6000);
  }
}

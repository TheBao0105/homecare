import { TestBed } from '@angular/core/testing';
import { HttpErrorResponse } from '@angular/common/http';
import { ActivatedRoute, convertToParamMap, provideRouter } from '@angular/router';
import { BehaviorSubject } from 'rxjs';
import { vi } from 'vitest';
import { HomeCareApi, Session } from '../../core/api';
import { Order } from '../../core/booking';
import { OrdersPage } from './orders';
import { PaymentPage } from './payment';

const order: Order = {
  id: 'B1', serviceName: 'Vệ sinh máy lạnh', areaName: 'Trung tâm', addressText: '12 Nguyễn Huệ',
  startsAt: '2030-01-02T09:00:00', endsAt: '2030-01-02T10:00:00', status: 'COMPLETED',
  technicianName: 'Thợ Minh', priceVnd: 180000, paymentStatus: 'PAID', review: null, canReview: true,
};

const unpaid: Order = { ...order, paymentStatus: 'UNPAID', canPaySePay: true, sePayMode: 'LIVE' };
const qr = { bookingId: order.id, mode: 'LIVE', amountVnd: order.priceVnd, bank: 'MBBank', account: '0012345678',
  content: 'HC123456789012', qrUrl: 'https://vietqr.app/img?des=HC123456789012' };

describe('OrdersPage', () => {
  afterEach(() => vi.unstubAllGlobals());

  it('enables reviews on completion, even for prepaid orders, and stops listening on logout', async () => {
    let socket!: CompletionSocket;
    class CompletionSocket {
      onmessage?: (event: { data: string }) => void;
      close = vi.fn();
      constructor(readonly url: string) { socket = this; }
    }
    vi.stubGlobal('WebSocket', CompletionSocket);
    const get = vi.fn().mockResolvedValue([{ ...order, status: 'IN_PROGRESS', canReview: false }]);
    TestBed.configureTestingModule({
      providers: [provideRouter([]), { provide: HomeCareApi, useValue: { get } }],
    });
    const session = TestBed.inject(Session);
    session.user.set({ id: 'c1', role: 'CUSTOMER', email: 'c@example.test', fullName: 'Khách', phone: null });
    const fixture = TestBed.createComponent(OrdersPage);
    await fixture.whenStable();
    expect(socket.url).toMatch(/\/api\/ws\/booking-completions$/);
    const el = fixture.nativeElement as HTMLElement;
    expect(el.textContent).toContain('Đang thực hiện');
    expect(el.textContent).not.toContain('Đánh giá');
    get.mockResolvedValue([order]);
    socket.onmessage!({ data: order.id });
    await vi.waitFor(() => expect(el.textContent).toContain('Đã hoàn thành'));
    expect(el.textContent).toContain('Đánh giá');
    expect(el.textContent).toContain('Đã thanh toán');
    session.user.set(null);
    await fixture.whenStable();
    expect(socket.close).toHaveBeenCalledOnce();
  });

  it('puts payable orders first and separates receipts and free visits', async () => {
    const get = vi.fn().mockResolvedValue([
      { ...order, id: 'paid' },
      { ...unpaid, id: 'later', status: 'ASSIGNED' },
      { ...unpaid, id: 'cancelled', status: 'CANCELLED' },
      { ...unpaid, id: 'zero', priceVnd: 0 },
      { ...unpaid, id: 'warranty', paymentStatus: 'FREE' },
      unpaid, { ...unpaid, id: 'cash', canPaySePay: false },
    ]);
    const mutate = vi.fn();
    TestBed.configureTestingModule({
      providers: [provideRouter([]), { provide: HomeCareApi, useValue: { get, mutate } }],
    });
    const fixture = TestBed.createComponent(OrdersPage);
    await fixture.whenStable();
    const el = fixture.nativeElement as HTMLElement;
    expect(el.querySelector('section')?.textContent).toContain('Cần thanh toán');
    expect(Array.from(el.querySelectorAll('.pay a'), a => a.getAttribute('href'))).toEqual([
      '/don-cua-toi/later/thanh-toan', '/don-cua-toi/B1/thanh-toan', '/don-cua-toi/cash/thanh-toan',
    ]);
    expect(el.querySelector('.paid a')?.getAttribute('href')).toBe('/don-cua-toi/paid/thanh-toan');
    expect(el.textContent).toContain('Bảo hành miễn phí');
    expect(el.textContent).toContain('Tiền mặt tại nhà');
    expect(el.textContent).not.toContain('Chưa thu tiền');
    expect(mutate).not.toHaveBeenCalled();
  });

  it('shows the result of an order and sends one review', async () => {
    const reviewed: Order = { ...order, canReview: false, review: { rating: 5, comment: 'Tốt', createdAt: '2030-01-02T12:00:00' } };
    const get = vi.fn().mockResolvedValueOnce([order]).mockResolvedValue([reviewed]);
    const mutate = vi.fn(async () => undefined);
    TestBed.configureTestingModule({
      providers: [provideRouter([]), { provide: HomeCareApi, useValue: { get, mutate } }],
    });
    const fixture = TestBed.createComponent(OrdersPage);
    await fixture.whenStable();
    fixture.detectChanges();
    const el = fixture.nativeElement as HTMLElement;
    expect(el.textContent).toContain('Thợ Minh');
    expect(el.textContent).toContain('Đã thanh toán');
    expect(el.textContent).toContain('Đánh giá');

    const page = fixture.componentInstance;
    page.start('B1');
    page.rating.set(5);
    page.comment.set('Tốt');
    await page.submit('B1');
    fixture.detectChanges();
    expect(mutate).toHaveBeenCalledWith('POST', '/account/orders/B1/review', { rating: 5, comment: 'Tốt' });
    expect(el.textContent).toContain('Cảm ơn bạn đã gửi đánh giá.');
    expect(el.textContent).toContain('Bạn đã đánh giá 5/5 sao');
    expect(Array.from(el.querySelectorAll('button')).some(b => b.textContent?.trim() === 'Đánh giá')).toBe(false);
  });
});

describe('PaymentPage', () => {
  const sockets: PaymentSocket[] = [];
  class PaymentSocket {
    onmessage?: (event: { data: string }) => void;
    onclose?: (event: { code: number }) => void;
    close = vi.fn(() => this.onclose?.({ code: 1000 }));
    constructor(readonly url: string) { sockets.push(this); }
  }

  beforeEach(() => {
    sockets.length = 0;
    vi.stubGlobal('WebSocket', PaymentSocket);
  });

  async function create(get = vi.fn().mockResolvedValue([unpaid]), mutate = vi.fn().mockResolvedValue(qr)) {
    const params = new BehaviorSubject(convertToParamMap({ id: order.id }));
    TestBed.configureTestingModule({
      providers: [
        provideRouter([]), { provide: ActivatedRoute, useValue: { paramMap: params } },
        { provide: HomeCareApi, useValue: { get, mutate } },
      ],
    });
    const fixture = TestBed.createComponent(PaymentPage);
    await vi.waitFor(() => {
      const page = fixture.componentInstance;
      expect(page.order() || page.error()).toBeTruthy();
    }, { interval: 5 });
    await fixture.whenStable();
    return { fixture, page: fixture.componentInstance, el: fixture.nativeElement as HTMLElement, get, mutate, params };
  }

  afterEach(() => {
    vi.useRealTimers();
    vi.restoreAllMocks();
    vi.unstubAllGlobals();
  });

  it('uses the selected order, switches methods without another QR and waits for a confirmed receipt', async () => {
    const { fixture, page, el, get, mutate } = await create(vi.fn().mockResolvedValue([{ ...order, id: 'B2' }, unpaid]));
    expect(get).toHaveBeenCalledWith('/account/orders?bookingId=B1');
    expect(mutate).toHaveBeenCalledWith('POST', '/account/orders/B1/sepay');
    expect(el.querySelector('img')?.src).toBe(qr.qrUrl);
    expect(el.textContent).not.toContain('Test Mode');
    expect(el.textContent).toContain(qr.account);
    expect(el.textContent).toContain(qr.content);
    page.select('CASH');
    fixture.detectChanges();
    expect(el.querySelector('img')).toBeNull();
    expect(el.textContent).toContain('Thanh toán tiền mặt');
    page.select('SEPAY');
    await page.check(true);
    fixture.detectChanges();
    expect(el.textContent).toContain('Chưa ghi nhận thanh toán');
    expect(el.querySelector('img')?.src).toBe(qr.qrUrl);
    get.mockResolvedValue([{ ...order, receipt: { method: 'SEPAY', sePayMode: 'LIVE', amountVnd: 180000, paidAt: '2030-01-02T12:30:00' } }]);
    await page.check();
    fixture.detectChanges();
    expect(el.querySelector('img')).toBeNull();
    expect(el.textContent).toContain('Đã thanh toán');
    expect(el.textContent).toContain('Chuyển khoản qua SePay');
    expect(el.textContent).toContain('02/01/2030 12:30');
    expect(mutate).toHaveBeenCalledTimes(1);
    expect(page.checkout()).toBeNull();
  });

  it('only confirms a new appointment after the order API verifies payment', async () => {
    const item = { ...unpaid, status: 'ASSIGNED' };
    const { fixture, page, el, get } = await create(vi.fn().mockResolvedValue([item]));
    page.created.set(true);
    fixture.detectChanges();
    expect(el.textContent).toContain('Chưa thanh toán');
    expect(el.textContent).not.toContain('Đặt lịch thành công');
    sockets[0].onmessage!({ data: 'PAID' });
    await vi.waitFor(() => expect(page.checking()).toBe(false));
    fixture.detectChanges();
    expect(el.textContent).not.toContain('Đặt lịch thành công');
    get.mockResolvedValue([{ ...item, paymentStatus: 'PAID' }]);
    await page.check();
    fixture.detectChanges();
    expect(el.textContent).toContain('Đặt lịch thành công');
    expect(el.textContent).toContain('Đã thanh toán');
  });

  it('labels simulations and their receipts and never displays a bank QR in Test Mode', async () => {
    const { fixture, page, el, get } = await create(
      vi.fn().mockResolvedValue([{ ...unpaid, sePayMode: 'TEST' }]),
      vi.fn().mockResolvedValue({ ...qr, mode: 'TEST', qrUrl: null }),
    );
    expect(el.querySelector('[role="alert"]')?.textContent).toContain('Không chuyển tiền thật');
    expect(el.textContent).toContain('Mô phỏng giao dịch');
    expect(el.textContent).toContain(qr.content);
    expect(el.textContent).toContain(qr.account);
    expect(el.textContent).not.toContain('Quét mã');
    expect(el.querySelector('img')).toBeNull();
    get.mockResolvedValue([{ ...order, sePayMode: 'TEST', receipt: { method: 'SEPAY', sePayMode: 'TEST', amountVnd: 180000 } }]);
    await page.check();
    fixture.detectChanges();
    expect(el.textContent).toContain('Biên nhận mô phỏng');
    expect(el.textContent).toContain('Đã thanh toán');
  });

  it('does not infer the mode of an old receipt from the current backend setting', async () => {
    const { el } = await create(vi.fn().mockResolvedValue([
      { ...order, sePayMode: 'TEST', receipt: { method: 'SEPAY', sePayMode: null, amountVnd: 180000 } },
    ]));
    expect(el.textContent).toContain('chưa ghi chế độ SePay');
    expect(el.textContent).not.toContain('Biên nhận mô phỏng');
  });

  it('discards a Live QR when the backend switches to Test Mode', async () => {
    const { fixture, page, el, get } = await create();
    get.mockResolvedValue([{ ...unpaid, sePayMode: 'TEST' }]);
    await page.check();
    fixture.detectChanges();
    expect(page.checkout()).toBeNull();
    expect(el.querySelector('img')).toBeNull();
    await page.loadQr();
    expect(page.qrError()).toContain('không khớp');
  });

  it('sends one cash request, waits for staff, then shows the receipt', async () => {
    const { fixture, page, el, get, mutate } = await create();
    page.select('CASH');
    fixture.detectChanges();
    get.mockResolvedValue([{ ...unpaid, cashRequested: true }]);
    el.querySelector<HTMLButtonElement>('.cash button')!.click();
    await page.requestCash();
    await fixture.whenStable();
    fixture.detectChanges();
    expect(mutate).toHaveBeenLastCalledWith('POST', '/bookings/B1/cash-request');
    expect(mutate).toHaveBeenCalledTimes(2); // QR and one cash request
    expect(page.due()).toBe('B1');
    expect(el.textContent).toContain('Chờ xác nhận thanh toán');
    expect(el.querySelector('.cash button')).toBeNull();
    await page.open();
    expect(page.method()).toBe('CASH');
    expect(mutate).toHaveBeenCalledTimes(2);
    get.mockResolvedValue([{ ...order, receipt: { method: 'CASH', amountVnd: order.priceVnd } }]);
    sockets.at(-1)?.onmessage?.({ data: 'PAID' });
    await vi.waitFor(() => expect(page.due()).toBeNull());
    fixture.detectChanges();
    expect(el.textContent).toContain('Đã thanh toán');
  });

  it('supports cash only, and a customer cannot mark the order paid', async () => {
    const { fixture, page, el, get, mutate } = await create(vi.fn().mockResolvedValue([{ ...unpaid, canPaySePay: false }]));
    expect(el.textContent).toContain('Thanh toán tiền mặt');
    expect(el.textContent).not.toContain('Chuyển khoản QR');
    await page.check(true);
    expect(page.due()).toBe('B1');
    get.mockResolvedValue([{ ...order, receipt: { method: 'CASH', amountVnd: 175000, paidAt: null } }]);
    await page.check();
    fixture.detectChanges();
    expect(el.textContent).toContain('Tiền mặt');
    expect(el.querySelector('strong')?.textContent?.replace(/\D/g, '')).toBe('175000');
    expect(el.querySelector('button')).toBeNull();
    expect(mutate).not.toHaveBeenCalled();
  });

  it.each(['PENDING', 'ASSIGNED', 'IN_PROGRESS'])('offers QR or cash for a %s booking', async status => {
    const { page, fixture, el, mutate } = await create(vi.fn().mockResolvedValue([{ ...unpaid, status }]));
    expect(mutate).toHaveBeenCalledWith('POST', '/account/orders/B1/sepay');
    expect(el.querySelector('img')?.src).toBe(qr.qrUrl);
    page.select('CASH');
    fixture.detectChanges();
    expect(el.textContent).toContain('Thanh toán tiền mặt');
    expect(el.textContent).not.toContain('Chờ xác nhận thanh toán');
  });

  it.each([
    { ...unpaid, status: 'CANCELLED' },
    { ...unpaid, paymentStatus: 'FREE' }, { ...unpaid, priceVnd: 0 }, { ...order, canPaySePay: true },
  ])('never initiates payment for an ineligible order ($status, $paymentStatus, $priceVnd)', async item => {
    const { page, el, mutate } = await create(vi.fn().mockResolvedValue([item]));
    expect(page.due()).toBeNull();
    expect(el.querySelector('.payment')).toBeNull();
    expect(sockets).toHaveLength(0);
    expect(mutate).not.toHaveBeenCalled();
  });

  it('keeps the exact reference and account when copying and still allows manual transfers without an image', async () => {
    const { fixture, el } = await create();
    el.querySelector('img')!.dispatchEvent(new Event('error'));
    fixture.detectChanges();
    expect(el.textContent).toContain('Không tải được mã QR');
    expect(el.textContent).toContain(qr.account);
    const writeText = vi.fn().mockResolvedValue(undefined);
    vi.stubGlobal('navigator', { clipboard: { writeText } });
    const buttons = el.querySelectorAll<HTMLButtonElement>('dl button');
    for (const button of buttons) {
      button.click();
      await fixture.whenStable();
      const row = button.closest('div')!;
      expect(row.querySelector('dt')?.textContent).toBe('Đã ' + button.getAttribute('aria-label')!.toLowerCase());
      expect(row.querySelector('use')?.getAttribute('href')).toBe('icons.svg#check');
      expect(el.querySelectorAll('.copied')).toHaveLength(1);
    }
    expect(writeText.mock.calls).toEqual([[qr.account], ['180000'], [qr.content]]);
    writeText.mockRejectedValueOnce(new Error('Denied'));
    buttons[0].click();
    await fixture.whenStable();
    expect(el.querySelector('.copied')).toBeNull();
    expect(buttons[0].closest('div')!.querySelector('[role="alert"]')?.textContent).toContain('số tài khoản thủ công');
  });

  it('does not show a QR with the wrong amount and supports retry after a network error', async () => {
    const mutate = vi.fn().mockRejectedValueOnce(new Error()).mockResolvedValueOnce({ ...qr, amountVnd: 1 }).mockResolvedValue(qr);
    const { page, el } = await create(undefined, mutate);
    expect(el.textContent).toContain('Thử lại');
    await page.loadQr();
    expect(page.checkout()).toBeNull();
    expect(page.qrError()).toContain('không khớp');
    await page.loadQr();
    expect(page.checkout()).toEqual(qr);
  });

  it('rechecks the order if it was paid while the QR request was in flight', async () => {
    const get = vi.fn().mockResolvedValueOnce([unpaid]).mockResolvedValue([order]);
    const { el } = await create(get, vi.fn().mockRejectedValue(new HttpErrorResponse({ status: 409 })));
    expect(el.textContent).toContain('Đã thanh toán');
    expect(el.querySelector('img')).toBeNull();
    expect(get).toHaveBeenCalledTimes(2);
  });

  it('ignores a late QR after routing to another order', async () => {
    let resolve!: (result: typeof qr) => void;
    const mutate = vi.fn(() => new Promise<typeof qr>(done => resolve = done));
    const get = vi.fn().mockResolvedValueOnce([unpaid]).mockResolvedValue([{ ...order, id: 'B2' }]);
    const { fixture, page, params } = await create(get, mutate);
    await vi.waitFor(() => expect(mutate).toHaveBeenCalledOnce());
    params.next(convertToParamMap({ id: 'B2' }));
    await vi.waitFor(() => expect(page.order()?.id).toBe('B2'));
    resolve(qr);
    await fixture.whenStable();
    expect(page.order()?.id).toBe('B2');
    expect(page.checkout()).toBeNull();
  });

  it('waits for the order socket, then fetches the receipt once and disconnects', async () => {
    const { fixture, page, get, el } = await create();
    expect(sockets).toHaveLength(1);
    const socket = sockets[0];
    expect(socket.url).toBe('ws://' + location.host + '/api/ws/payments/B1');
    socket.onmessage!({ data: 'COMPLETED' });
    vi.useFakeTimers();
    await vi.advanceTimersByTimeAsync(360000);
    expect(get).toHaveBeenCalledOnce();
    vi.useRealTimers();
    get.mockResolvedValue([{ ...order, receipt: { method: 'SEPAY', amountVnd: 180000, sePayMode: 'LIVE' } }]);
    socket.onmessage!({ data: 'PAID' });
    await vi.waitFor(() => expect(page.due()).toBeNull());
    fixture.detectChanges();
    expect(el.textContent).toContain('Chuyển khoản qua SePay');
    expect(socket.close).toHaveBeenCalledOnce();
    expect(get).toHaveBeenCalledTimes(2);
  });

  it('does not lose payment while a manual request is returning stale data', async () => {
    const { page, get } = await create();
    let resolve!: (result: Order[]) => void;
    get.mockReturnValueOnce(new Promise<Order[]>(done => resolve = done)).mockResolvedValue([order]);
    const manual = page.check(true);
    sockets[0].onmessage!({ data: 'PAID' });
    expect(get).toHaveBeenCalledTimes(2);
    resolve([unpaid]);
    await manual;
    expect(page.due()).toBeNull();
    expect(get).toHaveBeenCalledTimes(3);
  });

  it('reconnects without HTTP retries and recovers cash paid while offline', async () => {
    const { fixture, page, el, get } = await create(vi.fn().mockResolvedValue([{
      ...unpaid, canPaySePay: false, cashRequested: true,
    }]));
    vi.useFakeTimers();
    sockets[0].onclose!({ code: 1006 });
    fixture.detectChanges();
    expect(el.textContent).toContain('Mất kết nối');
    await vi.advanceTimersByTimeAsync(1000);
    expect(sockets).toHaveLength(2);
    expect(get).toHaveBeenCalledOnce();
    get.mockResolvedValue([{ ...order, receipt: { method: 'CASH', amountVnd: 180000 } }]);
    sockets[1].onmessage!({ data: 'PAID' });
    await vi.advanceTimersByTimeAsync(1);
    fixture.detectChanges();
    expect(page.order()?.receipt?.method).toBe('CASH');
    expect(sockets[1].close).toHaveBeenCalledOnce();
  });

  it('revalidates the QR after reconnecting to a different SePay mode', async () => {
    const { page, get } = await create();
    vi.useFakeTimers();
    sockets[0].onclose!({ code: 1006 });
    await vi.advanceTimersByTimeAsync(1000);
    get.mockResolvedValue([{ ...unpaid, sePayMode: 'TEST' }]);
    sockets[1].onmessage!({ data: 'COMPLETED' });
    await vi.advanceTimersByTimeAsync(1);
    expect(page.checkout()).toBeNull();
    expect(page.order()?.sePayMode).toBe('TEST');
  });

  it('keeps the manual check available if the browser blocks WebSocket', async () => {
    vi.stubGlobal('WebSocket', class { constructor() { throw new Error('blocked'); } });
    const { page, get, el } = await create();
    expect(el.textContent).toContain('Mất kết nối');
    get.mockResolvedValue([order]);
    await page.check(true);
    expect(page.order()?.paymentStatus).toBe('PAID');
  });

  it('discards a late event from a previous order and cancels retries when leaving', async () => {
    const { fixture, page, get, params } = await create();
    const old = sockets[0];
    get.mockResolvedValue([{ ...unpaid, id: 'B2', canPaySePay: false }]);
    params.next(convertToParamMap({ id: 'B2' }));
    await vi.waitFor(() => expect(sockets).toHaveLength(2));
    expect(old.close).toHaveBeenCalledOnce();
    old.onmessage!({ data: 'PAID' });
    expect(page.due()).toBe('B2');
    expect(get).toHaveBeenCalledTimes(2);
    vi.useFakeTimers();
    sockets[1].onclose!({ code: 1006 });
    fixture.destroy();
    await vi.advanceTimersByTimeAsync(30000);
    expect(sockets).toHaveLength(2);
  });

  it('removes the QR when another session cancels the booking', async () => {
    const { fixture, page, el, get } = await create(vi.fn().mockResolvedValue([{ ...unpaid, status: 'PENDING' }]));
    get.mockResolvedValue([{ ...unpaid, status: 'CANCELLED' }]);
    sockets[0].onmessage!({ data: 'CANCELLED' });
    await vi.waitFor(() => expect(page.checkout()).toBeNull());
    fixture.detectChanges();
    expect(el.textContent).toContain('Đơn đã hủy');
    expect(sockets[0].close).toHaveBeenCalledOnce();
  });

  it('keeps the same QR through temporary errors, then removes it when the order is unavailable', async () => {
    const { fixture, page, get, mutate, el } = await create();
    get.mockRejectedValueOnce(new HttpErrorResponse({ status: 503 }));
    await page.check(true);
    expect(page.error()).toContain('Không kết nối');
    expect(page.checkout()).toEqual(qr);
    await page.check(true);
    expect(page.error()).toBe('');
    get.mockResolvedValueOnce([]);
    await page.check();
    fixture.detectChanges();
    expect(el.textContent).toContain('Không tìm thấy đơn');
    expect(el.querySelector('img')).toBeNull();
    expect(page.checkout()).toBeNull();
    expect(mutate).toHaveBeenCalledTimes(1);
  });
});

import { TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';
import { Subject } from 'rxjs';
import { vi } from 'vitest';
import { HomeCareApi } from '../../core/api';
import { BookingDetail } from '../../core/booking';
import { BookingCompletions } from '../../core/booking-completions';
import { DashboardPage } from '../dashboard/dashboard';
import { DispatchPage } from './dispatch';

const booking = {
  id: 'B1', customerName: 'Khách Demo', customerPhone: '0900000002', serviceName: 'Vệ sinh nhà theo giờ',
  areaId: 'A1', areaName: 'Trung tâm', addressText: '12 Nguyễn Huệ', startsAt: '2030-01-02T09:00:00',
  endsAt: '2030-01-02T11:00:00', durationMinutes: 120, status: 'PENDING' as const, technicianId: null,
  technicianName: null, priceVnd: 250000, paymentStatus: 'UNPAID' as const, revision: 0,
};
const pending: BookingDetail = {
  booking,
  suggestions: [{ technicianId: 'T1', fullName: 'Thợ Minh', phone: null, jobsThatDay: 0 }],
  payment: { status: 'UNPAID', amountVnd: 250000, paidAt: null },
  review: null,
  history: [],
};
const assigned: BookingDetail = {
  ...pending,
  booking: { ...booking, status: 'ASSIGNED', technicianId: 'T1', technicianName: 'Thợ Minh' },
  suggestions: [],
  history: [{ at: '2029-12-31T08:00:00', actor: 'Điều phối viên Demo', action: 'ASSIGNED', detail: 'Phân công Thợ Minh.' }],
};
const completed: BookingDetail = { ...assigned, booking: { ...assigned.booking, status: 'COMPLETED', cashRequested: true } };
const paid: BookingDetail = {
  ...completed,
  booking: { ...completed.booking, cashRequested: false, paymentStatus: 'PAID' },
  payment: { status: 'PAID', method: 'CASH', amountVnd: 250000, paidAt: '2030-01-02T11:15:00' },
};

describe('DispatchPage', () => {
  function create(mutate = vi.fn(async () => assigned)) {
    const changes = new Subject<string | null>();
    const get = vi.fn(async (path: string) => {
      if (path.startsWith('/admin/areas')) return [];
      if (path.includes('?')) return { items: [booking], total: 1 };
      return pending;
    });
    TestBed.configureTestingModule({
      providers: [provideRouter([]), { provide: HomeCareApi, useValue: { get, mutate } },
        { provide: BookingCompletions, useValue: { changes } }],
    });
    return { fixture: TestBed.createComponent(DispatchPage), get, mutate, changes };
  }

  it('updates the open order and the applied filter when the technician completes the job', async () => {
    const { fixture, get, mutate, changes } = create();
    const page = fixture.componentInstance;
    page.status.set('IN_PROGRESS');
    await page.load(0);
    get.mockResolvedValueOnce({ ...assigned, booking: { ...assigned.booking, status: 'IN_PROGRESS' } });
    await page.open('B1');
    fixture.detectChanges();
    const el = fixture.nativeElement as HTMLElement;
    expect(el.textContent).not.toContain('Hoàn thành đơn');
    expect(el.textContent).not.toContain('Ghi nhận tiền mặt');
    get.mockResolvedValueOnce({ items: [], total: 0 }).mockResolvedValueOnce({
      ...assigned, booking: { ...assigned.booking, status: 'IN_PROGRESS', cashRequested: true },
    });
    changes.next('B1');
    await vi.waitFor(() => expect(page.detail()?.booking.cashRequested).toBe(true));
    fixture.detectChanges();
    expect(el.textContent).toContain('Ghi nhận tiền mặt');
    get.mockResolvedValueOnce({ ...paid, booking: { ...paid.booking, status: 'IN_PROGRESS' } });
    await page.refreshPayment('B1');
    fixture.detectChanges();
    expect(el.textContent).toContain('Hoàn thành đơn');
    page.status.set('PENDING'); // The new selection has not been submitted.
    get.mockResolvedValueOnce({ items: [], total: 0 })
      .mockResolvedValueOnce({ ...paid, booking: { ...paid.booking, technicianNote: 'Đã bàn giao' } });
    changes.next('B1');
    await vi.waitFor(() => expect(page.detail()?.booking.status).toBe('COMPLETED'));
    expect(get).toHaveBeenCalledWith('/admin/dispatch/bookings?page=0&size=10&status=IN_PROGRESS');
    expect(page.total()).toBe(0);
    expect(page.bookings()).toEqual([]);
    fixture.detectChanges();
    expect(el.textContent).toContain('Đã bàn giao');
    expect(el.textContent).not.toContain('Ghi nhận tiền mặt');
    expect(el.textContent).not.toContain('Hoàn thành đơn');
    expect(mutate).not.toHaveBeenCalled();
  });

  it('catches up if a completion is committed while the detail request is in flight', async () => {
    const { fixture, get, changes } = create();
    const page = fixture.componentInstance;
    await fixture.whenStable();
    get.mockResolvedValueOnce(assigned).mockResolvedValueOnce({ items: [], total: 0 }).mockResolvedValueOnce(completed);
    const opening = page.open('B1');
    changes.next('B1');
    fixture.detectChanges();
    await opening;
    await vi.waitFor(() => expect(page.detail()?.booking.status).toBe('COMPLETED'));
  });

  it('refreshes the completed count without changing an unfinished date selection', async () => {
    const changes = new Subject<string | null>();
    const summary = { from: '2030-01-01', to: '2030-01-07', completedOrders: 4, pendingOrders: 0, collectedVnd: 0 };
    const get = vi.fn().mockResolvedValueOnce(summary).mockResolvedValue({ ...summary, completedOrders: 5 });
    TestBed.configureTestingModule({
      providers: [provideRouter([]), { provide: HomeCareApi, useValue: { get } },
        { provide: BookingCompletions, useValue: { changes } }],
    });
    const fixture = TestBed.createComponent(DashboardPage);
    await fixture.whenStable();
    const page = fixture.componentInstance;
    page.from.set('2030-01-03');
    changes.next('B1');
    await vi.waitFor(() => expect(page.summary()?.completedOrders).toBe(5));
    expect(get).toHaveBeenLastCalledWith('/admin/dashboard?from=2030-01-01&to=2030-01-07');
    expect(page.from()).toBe('2030-01-03');
  });

  it('filters the board, shows suitable technicians and the assignment result', async () => {
    const { fixture, get, mutate } = create();
    await fixture.whenStable();
    expect(get).toHaveBeenCalledWith(expect.stringContaining('status=ASSIGNED'));
    await fixture.componentInstance.open('B1');
    fixture.detectChanges();
    const text = (fixture.nativeElement as HTMLElement).textContent ?? '';
    expect(text).toContain('Kỹ thuật viên phù hợp');
    expect(text).toContain('Thợ Minh');
    expect(text).toContain('09:00–11:00');
    expect(text).toContain('Chưa phân công');

    await fixture.componentInstance.assign('B1', 'T1', 'Thợ Minh');
    fixture.detectChanges();
    expect(mutate).toHaveBeenCalledWith('POST', '/admin/dispatch/bookings/B1/assign', { technicianId: 'T1' });
    expect((fixture.nativeElement as HTMLElement).textContent).toContain('Đã phân công Thợ Minh.');
  });

  it('filters to orders needing a dispatcher and clears the filter', async () => {
    const { fixture, get } = create();
    await fixture.whenStable();
    const page = fixture.componentInstance;
    page.needsDispatch.set(true);
    await page.load(0);
    expect(get).toHaveBeenLastCalledWith(expect.stringContaining('needsDispatch=true'));
    page.clear();
    await fixture.whenStable();
    expect(page.needsDispatch()).toBe(false);
    expect(get).toHaveBeenLastCalledWith('/admin/dispatch/bookings?page=0&size=10');
  });

  it('does not reassign or cancel without a reason', async () => {
    const { fixture, mutate } = create();
    await fixture.whenStable();
    await fixture.componentInstance.reassign('B1', 'T2', 'Thợ Lan');
    await fixture.componentInstance.cancel('B1');
    expect(mutate).not.toHaveBeenCalled();
    fixture.componentInstance.reassignReason.set('Kỹ thuật viên nghỉ');
    await fixture.componentInstance.reassign('B1', 'T2', 'Thợ Lan');
    expect(mutate).toHaveBeenCalledWith('POST', '/admin/dispatch/bookings/B1/reassign',
      { technicianId: 'T2', reason: 'Kỹ thuật viên nghỉ' });
  });

  it('prepares the quoted price, requires cash confirmation and records it once', async () => {
    const { fixture, get, mutate } = create(vi.fn(async () => paid));
    await fixture.whenStable();
    const page = fixture.componentInstance;
    const el = fixture.nativeElement as HTMLElement;
    get.mockResolvedValueOnce(completed);
    await page.open('B1');
    fixture.detectChanges();
    expect(page.collected()).toBe(250000);
    expect(el.querySelector('[name=collected]')).toBeNull();
    await page.collect('B1');
    expect(mutate).not.toHaveBeenCalled();
    get.mockResolvedValueOnce(completed);
    el.querySelector<HTMLButtonElement>('.collection [type=submit]')!.click();
    await fixture.whenStable();
    expect(el.textContent).toContain('Xác nhận đã thu');
    expect(mutate).not.toHaveBeenCalled();
    await Promise.all([page.collect('B1'), page.collect('B1')]);
    fixture.detectChanges();
    expect(mutate).toHaveBeenCalledExactlyOnceWith('POST', '/admin/dispatch/bookings/B1/payment', { amountVnd: 250000 });
    expect(el.querySelector('.collection')?.textContent).toContain('Tiền mặt');
    expect(el.querySelector('.collection button')).toBeNull();
    expect(page.bookings()[0].paymentStatus).toBe('PAID');
  });

  it('validates edits, warns about a different cash amount and resets to the original price', async () => {
    const { fixture, get, mutate } = create();
    await fixture.whenStable();
    const page = fixture.componentInstance;
    get.mockResolvedValueOnce(completed);
    await page.open('B1');
    page.editingAmount.set(true);
    for (const amount of [null, 0, -1, 1.5, 1000000001]) {
      page.collected.set(amount);
      await page.refreshPayment('B1', true);
      expect(page.confirmingCash()).toBe(false);
    }
    page.collected.set(240000);
    get.mockResolvedValueOnce(completed);
    await page.refreshPayment('B1', true);
    fixture.detectChanges();
    expect((fixture.nativeElement as HTMLElement).textContent).toContain('khác giá đơn');
    page.resetAmount();
    expect(page.collected()).toBe(250000);
    expect(page.confirmingCash()).toBe(false);
    expect(mutate).not.toHaveBeenCalled();
  });

  it('reconciles an already received SePay transfer if the cash request conflicts', async () => {
    const { fixture, get, mutate } = create(vi.fn(async () => { throw new Error('Already paid'); }));
    await fixture.whenStable();
    const page = fixture.componentInstance;
    get.mockResolvedValueOnce(completed);
    await page.open('B1');
    get.mockResolvedValueOnce(completed);
    await page.refreshPayment('B1');
    expect(mutate).not.toHaveBeenCalled();
    get.mockResolvedValueOnce(completed);
    await page.refreshPayment('B1', true);
    get.mockResolvedValueOnce({ ...paid, payment: { ...paid.payment, method: 'SEPAY' } });
    await page.collect('B1');
    fixture.detectChanges();
    expect((fixture.nativeElement as HTMLElement).textContent).toContain('Chuyển khoản qua SePay');
    expect(page.paymentNotice()).toBe('');
    expect(page.detail()?.payment.status).toBe('PAID');
    expect(mutate).toHaveBeenCalledTimes(1);
  });

  it('checks for new bank transfers before offering cash confirmation', async () => {
    const { fixture, get, mutate } = create();
    await fixture.whenStable();
    const page = fixture.componentInstance;
    get.mockResolvedValueOnce(completed);
    await page.open('B1');
    get.mockResolvedValueOnce({ ...paid, payment: { ...paid.payment, method: 'SEPAY' } });
    await page.refreshPayment('B1', true);
    expect(page.confirmingCash()).toBe(false);
    expect(page.detail()?.payment.method).toBe('SEPAY');
    expect(mutate).not.toHaveBeenCalled();
  });

  it('never offers cash collection for a free visit or price editing for a survey or repair', async () => {
    const { fixture, mutate } = create();
    await fixture.whenStable();
    const page = fixture.componentInstance;
    const el = fixture.nativeElement as HTMLElement;
    for (const workKind of ['SURVEY', 'REPAIR'] as const) {
      page.detail.set({ ...completed, booking: { ...completed.booking, workKind } });
      fixture.detectChanges();
      expect(el.querySelector('.collection')?.textContent).not.toContain('Sửa số tiền');
    }
    page.detail.set({ ...completed, payment: { status: 'FREE', amountVnd: 0, paidAt: null } });
    fixture.detectChanges();
    expect(el.querySelector('.collection button')).toBeNull();
    expect(el.textContent).toContain('Bảo hành miễn phí');
    expect(mutate).not.toHaveBeenCalled();
  });
});

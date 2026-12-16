import { TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';
import { vi } from 'vitest';
import { HomeCareApi } from '../../core/api';
import { BookingDetail } from '../../core/booking';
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

describe('DispatchPage', () => {
  function create(mutate = vi.fn(async () => assigned)) {
    const get = vi.fn(async (path: string) => {
      if (path.startsWith('/admin/areas')) return [];
      if (path.includes('?')) return { items: [booking], total: 1 };
      return pending;
    });
    TestBed.configureTestingModule({
      providers: [provideRouter([]), { provide: HomeCareApi, useValue: { get, mutate } }],
    });
    return { fixture: TestBed.createComponent(DispatchPage), get, mutate };
  }

  it('filters the board, shows suitable technicians and the assignment result', async () => {
    const { fixture, get, mutate } = create();
    await fixture.whenStable();
    expect(get).toHaveBeenCalledWith(expect.stringContaining('status=PENDING'));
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
});

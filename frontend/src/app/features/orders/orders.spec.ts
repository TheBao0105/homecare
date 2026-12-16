import { TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';
import { vi } from 'vitest';
import { HomeCareApi } from '../../core/api';
import { Order } from '../../core/booking';
import { OrdersPage } from './orders';

const order: Order = {
  id: 'B1', serviceName: 'Vệ sinh máy lạnh', areaName: 'Trung tâm', addressText: '12 Nguyễn Huệ',
  startsAt: '2030-01-02T09:00:00', endsAt: '2030-01-02T10:00:00', status: 'COMPLETED',
  technicianName: 'Thợ Minh', priceVnd: 180000, paymentStatus: 'PAID', review: null, canReview: true,
};

describe('OrdersPage', () => {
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
    expect(el.textContent).toContain('Đã thu tiền');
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

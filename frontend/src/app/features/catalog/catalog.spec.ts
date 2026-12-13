import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';
import { RouterTestingHarness } from '@angular/router/testing';
import { vi } from 'vitest';
import { Offering, Session } from '../../core/api';
import { CatalogPage, PrepareBookingPage, ServicePage } from './catalog';

const offer: Offering = {
  id: 'service', categoryCode: 'cleaning', name: 'Vệ sinh nhà', description: 'Lau sàn',
  priceVnd: 250000, unit: 'lượt', durationMinutes: 120, active: true, revision: 3,
};

describe('HomeCare catalog', () => {
  let http: HttpTestingController;
  let harness: RouterTestingHarness;

  beforeEach(async () => {
    TestBed.configureTestingModule({
      providers: [
        provideHttpClient(), provideHttpClientTesting(),
        provideRouter([
          { path: 'dich-vu', component: CatalogPage },
          { path: 'dich-vu/:id', component: ServicePage },
          { path: 'dat-lich/:id', component: PrepareBookingPage },
        ]),
      ],
    });
    http = TestBed.inject(HttpTestingController);
    harness = await RouterTestingHarness.create();
  });
  afterEach(() => http.verify());

  it('discards late details after navigating between services', async () => {
    await harness.navigateByUrl('/dich-vu/first', ServicePage);
    const old = http.expectOne('/api/services/first');
    const page = await harness.navigateByUrl('/dich-vu/service', ServicePage);
    http.expectOne('/api/services/service').flush(offer);
    old.flush({ ...offer, id: 'first' });
    await harness.fixture.whenStable();
    expect(page.offer()?.id).toBe('service');
  });

  it('clears the previous selection and ignores its confirmation after changing service', async () => {
    const page = await harness.navigateByUrl('/dat-lich/service', PrepareBookingPage);
    const address = { id: 'home', serviceable: true };
    http.expectOne('/api/services/service').flush(offer);
    http.expectOne('/api/account/addresses').flush([address]);
    await vi.waitFor(() => expect(page.selected).toBe('home'));
    const pending = page.confirm();
    http.expectOne('/api/auth/csrf').flush(null);
    await Promise.resolve();
    const old = http.expectOne('/api/account/booking-selection');
    await harness.navigateByUrl('/dat-lich/second', PrepareBookingPage);
    expect(page.offer()).toBeNull();
    expect(page.selected).toBe('');
    http.expectOne('/api/services/second').flush({ ...offer, id: 'second' });
    http.expectOne('/api/account/addresses').flush([]);
    old.flush({ service: offer, address, bookingPath: '' });
    await pending;
    expect(page.confirmed()).toBeNull();
    expect(page.offer()?.id).toBe('second');
    expect(page.busy()).toBe(false);
  });

  it('uses the latest filter even when an older search finishes last', async () => {
    const page = await harness.navigateByUrl('/dich-vu', CatalogPage);
    http.expectOne('/api/categories').flush([{ code: 'cleaning', name: 'Vệ sinh' }]);
    const first = http.expectOne('/api/services?category=&q=');
    await harness.navigateByUrl('/dich-vu?category=cleaning&q=nhà', CatalogPage);
    http.expectOne(req => req.url === '/api/services' && req.params.get('category') === 'cleaning'
      && req.params.get('q') === 'nhà').flush([offer]);
    first.flush([]);
    await harness.fixture.whenStable();
    expect(page.offers()).toEqual([offer]);
    expect(harness.routeNativeElement?.querySelector('a')?.getAttribute('href')).toContain('category=cleaning');
  });

  it('does not offer customer address selection to technicians or admins', async () => {
    await harness.navigateByUrl('/dich-vu/service', ServicePage);
    http.expectOne('/api/services/service').flush(offer);
    await harness.fixture.whenStable();
    const session = TestBed.inject(Session);
    for (const role of ['TECHNICIAN', 'ADMIN', 'CUSTOMER'] as const) {
      session.user.set({ id: 'id', email: 'user@example.test', fullName: 'User', phone: null, role });
      harness.detectChanges();
      expect(!!harness.routeNativeElement?.querySelector('a[href="/dat-lich/service"]')).toBe(role === 'CUSTOMER');
    }
  });

  it('preselects a covered address and confirms only the service selection', async () => {
    const page = await harness.navigateByUrl('/dat-lich/service', PrepareBookingPage);
    const address = { id: 'home', label: 'Nhà', streetAddress: '1 Nguyễn Trãi', areaName: 'TP.HCM', serviceable: true };
    http.expectOne('/api/services/service').flush(offer);
    http.expectOne('/api/account/addresses').flush([{ ...address, id: 'office', serviceable: false }, address]);
    await vi.waitFor(() => expect(page.selected).toBe('home'));
    const pending = page.confirm();
    http.expectOne('/api/auth/csrf').flush(null);
    await Promise.resolve();
    const request = http.expectOne('/api/account/booking-selection');
    expect(request.request.body).toEqual({ serviceId: offer.id, addressId: address.id, revision: 3 });
    request.flush({ service: offer, address, bookingPath: '' });
    await pending;
    harness.detectChanges();
    expect(harness.routeNativeElement?.textContent).toContain('Chưa có lịch hẹn');
  });
});

import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';
import { RouterTestingHarness } from '@angular/router/testing';
import { vi } from 'vitest';
import { Offering, Session } from '../../core/api';
import { CatalogPage } from './catalog';
import { ServicePage } from './service';
import { NewBookingPage } from '../booking/new-booking';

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
          { path: 'dat-lich/:id', component: NewBookingPage },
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

  it('discards a previous service and its slots after navigating to another booking form', async () => {
    const page = await harness.navigateByUrl('/dat-lich/service', NewBookingPage);
    http.expectOne('/api/services/service').flush(offer);
    http.expectOne('/api/account/addresses').flush([{ id: 'home', serviceable: true }]);
    http.expectOne('/api/bookings/rules').flush({ horizonDays: 60 });
    const old = await vi.waitFor(() => http.expectOne(req => req.url.includes('availability?serviceId=service')));
    await harness.navigateByUrl('/dat-lich/second', NewBookingPage);
    expect(page.offer()).toBeNull();
    expect(page.address()).toBeNull();
    http.expectOne('/api/services/second').flush({ ...offer, id: 'second' });
    http.expectOne('/api/account/addresses').flush([]);
    http.expectOne('/api/bookings/rules').flush({ horizonDays: 60 });
    old.flush({ slots: [{ startsAt: '2030-01-01T09:00:00' }] });
    await vi.waitFor(() => expect(page.offer()?.id).toBe('second'));
    expect(page.slots()).toEqual([]);
    expect(page.busy()).toBe(false);
    const areas = await vi.waitFor(() => http.expectOne('/api/areas'));
    areas.flush([]);
    await vi.waitFor(() => expect(harness.routeNativeElement?.textContent).toContain('chưa có khu vực'));
  });

  it('shows all service categories in the preview and keeps the same cards on expansion', async () => {
    await harness.navigateByUrl('/dich-vu', CatalogPage);
    const codes = ['maintenance', 'repair', 'cleaning'];
    http.expectOne('/api/categories').flush(codes.map(code => ({ code, name: code })));
    const services = codes.flatMap(categoryCode => [1, 2, 3, 4].map(n => ({
      ...offer, categoryCode, id: categoryCode + n, name: categoryCode + n,
    })));
    http.expectOne('/api/services?category=&q=').flush(services);
    const cards = () => Array.from(harness.routeNativeElement!.querySelectorAll('h3'), el => el.textContent?.trim());
    const preview = codes.map(c => c + 1).concat(codes.map(c => c + 2));
    await vi.waitFor(() => expect(cards()).toEqual(preview));
    harness.routeNativeElement!.querySelector<HTMLButtonElement>('.show-more')!.click();
    await vi.waitFor(() => expect(cards()).toHaveLength(12));
    expect(cards().slice(0, 6)).toEqual(preview);
    expect(new Set(cards()).size).toBe(12);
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
    expect(harness.routeNativeElement?.querySelector('a[href="/dat-lich/service?revision=3"]')).toBeTruthy();
  });

  it('does not offer customer address selection to technicians or admins', async () => {
    await harness.navigateByUrl('/dich-vu/service', ServicePage);
    http.expectOne('/api/services/service').flush(offer);
    await harness.fixture.whenStable();
    const session = TestBed.inject(Session);
    for (const role of ['TECHNICIAN', 'ADMIN', 'CUSTOMER'] as const) {
      session.user.set({ id: 'id', email: 'user@example.test', fullName: 'User', phone: null, role });
      harness.detectChanges();
      expect(!!harness.routeNativeElement?.querySelector('a[href="/dat-lich/service?revision=3"]')).toBe(role === 'CUSTOMER');
    }
  });

  it('selects a covered address and refreshes availability without a separate confirmation', async () => {
    const page = await harness.navigateByUrl('/dat-lich/service', NewBookingPage);
    const address = { id: 'home', label: 'Nhà', streetAddress: '1 Nguyễn Trãi', areaName: 'TP.HCM', serviceable: true };
    http.expectOne('/api/services/service').flush(offer);
    http.expectOne('/api/account/addresses').flush([{ ...address, id: 'office', serviceable: false },
      address, { ...address, id: 'second' }]);
    http.expectOne('/api/bookings/rules').flush({ horizonDays: 60 });
    const old = await vi.waitFor(() => http.expectOne(req => req.url.includes('addressId=home')));
    expect(page.address()?.id).toBe('home');
    expect(page.priceUpdated()).toBe(false);
    page.chooseAddress('second');
    http.expectOne(req => req.url.includes('addressId=second')).flush({
      slots: [{ startsAt: page.date() + 'T13:30:00' }],
    });
    old.flush({ slots: [{ startsAt: page.date() + 'T09:00:00' }] });
    await vi.waitFor(() => expect(page.slots()).toEqual(['13:30']));
    expect(page.address()?.id).toBe('second');
    expect(page.time).toBe('');
    http.expectNone('/api/account/booking-selection');
    http.expectNone('/api/bookings');
  });
});

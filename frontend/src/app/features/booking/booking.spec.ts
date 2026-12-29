import { signal } from '@angular/core';
import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { Router, provideRouter } from '@angular/router';
import { RouterTestingHarness } from '@angular/router/testing';
import { vi } from 'vitest';
import { App } from '../../app';
import { routes } from '../../app.routes';
import { Account, HomeCareApi, Offering, Role, Session } from '../../core/api';
import { Booking, BookingDetail, BookingRules } from './booking-shared';
import { BookingDetailPage, MyBookingsPage } from './my-bookings';
import { NewBookingPage } from './new-booking';
import { TechnicianJobsPage } from './technician-jobs';

const offer: Offering = {
  id: 's1', categoryCode: 'cleaning', name: 'Vệ sinh máy lạnh', description: 'Làm sạch dàn lạnh',
  priceVnd: 180000, unit: 'máy', durationMinutes: 60, active: true, revision: 3,
};
const address = { id: 'a1', areaId: 'z1', areaName: 'Trung tâm', label: 'Nhà', streetAddress: '12 Lê Lợi', serviceable: true };
const rules: BookingRules = {
  leadMinutes: 120, horizonDays: 60, openTime: '07:00:00', closeTime: '21:00:00', slotMinutes: 15, cancelCutoffMinutes: 120,
};
const booking: Booking = {
  id: 'b1', status: 'PENDING', serviceId: 's1', serviceName: 'Vệ sinh máy lạnh', categoryCode: 'cleaning', unit: 'máy',
  priceVnd: 180000, durationMinutes: 60, addressId: 'a1', addressLabel: 'Nhà', streetAddress: '12 Lê Lợi',
  areaId: 'z1', areaName: 'Trung tâm', startsAt: '2030-01-07T09:00:00', endsAt: '2030-01-07T10:00:00',
  customerNote: '', resultNote: null, customer: { id: 'c1', fullName: 'Khách', phone: '0900000000' },
  technician: null, revision: 0, createdAt: '2030-01-01T08:00:00', updatedAt: '2030-01-01T08:00:00',
};
const detail = (b: Partial<Booking> = {}, customerMayCancel = true): BookingDetail => ({
  booking: { ...booking, ...b }, customerMayCancel,
  history: [{ seq: 1, action: 'CREATED', fromStatus: null, toStatus: 'PENDING', actorName: 'Khách', actorRole: 'CUSTOMER',
    technicianName: null, reason: null, at: '2030-01-01T08:00:00' }],
});

describe('HomeCare booking (TV2)', () => {
  let http: HttpTestingController;
  let harness: RouterTestingHarness;

  beforeEach(async () => {
    TestBed.configureTestingModule({
      providers: [
        provideHttpClient(), provideHttpClientTesting(),
        provideRouter([
          { path: 'lich-hen', component: MyBookingsPage },
          { path: 'lich-hen/moi', component: NewBookingPage },
          { path: 'lich-hen/:id', component: BookingDetailPage },
          { path: 'cong-viec', component: TechnicianJobsPage },
        ]),
      ],
    });
    http = TestBed.inject(HttpTestingController);
    harness = await RouterTestingHarness.create();
  });
  afterEach(() => http.verify());

  async function openNewBooking() {
    const page = await harness.navigateByUrl('/lich-hen/moi?serviceId=s1&addressId=a1&revision=3', NewBookingPage);
    http.expectOne('/api/services/s1').flush(offer);
    http.expectOne('/api/account/addresses').flush([address]);
    http.expectOne('/api/bookings/rules').flush(rules);
    await vi.waitFor(() => expect(page.slots().length).toBeGreaterThan(0));
    return page;
  }

  it('offers only valid slots and sends the chosen time with the confirmed service version', async () => {
    const page = await openNewBooking();
    expect(page.slots().every(t => t >= '07:00' && t <= '20:00')).toBe(true);
    expect(page.time).toBe(page.slots()[0]);
    page.note = '  Gọi trước khi đến  ';
    const pending = page.submit();
    await vi.waitFor(() => http.expectOne('/api/auth/csrf').flush(null));
    const request = await vi.waitFor(() => http.expectOne('/api/bookings'));
    expect(request.request.method).toBe('POST');
    expect(request.request.body).toMatchObject({ serviceId: 's1', addressId: 'a1', revision: 3, note: 'Gọi trước khi đến' });
    expect(request.request.body.startsAt).toBe(`${page.date()}T${page.time}:00`);
    request.flush(detail());
    await pending;
    http.expectOne('/api/bookings/b1').flush(detail());
    expect(TestBed.inject(Router).url).toBe('/lich-hen/b1?moi=1');
  });

  it('shows the new price when the service changed before submitting', async () => {
    const page = await openNewBooking();
    const pending = page.submit();
    await vi.waitFor(() => http.expectOne('/api/auth/csrf').flush(null));
    const changed = { ...offer, priceVnd: 250000, revision: 4 };
    (await vi.waitFor(() => http.expectOne('/api/bookings')))
      .flush({ detail: 'Dịch vụ đã thay đổi.', service: changed }, { status: 409, statusText: 'Conflict' });
    await pending;
    expect(page.offer()?.priceVnd).toBe(250000);
    expect(page.priceUpdated()).toBe(true);
    expect(page.error()).toBe('Dịch vụ đã thay đổi.');
  });

  it('asks the customer to pick a service when opened directly', async () => {
    const page = await harness.navigateByUrl('/lich-hen/moi', NewBookingPage);
    expect(page.error()).toContain('chọn dịch vụ');
  });

  it('filters the customer history by status', async () => {
    const page = await harness.navigateByUrl('/lich-hen', MyBookingsPage);
    http.expectOne('/api/bookings?status=&page=0&size=10').flush({ items: [booking], total: 1, page: 0, size: 10 });
    await vi.waitFor(() => expect(harness.routeNativeElement?.textContent).toContain('Vệ sinh máy lạnh'));
    page.filter('COMPLETED');
    http.expectOne('/api/bookings?status=COMPLETED&page=0&size=10').flush({ items: [], total: 0, page: 0, size: 10 });
    await vi.waitFor(() => expect(harness.routeNativeElement?.textContent).toContain('Chưa có lịch hẹn nào ở trạng thái này'));
  });

  it('lets the customer cancel while allowed and shows the history', async () => {
    const page = await harness.navigateByUrl('/lich-hen/b1', BookingDetailPage);
    http.expectOne('/api/bookings/b1').flush(detail());
    await vi.waitFor(() => expect(harness.routeNativeElement?.textContent).toContain('Tạo yêu cầu đặt lịch'));
    expect(harness.routeNativeElement?.textContent).toContain('Đang chờ phân công');
    page.reason = 'Bận đột xuất';
    const pending = page.cancel('b1');
    await vi.waitFor(() => http.expectOne('/api/auth/csrf').flush(null));
    const request = await vi.waitFor(() => http.expectOne('/api/bookings/b1/cancel'));
    expect(request.request.body).toEqual({ reason: 'Bận đột xuất' });
    request.flush(detail({ status: 'CANCELLED' }, false));
    await pending;
    expect(page.detail()?.booking.status).toBe('CANCELLED');
    expect(page.feedback()).toBe('Đã hủy lịch hẹn.');
  });

  it('hides self-cancel close to the appointment', async () => {
    await harness.navigateByUrl('/lich-hen/b1', BookingDetailPage);
    http.expectOne('/api/bookings/b1').flush(detail({ status: 'CONFIRMED',
      technician: { id: 't1', fullName: 'Thợ Minh', phone: '0911111111' } }, false));
    await vi.waitFor(() => expect(harness.routeNativeElement?.textContent).toContain('Thợ Minh'));
    expect(harness.routeNativeElement?.querySelector('details.cancel')).toBeNull();
    expect(harness.routeNativeElement?.textContent).toContain('không thể tự hủy');
  });

  it('lets the technician start and complete an assigned job with a result note', async () => {
    const page = await harness.navigateByUrl('/cong-viec', TechnicianJobsPage);
    const confirmed = { ...booking, status: 'CONFIRMED' as const, technician: { id: 't1', fullName: 'Thợ', phone: null } };
    http.expectOne('/api/technician/jobs?scope=active').flush([confirmed]);
    await vi.waitFor(() => expect(page.jobs()?.length).toBe(1));

    const starting = page.start(confirmed);
    await vi.waitFor(() => http.expectOne('/api/auth/csrf').flush(null));
    (await vi.waitFor(() => http.expectOne('/api/technician/jobs/b1/start'))).flush(detail({ status: 'IN_PROGRESS' }));
    const inProgress = { ...confirmed, status: 'IN_PROGRESS' as const };
    (await vi.waitFor(() => http.expectOne('/api/technician/jobs?scope=active'))).flush([inProgress]);
    await starting;
    expect(page.feedback()).toBe('Đã bắt đầu công việc.');

    page.openComplete(inProgress);
    page.resultNote = 'Đã vệ sinh, máy chạy êm';
    const completing = page.complete(inProgress);
    await vi.waitFor(() => http.expectOne('/api/auth/csrf').flush(null));
    const request = await vi.waitFor(() => http.expectOne('/api/technician/jobs/b1/complete'));
    expect(request.request.body).toEqual({ resultNote: 'Đã vệ sinh, máy chạy êm' });
    request.flush(detail({ status: 'COMPLETED' }));
    (await vi.waitFor(() => http.expectOne('/api/technician/jobs?scope=active'))).flush([]);
    await completing;
    expect(page.completing()).toBe('');
  });

  it('shows the backend reason when a job cannot start yet', async () => {
    const page = await harness.navigateByUrl('/cong-viec', TechnicianJobsPage);
    const confirmed = { ...booking, status: 'CONFIRMED' as const };
    http.expectOne('/api/technician/jobs?scope=active').flush([confirmed]);
    await vi.waitFor(() => expect(page.jobs()?.length).toBe(1));
    const starting = page.start(confirmed);
    await vi.waitFor(() => http.expectOne('/api/auth/csrf').flush(null));
    (await vi.waitFor(() => http.expectOne('/api/technician/jobs/b1/start')))
      .flush({ detail: 'Chỉ được bắt đầu sớm nhất 1 giờ trước giờ hẹn.', code: 'TOO_EARLY' }, { status: 409, statusText: 'Conflict' });
    (await vi.waitFor(() => http.expectOne('/api/technician/jobs?scope=active'))).flush([confirmed]);
    await starting;
    expect(page.error()).toContain('1 giờ trước giờ hẹn');
  });
});

describe('HomeCare booking routes and navigation (TV2)', () => {
  function setup(role: Role) {
    const user = signal<Account | null>({ id: 'u', fullName: 'Test', phone: null, email: 'u@example.test', role });
    TestBed.configureTestingModule({
      providers: [
        provideRouter(routes),
        { provide: Session, useValue: { user, refresh: async () => user(), logout: vi.fn() } },
        { provide: HomeCareApi, useValue: { get: async () => [], mutate: vi.fn() } },
      ],
    });
  }

  it('keeps the technician screen away from customers and the booking history away from technicians', async () => {
    setup('CUSTOMER');
    const harness = await RouterTestingHarness.create();
    await harness.navigateByUrl('/cong-viec');
    expect(TestBed.inject(Router).url).toBe('/tai-khoan');
    TestBed.resetTestingModule();
    setup('TECHNICIAN');
    const other = await RouterTestingHarness.create();
    await other.navigateByUrl('/lich-hen');
    expect(TestBed.inject(Router).url).toBe('/tai-khoan');
  });

  for (const [role, link, hidden] of [['CUSTOMER', 'Lịch hẹn', 'Công việc'], ['TECHNICIAN', 'Công việc', 'Lịch hẹn']] as const) {
    it(`shows the ${link} link to a ${role}`, async () => {
      setup(role);
      const fixture = TestBed.createComponent(App);
      await fixture.whenStable();
      fixture.detectChanges();
      const header = fixture.nativeElement.querySelector('header') as HTMLElement;
      expect(header.textContent).toContain(link);
      expect(header.textContent).not.toContain(hidden);
    });
  }
});

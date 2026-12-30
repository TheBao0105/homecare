import { signal } from '@angular/core';
import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { Router, provideRouter } from '@angular/router';
import { RouterTestingHarness } from '@angular/router/testing';
import { Subject } from 'rxjs';
import { vi } from 'vitest';
import { App } from '../../app';
import { routes } from '../../app.routes';
import { Account, HomeCareApi, Offering, Role, Session } from '../../core/api';
import { addDays } from '../../core/booking';
import { BookingCompletions } from '../../core/booking-completions';
import { Booking, BookingDetail, BookingRules } from './booking-shared';
import { BookingDetailPage } from './booking-detail';
import { MyBookingsPage } from './my-bookings';
import { NewBookingPage } from './new-booking';
import { PaymentPage } from '../orders/payment';
import { Quotes } from './quotes';
import { TechnicianJobsPage } from './technician-jobs';
import { VisitPicker } from './visit-picker';

const offer: Offering = {
  id: 's1', categoryCode: 'cleaning', name: 'Vệ sinh máy lạnh', description: 'Làm sạch dàn lạnh',
  priceVnd: 180000, unit: 'máy', durationMinutes: 60, active: true, revision: 3,
};
const address = { id: 'a1', areaId: 'z1', areaName: 'Trung tâm', label: 'Nhà', streetAddress: '12 Lê Lợi', serviceable: true };
const rules: BookingRules = {
  leadMinutes: 0, horizonDays: 60, openTime: '07:00:00', closeTime: '21:00:00', slotMinutes: 15, cancelCutoffMinutes: 120,
};
const booking: Booking = {
  id: 'b1', status: 'PENDING', paymentStatus: 'UNPAID', serviceId: 's1', serviceName: 'Vệ sinh máy lạnh', categoryCode: 'cleaning', unit: 'máy',
  priceVnd: 180000, durationMinutes: 60, addressId: 'a1', addressLabel: 'Nhà', streetAddress: '12 Lê Lợi',
  areaId: 'z1', areaName: 'Trung tâm', startsAt: '2030-01-07T09:00:00', endsAt: '2030-01-07T10:00:00',
  customerNote: '', resultNote: null, customer: { id: 'c1', fullName: 'Khách', phone: '0900000000' },
  technician: null, revision: 0, createdAt: '2030-01-01T08:00:00', updatedAt: '2030-01-01T08:00:00',
};
const detail = (b: Partial<Booking> = {}, customerMayCancel = true): BookingDetail => ({
  booking: { ...booking, ...b }, customerMayCancel, customerMayReschedule: customerMayCancel,
  history: [{ seq: 1, action: 'CREATED', fromStatus: null, toStatus: 'PENDING', actorName: 'Khách', actorRole: 'CUSTOMER',
    technicianName: null, reason: null, at: '2030-01-01T08:00:00' }],
});

describe('HomeCare booking (TV2)', () => {
  let http: HttpTestingController;
  let harness: RouterTestingHarness;
  let changes: Subject<string | null>;

  beforeEach(async () => {
    changes = new Subject<string | null>();
    TestBed.configureTestingModule({
      providers: [
        provideHttpClient(), provideHttpClientTesting(),
        { provide: BookingCompletions, useValue: { changes } },
        provideRouter([
          { path: 'lich-hen', component: MyBookingsPage },
          { path: 'don-cua-toi/:id/thanh-toan', component: PaymentPage },
          { path: 'lich-hen/moi', component: NewBookingPage },
          { path: 'dat-lich/:id', component: NewBookingPage },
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
    await vi.waitFor(() => http.expectOne(req => req.url.includes('/bookings/availability?')).flush({
      slots: [
        { startsAt: page.date() + 'T09:00:00', endsAt: page.date() + 'T10:00:00' },
        { startsAt: page.date() + 'T13:45:00', endsAt: page.date() + 'T14:45:00' },
      ],
    }));
    await vi.waitFor(() => expect(page.slots().length).toBeGreaterThan(0));
    return page;
  }

  it('waits for the customer to enter an available time and submits that exact time', async () => {
    const page = await openNewBooking();
    await harness.fixture.whenStable();
    const form = harness.routeNativeElement!.querySelector('form')!;
    const time = form.querySelector<HTMLInputElement>('input[type="time"]')!;
    const submit = form.querySelector<HTMLButtonElement>('button[type="submit"]')!;
    expect(time.value).toBe('');
    expect(form.textContent).not.toContain('Đặt trước ít nhất');
    expect(time.step).toBe('900');
    expect(submit.disabled).toBe(true);
    time.value = '10:15';
    time.dispatchEvent(new Event('input'));
    await harness.fixture.whenStable();
    expect(form.textContent).toContain('Giờ này không khả dụng');
    expect(submit.disabled).toBe(true);
    await page.submit();
    http.expectNone('/api/auth/csrf');
    http.expectNone('/api/bookings');
    time.value = '13:45';
    time.dispatchEvent(new Event('input'));
    await harness.fixture.whenStable();
    expect(submit.disabled).toBe(false);
    expect(form.textContent).toContain('14:45');
    page.note = '  Gọi trước khi đến  ';
    const pending = page.submit();
    await vi.waitFor(() => http.expectOne('/api/auth/csrf').flush(null));
    const request = await vi.waitFor(() => http.expectOne('/api/bookings'));
    expect(request.request.method).toBe('POST');
    expect(request.request.body).toMatchObject({ serviceId: 's1', addressId: 'a1', revision: 3, note: 'Gọi trước khi đến' });
    expect(request.request.body.startsAt).toBe(`${page.date()}T13:45:00`);
    request.flush(detail());
    await pending;
    expect(TestBed.inject(Router).url).toBe('/don-cua-toi/b1/thanh-toan?moi=1');
    http.expectOne('/api/account/orders?bookingId=b1').flush([{ ...booking, addressText: booking.streetAddress }]);
    await vi.waitFor(() => expect(harness.routeNativeElement?.textContent).toContain('Chưa thanh toán'));
    expect(harness.routeNativeElement?.textContent).not.toContain('Đặt lịch thành công');
    expect(harness.routeNativeElement?.textContent).toContain('Thanh toán tiền mặt');
    expect(harness.routeNativeElement?.textContent).not.toContain('Chờ xác nhận thanh toán');
    expect(harness.routeNativeElement?.querySelector('a[href="/lich-hen/b1"]')).toBeTruthy();
  });

  it('retries only the payment lookup if checkout fails immediately after booking', async () => {
    const page = await openNewBooking();
    page.time = '09:00';
    const pending = page.submit();
    http.expectOne('/api/auth/csrf').flush(null);
    (await vi.waitFor(() => http.expectOne('/api/bookings'))).flush(detail());
    await pending;
    const lookup = '/api/account/orders?bookingId=b1';
    http.expectOne(lookup).flush(null, { status: 503, statusText: 'Unavailable' });
    await vi.waitFor(() => expect(harness.routeNativeElement?.textContent).toContain('tránh trùng lịch'));
    expect(harness.routeNativeElement?.querySelector('a[href="/lich-hen"]')).toBeTruthy();
    harness.routeNativeElement!.querySelector<HTMLButtonElement>('button')!.click();
    http.expectOne(lookup).flush([{ ...booking, addressText: booking.streetAddress }]);
    await vi.waitFor(() => expect(harness.routeNativeElement?.textContent).toContain('Chưa thanh toán'));
    expect(harness.routeNativeElement?.textContent).not.toContain('Đặt lịch thành công');
    http.expectNone('/api/bookings');
  });

  it('saves the first address in place, then loads its slots without creating a booking', async () => {
    const page = await harness.navigateByUrl('/dat-lich/s1', NewBookingPage);
    http.expectOne('/api/services/s1').flush(offer);
    http.expectOne('/api/account/addresses').flush([]);
    http.expectOne('/api/bookings/rules').flush(rules);
    (await vi.waitFor(() => http.expectOne('/api/areas'))).flush([{ id: 'z1', name: 'Trung tâm', active: true }]);
    await vi.waitFor(() => expect(harness.routeNativeElement?.querySelector('hc-address-form form')).toBeTruthy());
    const form = harness.routeNativeElement!.querySelector<HTMLFormElement>('hc-address-form form')!;
    const street = form.querySelector('textarea')!;
    street.value = address.streetAddress;
    street.dispatchEvent(new Event('input'));
    await harness.fixture.whenStable();
    expect(form.querySelector('button')!.disabled).toBe(false);
    form.querySelector('button')!.click();
    http.expectOne('/api/auth/csrf').flush(null);
    const save = await vi.waitFor(() => http.expectOne('/api/account/addresses'));
    expect(save.request.method).toBe('POST');
    expect(save.request.body).toEqual({ areaId: address.areaId, streetAddress: address.streetAddress, label: 'Nhà' });
    save.flush(address);
    const slots = await vi.waitFor(() => http.expectOne(req => req.url.includes('addressId=a1')));
    slots.flush({ slots: [{ startsAt: page.date() + 'T13:00:00', endsAt: page.date() + 'T14:00:00' }] });
    await vi.waitFor(() => expect(page.slots()).toEqual(['13:00']));
    expect(page.time).toBe('');
    expect(page.busy()).toBe(false);
    expect(page.address()).toEqual(address);
    expect(harness.routeNativeElement?.querySelector('hc-address-form')).toBeNull();
    expect(TestBed.inject(Router).url).toBe('/dat-lich/s1');
    http.expectNone('/api/bookings');
  });

  it('skips checkout for a zero-price visit and prevents duplicate submission', async () => {
    const page = await openNewBooking();
    page.time = '09:00';
    page.offer.set({ ...offer, priceVnd: 0 });
    const pending = page.submit();
    await page.submit();
    http.expectOne('/api/auth/csrf').flush(null);
    (await vi.waitFor(() => http.expectOne('/api/bookings'))).flush(detail({ priceVnd: 0 }));
    await pending;
    expect(TestBed.inject(Router).url).toBe('/lich-hen/b1?moi=1');
    http.expectOne('/api/bookings/b1').flush(detail({ priceVnd: 0, status: 'CONFIRMED' }));
    await vi.waitFor(() => expect(harness.routeNativeElement?.textContent).toContain('không phát sinh chi phí'));
    expect(harness.routeNativeElement?.textContent).toContain('Đặt lịch thành công');
    expect(harness.routeNativeElement?.querySelector('a[href*="thanh-toan"]')).toBeNull();
  });

  it('shows the new price when the service changed before submitting', async () => {
    const page = await openNewBooking();
    page.time = '09:00';
    const pending = page.submit();
    await vi.waitFor(() => http.expectOne('/api/auth/csrf').flush(null));
    const changed = { ...offer, priceVnd: 250000, revision: 4 };
    (await vi.waitFor(() => http.expectOne('/api/bookings')))
      .flush({ detail: 'Dịch vụ đã thay đổi.', service: changed }, { status: 409, statusText: 'Conflict' });
    await pending;
    expect(page.offer()?.priceVnd).toBe(250000);
    expect(page.priceUpdated()).toBe(true);
    expect(page.error()).toBe('Dịch vụ đã thay đổi.');
    http.expectOne(req => req.url.includes('/bookings/availability?')).flush({ slots: [] });
  });

  it('lets the customer click a free time and clears it when switching days, ignoring late results', async () => {
    const page = await openNewBooking();
    await harness.fixture.whenStable();
    const form = harness.routeNativeElement!.querySelector('form')!;
    form.querySelector<HTMLElement>('.times summary')!.click();
    const choices = form.querySelectorAll<HTMLButtonElement>('.time-grid button');
    expect(Array.from(choices, b => b.textContent)).toEqual(['09:00', '13:45']);
    choices[1].click();
    await harness.fixture.whenStable();
    expect(choices[1].getAttribute('aria-pressed')).toBe('true');
    expect(form.querySelector<HTMLInputElement>('input[type="time"]')!.value).toBe('13:45');
    const first = addDays(page.minDate(), 1);
    const second = addDays(first, 1);
    const older = page.pickDate(first);
    const previous = http.expectOne(req => req.url.endsWith('date=' + first));
    const newer = page.pickDate(second);
    http.expectOne(req => req.url.endsWith('date=' + second)).flush({
      slots: [{ startsAt: second + 'T13:30:00', endsAt: second + 'T14:30:00' }],
    });
    await newer;
    previous.flush({ slots: [{ startsAt: first + 'T09:00:00', endsAt: first + 'T10:00:00' }] });
    await older;
    expect(page.date()).toEqual(second);
    expect(page.slots()).toEqual(['13:30']);
    expect(page.time).toBe('');
    expect(page.timeAvailable).toBe(false);
  });

  it('preserves a reschedule reason and reloads slots when the selected time is taken', async () => {
    const fixture = TestBed.createComponent(VisitPicker);
    const picker = fixture.componentInstance;
    const day = addDays(picker.min, 1);
    const startsAt = day + 'T10:30:00';
    const current = day + 'T09:00:00';
    fixture.componentRef.setInput('booking', { ...booking, startsAt: current, revision: 3 });
    fixture.componentRef.setInput('purpose', 'RESCHEDULE');
    fixture.detectChanges();
    const opening = picker.show();
    http.expectOne('/api/bookings/rules').flush(rules);
    const url = '/api/bookings/b1/availability?date=' + day + '&purpose=RESCHEDULE';
    (await vi.waitFor(() => http.expectOne(url))).flush({
      slots: [{ startsAt: current, endsAt: day + 'T10:00:00' }, { startsAt, endsAt: day + 'T11:30:00' }],
    });
    await opening;
    expect(picker.slots().map(slot => slot.startsAt)).toEqual([startsAt]);
    picker.selected.set(startsAt);
    picker.reason = 'Bận buổi sáng';
    const pending = picker.save();
    await vi.waitFor(() => http.expectOne('/api/auth/csrf').flush(null));
    const request = await vi.waitFor(() => http.expectOne('/api/bookings/b1/reschedule'));
    expect(request.request.body).toEqual({ startsAt, expectedRevision: 3, reason: picker.reason });
    request.flush({ detail: 'Giờ đã có người đặt.' }, { status: 409, statusText: 'Conflict' });
    (await vi.waitFor(() => http.expectOne(url))).flush({ slots: [] });
    await pending;
    expect(picker.open()).toBe(true);
    expect(picker.reason).toBe('Bận buổi sáng');
    expect(picker.error()).toBe('Giờ đã có người đặt.');
    expect(picker.selected()).toBe('');
    expect(picker.slots()).toEqual([]);
  });

  it.each(['REPAIR', 'REWORK'] as const)('routes a newly scheduled %s according to its cost', async purpose => {
    const fixture = TestBed.createComponent(VisitPicker);
    const picker = fixture.componentInstance;
    const repair = purpose === 'REPAIR';
    fixture.componentRef.setInput('booking', { ...booking, status: 'COMPLETED' });
    fixture.componentRef.setInput('purpose', purpose);
    fixture.componentRef.setInput('approvedVnd', repair ? 80000 : null);
    fixture.componentRef.setInput('version', 2);
    fixture.componentRef.setInput('complaintId', 'w1');
    fixture.detectChanges();
    const day = addDays(picker.min, 1);
    const startsAt = day + 'T11:00:00';
    picker.slots.set([{ startsAt, endsAt: day + 'T12:00:00' }]);
    picker.selected.set(startsAt);
    const pending = picker.save();
    http.expectOne('/api/auth/csrf').flush(null);
    const request = await vi.waitFor(() => http.expectOne('/api/bookings/b1/' + (repair ? 'repair-booking' : 'rework')));
    expect(request.request.body).toEqual(repair ? { startsAt, version: 2 } : { startsAt, complaintId: 'w1' });
    request.flush({ id: 'b2' });
    await pending;
    if (repair) {
      expect(TestBed.inject(Router).url).toBe('/don-cua-toi/b2/thanh-toan?moi=1');
      http.expectOne('/api/account/orders?bookingId=b2').flush([{ ...booking, id: 'b2', priceVnd: 80000 }]);
      await vi.waitFor(() => expect(harness.routeNativeElement?.textContent).toContain('Chưa thanh toán'));
      expect(harness.routeNativeElement?.textContent).not.toContain('Đặt lịch thành công');
    } else {
      expect(TestBed.inject(Router).url).toBe('/lich-hen/b2?moi=1');
      http.expectOne('/api/bookings/b2').flush(detail({ id: 'b2', workKind: 'REWORK', paymentStatus: 'FREE', priceVnd: 0 }));
      await vi.waitFor(() => expect(harness.routeNativeElement?.textContent).toContain('Bảo hành miễn phí'));
      expect(harness.routeNativeElement?.querySelector('a[href*="thanh-toan"]')).toBeNull();
    }
  });

  it('submits a decision for every quote line without including the survey fee in the repair', async () => {
    const fixture = TestBed.createComponent(Quotes);
    fixture.componentRef.setInput('order', { ...booking, workKind: 'SURVEY', status: 'IN_PROGRESS' });
    fixture.componentRef.setInput('role', 'CUSTOMER');
    fixture.detectChanges();
    const page = fixture.componentInstance;
    const quote = { id: 'q1', status: 'SENT', version: 2, totalVnd: 280000, approvedVnd: null, createdMs: 100,
      items: [
        { id: 'labor', type: 'LABOR', quantity: 1, unitPrice: 80000, description: 'Công sửa', unit: 'lần', approved: null },
        { id: 'part', type: 'PART', quantity: 2, unitPrice: 100000, description: 'Ống dẫn', unit: 'm', approved: null },
      ] };
    http.expectOne('/api/bookings/b1/quotes').flush({ surveyFee: 150000, quotes: [quote] });
    await vi.waitFor(() => expect(page.summary()?.quotes.length).toBe(1));
    const current = page.summary()!.quotes[0];
    page.decisions = { labor: true };
    expect(page.complete(current)).toBe(false);
    expect(page.decide(current)).toBeUndefined();
    page.decisions['part'] = false;
    expect(page.chosenTotal(current)).toBe(80000);
    const pending = page.decide(current);
    await vi.waitFor(() => http.expectOne('/api/auth/csrf').flush(null));
    const request = await vi.waitFor(() => http.expectOne('/api/bookings/b1/quotes/2/decision'));
    expect(request.request.body).toEqual({ items: [
      { itemId: 'labor', approved: true }, { itemId: 'part', approved: false },
    ] });
    request.flush({ surveyFee: 150000, quotes: [{ ...quote, status: 'PARTIALLY_APPROVED', approvedVnd: 80000 }] });
    await pending;
    expect(page.summary()?.quotes[0].approvedVnd).toBe(80000);
    expect(page.canDecide(page.summary()!.quotes[0])).toBe(false);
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

  it('updates the completed filter and the open appointment without reloading another order', async () => {
    const history = await harness.navigateByUrl('/lich-hen', MyBookingsPage);
    http.expectOne('/api/bookings?status=&page=0&size=10').flush({ items: [], total: 0, page: 0, size: 10 });
    history.filter('COMPLETED');
    const previous = http.expectOne('/api/bookings?status=COMPLETED&page=0&size=10');
    const finished = detail({ status: 'COMPLETED', resultNote: 'Đã bàn giao' }, false);
    changes.next('b1');
    http.expectOne('/api/bookings?status=COMPLETED&page=0&size=10')
      .flush({ items: [finished.booking], total: 1, page: 0, size: 10 });
    previous.flush({ items: [], total: 0, page: 0, size: 10 });
    await vi.waitFor(() => expect(history.page()?.items[0].status).toBe('COMPLETED'));

    const page = await harness.navigateByUrl('/lich-hen/b1', BookingDetailPage);
    http.expectOne('/api/bookings/b1').flush(detail({ status: 'IN_PROGRESS' }, false));
    await vi.waitFor(() => expect(page.detail()?.booking.status).toBe('IN_PROGRESS'));
    changes.next('b2');
    http.expectNone('/api/bookings/b1');
    changes.next('b1');
    http.expectOne('/api/bookings/b1').flush(finished);
    (await vi.waitFor(() => http.expectOne('/api/bookings/b1/warranty'))).flush({ coverage: { status: 'UNKNOWN' }, visits: [] });
    http.expectOne('/api/bookings/b1/complaints').flush([]);
    expect(page.detail()?.booking.status).toBe('COMPLETED');
    expect(harness.routeNativeElement?.textContent).toContain('Đã bàn giao');
  });

  it('lets the customer cancel while allowed and shows the history', async () => {
    const page = await harness.navigateByUrl('/lich-hen/b1', BookingDetailPage);
    http.expectOne('/api/bookings/b1').flush(detail());
    await vi.waitFor(() => expect(harness.routeNativeElement?.textContent).toContain('Tạo yêu cầu đặt lịch'));
    expect(harness.routeNativeElement?.textContent).toContain('Đang chờ phân công');
    expect(harness.routeNativeElement?.querySelector('a[href="/don-cua-toi/b1/thanh-toan"]')?.textContent).toContain('Thanh toán');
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

  it('does not treat the new booking query parameter as proof of payment', async () => {
    await harness.navigateByUrl('/lich-hen/b1?moi=1', BookingDetailPage);
    http.expectOne('/api/bookings/b1').flush(detail({ status: 'CONFIRMED' }));
    await vi.waitFor(() => expect(harness.routeNativeElement?.textContent).toContain('Chưa thanh toán'));
    expect(harness.routeNativeElement?.textContent).not.toContain('Đặt lịch thành công');
  });

  it('keeps rescheduling available for a prepaid appointment and hides cancellation', async () => {
    await harness.navigateByUrl('/lich-hen/b1', BookingDetailPage);
    http.expectOne('/api/bookings/b1').flush({
      ...detail({ paymentStatus: 'PAID' }, false), customerMayReschedule: true,
    });
    await vi.waitFor(() => expect(harness.routeNativeElement?.textContent).toContain('Xem biên nhận'));
    expect(harness.routeNativeElement?.textContent).toContain('Đổi lịch');
    expect(harness.routeNativeElement?.querySelector('details.cancel')).toBeNull();
  });

  it('hides self-cancel close to the appointment', async () => {
    await harness.navigateByUrl('/lich-hen/b1', BookingDetailPage);
    http.expectOne('/api/bookings/b1').flush(detail({ status: 'CONFIRMED',
      technician: { id: 't1', fullName: 'Thợ Minh', phone: '0911111111' } }, false));
    await vi.waitFor(() => expect(harness.routeNativeElement?.textContent).toContain('Thợ Minh'));
    expect(harness.routeNativeElement?.querySelector('details.cancel')).toBeNull();
    expect(harness.routeNativeElement?.textContent).toContain('không thể tự hủy');
  });

  it('links a completed appointment to its own payment and then to its receipt', async () => {
    for (const paid of [false, true]) {
      await harness.navigateByUrl('/lich-hen/b1?notice=' + Number(paid), BookingDetailPage);
      http.expectOne('/api/bookings/b1').flush(detail({
        status: 'COMPLETED', paymentStatus: paid ? 'PAID' : 'UNPAID',
      }, false));
      (await vi.waitFor(() => http.expectOne('/api/bookings/b1/warranty'))).flush({ coverage: { status: 'UNKNOWN' }, visits: [] });
      http.expectOne('/api/bookings/b1/complaints').flush([]);
      await vi.waitFor(() => {
        const link = harness.routeNativeElement?.querySelector('a[href="/don-cua-toi/b1/thanh-toan"]');
        expect(link?.textContent).toContain(paid ? 'Xem biên nhận' : 'Thanh toán');
      });
    }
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
    expect(page.completing()).toBe('');
    vi.spyOn(window, 'confirm').mockReturnValueOnce(true);
    await page.collect(inProgress);
    http.expectNone('/api/technician/jobs/b1/payment');
    const collecting = page.collect({ ...inProgress, cashRequested: true });
    await vi.waitFor(() => http.expectOne('/api/auth/csrf').flush(null));
    (await vi.waitFor(() => http.expectOne('/api/technician/jobs/b1/payment'))).flush(null);
    const paid = { ...inProgress, paymentStatus: 'PAID' as const };
    (await vi.waitFor(() => http.expectOne('/api/technician/jobs?scope=active'))).flush([paid]);
    await collecting;
    page.openComplete(paid);
    page.resultNote = 'Đã vệ sinh, máy chạy êm';
    const completing = page.complete(paid);
    await vi.waitFor(() => http.expectOne('/api/auth/csrf').flush(null));
    const request = await vi.waitFor(() => http.expectOne('/api/technician/jobs/b1/complete'));
    expect(request.request.body).toEqual({ resultNote: 'Đã vệ sinh, máy chạy êm' });
    request.flush(detail({ status: 'COMPLETED' }));
    (await vi.waitFor(() => http.expectOne('/api/technician/jobs?scope=active'))).flush([]);
    await completing;
    expect(page.completing()).toBe('');
  });

  it('shows the backend reason when a job needs a photo before starting', async () => {
    const page = await harness.navigateByUrl('/cong-viec', TechnicianJobsPage);
    const confirmed = { ...booking, status: 'CONFIRMED' as const, requiresPhotos: true };
    http.expectOne('/api/technician/jobs?scope=active').flush([confirmed]);
    await vi.waitFor(() => expect(page.jobs()?.length).toBe(1));
    const starting = page.start(confirmed);
    await vi.waitFor(() => http.expectOne('/api/auth/csrf').flush(null));
    (await vi.waitFor(() => http.expectOne('/api/technician/jobs/b1/start')))
      .flush({ detail: 'Thợ cần nộp ảnh hiện trạng trước khi bắt đầu.', code: 'PHOTO_REQUIRED' }, { status: 409, statusText: 'Conflict' });
    (await vi.waitFor(() => http.expectOne('/api/technician/jobs?scope=active'))).flush([confirmed]);
    await starting;
    expect(page.error()).toContain('nộp ảnh hiện trạng');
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

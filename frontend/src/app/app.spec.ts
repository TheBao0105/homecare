import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { Router, provideRouter } from '@angular/router';
import { vi } from 'vitest';
import { App } from './app';
import { Account, Session } from './core/api';
import { Notifications } from './features/account/notifications';

describe('HomeCare navigation', () => {
  beforeEach(() => TestBed.configureTestingModule({
    imports: [App],
    providers: [provideRouter([]), provideHttpClient(), provideHttpClientTesting()],
  }));

  afterEach(() => TestBed.inject(HttpTestingController).verify());

  it('offers sign-in for visitors', async () => {
    const fixture = TestBed.createComponent(App);
    TestBed.inject(HttpTestingController).expectOne('/api/auth/me')
      .flush(null, { status: 401, statusText: 'Unauthorized' });
    await fixture.whenStable();
    const header = fixture.nativeElement.querySelector('header') as HTMLElement;
    expect(header.textContent).toContain('Đăng nhập');
    expect(header.textContent).not.toContain('Quản trị');
  });

  it('marks a complaint notification as read and opens the affected order for an admin', async () => {
    const http = TestBed.inject(HttpTestingController);
    const navigate = vi.spyOn(TestBed.inject(Router), 'navigate').mockResolvedValue(true);
    const session = TestBed.inject(Session);
    session.user.set({ id: 'admin', email: 'admin@example.test', fullName: 'Admin', phone: null, role: 'ADMIN' });
    const fixture = TestBed.createComponent(Notifications);
    fixture.detectChanges();
    const item = { id: 'n1', type: 'COMPLAINT_OPEN', bookingId: 'b1', complaintId: 't2', message: 'Phiếu mới', createdMs: 100, read: false };
    http.expectOne('/api/account/notifications?page=0&size=10').flush({ items: [item], total: 1, unread: 1 });
    await fixture.whenStable();
    const inbox = fixture.componentInstance;
    expect(inbox.inbox().unread).toBe(1);
    const pending = inbox.visit(item);
    http.expectOne('/api/auth/csrf').flush(null);
    const read = await vi.waitFor(() => http.expectOne('/api/account/notifications/n1/read'));
    expect(read.request.method).toBe('PATCH');
    read.flush(null);
    await pending;
    expect(inbox.inbox().unread).toBe(0);
    expect(inbox.inbox().items[0].read).toBe(true);
    expect(navigate).toHaveBeenCalledWith(['/khieu-nai'], { queryParams: { order: 'b1', notice: 'n1', ticket: 't2', done: null } });
    session.user.set(null);
    fixture.detectChanges();
    expect(inbox.inbox().items).toEqual([]);
  });

  it('offers the admin area for the administrator', async () => {
    const fixture = TestBed.createComponent(App);
    const admin: Account = { id: 'admin', email: 'admin@example.test', fullName: 'Admin', phone: null, role: 'ADMIN' };
    TestBed.inject(HttpTestingController).expectOne('/api/auth/me').flush(admin);
    await Promise.resolve();
    fixture.detectChanges();
    TestBed.inject(HttpTestingController).expectOne('/api/account/notifications?page=0&size=10')
      .flush({ items: [], total: 0, unread: 0 });
    await fixture.whenStable();
    const header = fixture.nativeElement.querySelector('header') as HTMLElement;
    expect(header.textContent).toContain('Quản trị');
    expect(header.textContent).toContain('Đăng xuất');
  });
});

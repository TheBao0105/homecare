import { signal } from '@angular/core';
import { TestBed } from '@angular/core/testing';
import { Router, provideRouter } from '@angular/router';
import { RouterTestingHarness } from '@angular/router/testing';
import { vi } from 'vitest';
import { routes } from './app.routes';
import { Account, HomeCareApi, Role, Session } from './core/api';

describe('HomeCare role guards', () => {
  async function openAs(role: Role | null, mutate = vi.fn(), mustChangePassword = false) {
    const user = signal<Account | null>(role
      ? { id: 'account', fullName: 'Test', phone: null, email: 'user@example.test', role, mustChangePassword }
      : null);
    TestBed.configureTestingModule({
      providers: [
        provideRouter(routes),
        { provide: Session, useValue: { user, refresh: async () => user() } },
        { provide: HomeCareApi, useValue: { get: async () => [], mutate } },
      ],
    });
    return RouterTestingHarness.create();
  }

  it('sends a visitor to sign in before opening a protected route', async () => {
    const harness = await openAs(null);
    await harness.navigateByUrl('/quan-tri');
    const router = TestBed.inject(Router);
    expect(router.url).toContain('/dang-nhap?');
    expect(router.parseUrl(router.url).queryParams['next']).toBe('/quan-tri');
  });

  it('returns visitors to the selected payment after signing in', async () => {
    const harness = await openAs(null);
    const payment = '/don-cua-toi/B1/thanh-toan';
    await harness.navigateByUrl(payment);
    const router = TestBed.inject(Router);
    expect(router.url).toContain('/dang-nhap?');
    expect(router.parseUrl(router.url).queryParams['next']).toBe(payment);
  });

  for (const role of ['ADMIN', 'TECHNICIAN'] as const) {
    it(`restricts a new ${role} to the password form before activation`, async () => {
      const harness = await openAs(role, vi.fn(), true);
      await harness.navigateByUrl('/quan-tri');
      expect(TestBed.inject(Router).url).toBe('/tai-khoan');
      expect(harness.routeNativeElement?.querySelector('details')?.open).toBe(true);
      expect(harness.routeNativeElement?.textContent).toContain('Đặt mật khẩu cá nhân');
      expect(harness.routeNativeElement?.textContent).not.toContain('Công việc được giao');
      expect(harness.routeNativeElement?.querySelector('[name="profileName"]')).toBeNull();
    });
  }

  it('edits an existing address in the shared form without overwriting the saved address before submission', async () => {
    const address = { id: 'a1', label: 'Nhà', areaId: 'z1', areaName: 'Trung tâm', streetAddress: '12 Lê Lợi', serviceable: true };
    const updated = { ...address, streetAddress: '24 Nguyễn Huệ' };
    const mutate = vi.fn().mockResolvedValue(updated);
    const harness = await openAs('CUSTOMER', mutate);
    vi.spyOn(TestBed.inject(HomeCareApi), 'get').mockImplementation(async path =>
      path === '/account/addresses' ? [address] : [{ id: 'z1', name: 'Trung tâm', active: true }]);
    await harness.navigateByUrl('/tai-khoan');
    const el = harness.routeNativeElement!;
    await vi.waitFor(() => expect(el.querySelector('.items li button')?.textContent).toContain('Sửa'));
    el.querySelector<HTMLButtonElement>('.items li button')!.click();
    const street = () => el.querySelector<HTMLTextAreaElement>('hc-address-form textarea');
    await vi.waitFor(() => expect(street()?.value).toBe(address.streetAddress));
    const field = street()!;
    field.value = updated.streetAddress;
    field.dispatchEvent(new Event('input'));
    await harness.fixture.whenStable();
    expect(el.querySelector('.items')?.textContent).toContain('12 Lê Lợi');
    el.querySelector<HTMLButtonElement>('hc-address-form [type="submit"]')!.click();
    await vi.waitFor(() => expect(el.querySelector('.items')?.textContent).toContain('24 Nguyễn Huệ'));
    expect(mutate).toHaveBeenCalledWith('PUT', '/account/addresses/a1',
      { areaId: 'z1', label: 'Nhà', streetAddress: '24 Nguyễn Huệ' });
    expect(el.querySelectorAll('.items li')).toHaveLength(1);
    expect(TestBed.inject(Router).url).toBe('/tai-khoan');
  });

  it('checks password confirmation and returns to login after a successful change', async () => {
    const mutate = vi.fn().mockResolvedValue(undefined);
    const harness = await openAs('ADMIN', mutate);
    await harness.navigateByUrl('/tai-khoan');
    const form = harness.routeNativeElement!.querySelector('hc-change-password form') as HTMLFormElement;
    const button = form.querySelector('button')!;
    function fill(name: string, value: string) {
      const input = form.elements.namedItem(name) as HTMLInputElement;
      input.value = value;
      input.dispatchEvent(new Event('input'));
      harness.detectChanges();
    }
    await harness.fixture.whenStable();
    fill('currentPassword', 'old-password');
    fill('newPassword', 'new-password');
    fill('confirmation', 'not-the-same');
    expect(button.disabled).toBe(true);
    expect(form.textContent).toContain('chưa khớp');
    fill('confirmation', 'new-password');
    expect(button.disabled).toBe(false);
    button.click();
    await harness.fixture.whenStable();
    expect(mutate).toHaveBeenCalledWith('PUT', '/account/password',
      { currentPassword: 'old-password', newPassword: 'new-password' });
    expect(TestBed.inject(Session).user()).toBeNull();
    expect(TestBed.inject(Router).url).toBe('/dang-nhap');
    expect(harness.routeNativeElement?.textContent).toContain('Đã đổi mật khẩu');
  });

  for (const role of ['CUSTOMER', 'TECHNICIAN', 'ADMIN'] as const) {
    it(`limits direct navigation and account content for ${role}`, async () => {
      const harness = await openAs(role);
      const router = TestBed.inject(Router);
      await harness.navigateByUrl('/quan-tri');
      expect(router.url).toBe(role === 'ADMIN' ? '/quan-tri' : '/tai-khoan');
      await harness.navigateByUrl('/dat-lich/service');
      expect(router.url).toBe(role === 'CUSTOMER' ? '/dat-lich/service' : '/tai-khoan');
      const payment = '/don-cua-toi/B1/thanh-toan';
      await harness.navigateByUrl(payment);
      expect(router.url).toBe(role === 'CUSTOMER' ? payment : '/tai-khoan');
      await harness.navigateByUrl('/tai-khoan?service=service');
      const text = harness.routeNativeElement?.textContent ?? '';
      expect(text).toContain('Đổi mật khẩu');
      expect(text.includes('Công việc được giao')).toBe(role === 'TECHNICIAN');
      expect(text.includes('Địa chỉ của tôi')).toBe(role === 'CUSTOMER');
    });
  }
});

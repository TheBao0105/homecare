import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { vi } from 'vitest';
import { CustomerList } from './customers';

describe('Customer administration', () => {
  it('paginates, filters and confirms before changing status', async () => {
    TestBed.configureTestingModule({
      providers: [provideHttpClient(), provideHttpClientTesting()],
    });
    const http = TestBed.inject(HttpTestingController);
    const fixture = TestBed.createComponent(CustomerList);
    const page = fixture.componentInstance;
    const customer = {
      id: 'c1',
      email: 'lan@example.test',
      fullName: 'Lan',
      phone: null,
      enabled: true,
    };
    const root: HTMLElement = fixture.nativeElement;
    const click = (text: string) => {
      const button = Array.from(root.querySelectorAll('button')).find(
        (item) => item.textContent.trim() === text,
      );
      expect(button).toBeDefined();
      button!.click();
      fixture.detectChanges();
    };
    const finishLoading = async () => {
      await vi.waitFor(() => expect(page.busy()).toBe(false));
      fixture.detectChanges();
    };
    http.expectOne('/api/admin/customers?page=0&size=10').flush({ items: [customer], total: 11 });
    await finishLoading();
    click('Trang sau');
    http.expectOne('/api/admin/customers?page=1&size=10').flush({ items: [customer], total: 11 });
    await finishLoading();
    page.query = ' Lan ';
    page.status = 'true';
    const search = page.search();
    const filtered = '/api/admin/customers?q=Lan&enabled=true&page=0&size=10';
    http.expectOne(filtered).flush({ items: [customer], total: 1 });
    await search;
    fixture.detectChanges();
    click('Khóa tài khoản');
    click('Hủy');
    http.expectNone('/api/auth/csrf');
    click('Khóa tài khoản');
    click('Xác nhận khóa');
    http.expectOne('/api/auth/csrf').flush(null);
    await Promise.resolve();
    const update = http.expectOne('/api/admin/customers/c1/status');
    expect(update.request.method).toBe('PUT');
    expect(update.request.body).toEqual({ enabled: false });
    update.flush({ ...customer, enabled: false });
    await vi.waitFor(() => expect(page.feedback()).toContain('Đã khóa'));
    http.expectOne(filtered).flush({ items: [], total: 0 });
    await finishLoading();
    expect(root.textContent).toContain('Đã khóa lan@example.test');
    expect(root.textContent).toContain('Không tìm thấy khách hàng');
    http.verify();
  });
});

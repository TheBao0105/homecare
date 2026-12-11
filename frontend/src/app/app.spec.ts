import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';
import { App } from './app';
import { Account } from './core/api';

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

  it('offers the admin area for the administrator', async () => {
    const fixture = TestBed.createComponent(App);
    const admin: Account = { id: 'admin', email: 'admin@example.test', fullName: 'Admin', phone: null, role: 'ADMIN' };
    TestBed.inject(HttpTestingController).expectOne('/api/auth/me').flush(admin);
    await fixture.whenStable();
    const header = fixture.nativeElement.querySelector('header') as HTMLElement;
    expect(header.textContent).toContain('Quản trị');
    expect(header.textContent).toContain('Đăng xuất');
  });
});

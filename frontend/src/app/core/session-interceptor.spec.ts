import { provideHttpClient, withInterceptors } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { Router, provideRouter } from '@angular/router';
import { RouterTestingHarness } from '@angular/router/testing';
import { HomeCareApi, Session } from './api';
import { sessionInterceptor } from './session-interceptor';
import { AuthPage } from '../features/auth/auth';
import { AccountPage } from '../features/account/account';

it('clears revoked sessions and saves the protected route without redirecting on bad credentials', async () => {
  TestBed.configureTestingModule({
    providers: [
      provideHttpClient(withInterceptors([sessionInterceptor])),
      provideHttpClientTesting(),
      provideRouter([
        { path: 'tai-khoan', component: AccountPage },
        { path: 'dang-nhap', component: AuthPage },
      ]),
    ],
  });
  const http = TestBed.inject(HttpTestingController);
  const session = TestBed.inject(Session);
  const router = TestBed.inject(Router);
  const api = TestBed.inject(HomeCareApi);
  session.user.set({
    id: 'id',
    email: 'user@example.test',
    fullName: 'Test',
    phone: null,
    role: 'ADMIN',
  });
  const harness = await RouterTestingHarness.create('/tai-khoan');
  const save = api.mutate('PUT', '/account/profile', { fullName: 'Test' });
  http.expectOne('/api/auth/csrf').flush(null);
  await Promise.resolve();
  http.expectOne('/api/account/profile').flush(null, { status: 401, statusText: 'Unauthorized' });
  await expect(save).rejects.toMatchObject({ status: 401 });
  await harness.fixture.whenStable();
  expect(session.user()).toBeNull();
  expect(router.url).toContain('/dang-nhap?');
  expect(router.parseUrl(router.url).queryParams['next']).toBe('/tai-khoan');
  const target = router.url;
  const login = session.login('user@example.test', 'wrong');
  http.expectOne('/api/auth/csrf').flush(null);
  await Promise.resolve();
  http.expectOne('/api/auth/login').flush(null, { status: 401, statusText: 'Unauthorized' });
  await expect(login).rejects.toMatchObject({ status: 401 });
  expect(router.url).toBe(target);
  http.verify();
});

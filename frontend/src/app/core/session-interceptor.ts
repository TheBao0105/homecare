import { HttpErrorResponse, HttpInterceptorFn } from '@angular/common/http';
import { inject } from '@angular/core';
import { Router } from '@angular/router';
import { tap } from 'rxjs';
import { Session } from './api';

export const sessionInterceptor: HttpInterceptorFn = (request, next) => {
  // Login errors belong to the form. Session checks are handled by refresh and the route guard.
  if (
    !request.url.startsWith('/api/') ||
    ['/api/auth/login', '/api/auth/me'].includes(request.url)
  ) {
    return next(request);
  }
  const session = inject(Session);
  const router = inject(Router);
  const user = session.user();
  return next(request).pipe(
    tap({
      error: (error: unknown) => {
        if (
          !(error instanceof HttpErrorResponse) ||
          error.status !== 401 ||
          !user ||
          session.user() !== user
        )
          return;
        session.user.set(null);
        if (!router.url.startsWith('/dang-nhap')) {
          void router.navigate(['/dang-nhap'], {
            queryParams: { next: router.url },
            replaceUrl: true,
          });
        }
      },
    }),
  );
};

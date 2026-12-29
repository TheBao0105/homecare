import { inject } from '@angular/core';
import { CanActivateFn, Router, Routes } from '@angular/router';
import { Role, Session } from './core/api';

function access(role?: Role): CanActivateFn {
  return async (_, state) => {
    const session = inject(Session);
    const router = inject(Router);
    try {
      const user = await session.refresh();
      if (user) {
        if (!role || (!user.mustChangePassword && user.role === role)) return true;
        return router.createUrlTree(['/tai-khoan']);
      }
    } catch {
      // A failed session check leaves the protected page inaccessible.
    }
    return router.createUrlTree(['/dang-nhap'], { queryParams: { next: state.url } });
  };
}

export const routes: Routes = [
  { path: '', pathMatch: 'full', redirectTo: 'dich-vu' },
  { path: 'dich-vu', loadComponent: () => import('./features/catalog/catalog').then(m => m.CatalogPage) },
  { path: 'dich-vu/:id', loadComponent: () => import('./features/catalog/catalog').then(m => m.ServicePage) },
  { path: 'dat-lich/:id', canActivate: [access('CUSTOMER')], loadComponent: () => import('./features/catalog/catalog').then(m => m.PrepareBookingPage) },
  { path: 'dang-nhap', loadComponent: () => import('./features/auth/auth').then(m => m.AuthPage) },
  { path: 'dang-ky', data: { register: true }, loadComponent: () => import('./features/auth/auth').then(m => m.AuthPage) },
  { path: 'tai-khoan', canActivate: [access()], loadComponent: () => import('./features/account/account').then(m => m.AccountPage) },
  { path: 'chon-gio', canActivate: [access('CUSTOMER')], loadComponent: () => import('./features/booking/new-booking').then(m => m.NewBookingPage) },
  { path: 'viec-cua-toi', canActivate: [access('TECHNICIAN')], loadComponent: () => import('./features/booking/technician-jobs').then(m => m.TechnicianJobsPage) },
  { path: 'don-cua-toi', canActivate: [access('CUSTOMER')], loadComponent: () => import('./features/orders/orders').then(m => m.OrdersPage) },
  { path: 'dieu-phoi', canActivate: [access('ADMIN')], loadComponent: () => import('./features/dispatch/dispatch').then(m => m.DispatchPage) },
  { path: 'tong-quan', canActivate: [access('ADMIN')], loadComponent: () => import('./features/dashboard/dashboard').then(m => m.DashboardPage) },
  { path: 'quan-tri', canActivate: [access('ADMIN')], loadComponent: () => import('./features/catalog-admin/admin').then(m => m.AdminPage) },
  // TV2 — đặt lịch và công việc kỹ thuật viên
  { path: 'lich-hen', canActivate: [access('CUSTOMER')], loadComponent: () => import('./features/booking/my-bookings').then(m => m.MyBookingsPage) },
  { path: 'lich-hen/moi', canActivate: [access('CUSTOMER')], loadComponent: () => import('./features/booking/new-booking').then(m => m.NewBookingPage) },
  { path: 'lich-hen/:id', canActivate: [access('CUSTOMER')], loadComponent: () => import('./features/booking/my-bookings').then(m => m.BookingDetailPage) },
  { path: 'cong-viec', canActivate: [access('TECHNICIAN')], loadComponent: () => import('./features/booking/technician-jobs').then(m => m.TechnicianJobsPage) },
  { path: '**', redirectTo: 'dich-vu' },
];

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

const newBooking = () => import('./features/booking/new-booking').then(m => m.NewBookingPage);
const technicianJobs = () => import('./features/booking/technician-jobs').then(m => m.TechnicianJobsPage);
const auth = () => import('./features/auth/auth').then(m => m.AuthPage);

export const routes: Routes = [
  { path: '', pathMatch: 'full', redirectTo: 'dich-vu' },
  { path: 'dich-vu', loadComponent: () => import('./features/catalog/catalog').then(m => m.CatalogPage) },
  { path: 'dich-vu/:id', loadComponent: () => import('./features/catalog/service').then(m => m.ServicePage) },
  { path: 'dang-nhap', loadComponent: auth },
  { path: 'dang-ky', data: { register: true }, loadComponent: auth },
  { path: 'tai-khoan', canActivate: [access()], loadComponent: () => import('./features/account/account').then(m => m.AccountPage) },

  { path: 'dat-lich/:id', canActivate: [access('CUSTOMER')], loadComponent: newBooking },
  { path: 'chon-gio', canActivate: [access('CUSTOMER')], loadComponent: newBooking },
  { path: 'lich-hen', canActivate: [access('CUSTOMER')], loadComponent: () => import('./features/booking/my-bookings').then(m => m.MyBookingsPage) },
  { path: 'lich-hen/moi', canActivate: [access('CUSTOMER')], loadComponent: newBooking },
  { path: 'lich-hen/:id', canActivate: [access('CUSTOMER')], loadComponent: () => import('./features/booking/booking-detail').then(m => m.BookingDetailPage) },
  { path: 'don-cua-toi', canActivate: [access('CUSTOMER')], loadComponent: () => import('./features/orders/orders').then(m => m.OrdersPage) },
  { path: 'don-cua-toi/:id/thanh-toan', canActivate: [access('CUSTOMER')], loadComponent: () => import('./features/orders/payment').then(m => m.PaymentPage) },

  { path: 'cong-viec', canActivate: [access('TECHNICIAN')], loadComponent: technicianJobs },
  { path: 'viec-cua-toi', canActivate: [access('TECHNICIAN')], loadComponent: technicianJobs },

  { path: 'dieu-phoi', canActivate: [access('ADMIN')], loadComponent: () => import('./features/dispatch/dispatch').then(m => m.DispatchPage) },
  { path: 'khieu-nai', canActivate: [access('ADMIN')], loadComponent: () => import('./features/dispatch/complaints').then(m => m.ComplaintsPage) },
  { path: 'tong-quan', canActivate: [access('ADMIN')], loadComponent: () => import('./features/dashboard/dashboard').then(m => m.DashboardPage) },
  { path: 'quan-tri', canActivate: [access('ADMIN')], loadComponent: () => import('./features/catalog-admin/admin').then(m => m.AdminPage) },
  { path: '**', redirectTo: 'dich-vu' },
];

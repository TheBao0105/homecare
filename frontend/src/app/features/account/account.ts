import { Component, inject, signal } from '@angular/core';
import { FormsModule, NgForm } from '@angular/forms';
import { ActivatedRoute, Router, RouterLink } from '@angular/router';
import { Account, Address, HomeCareApi, Role, Session, message } from '../../core/api';
import { onBookingCompleted } from '../../core/booking-completions';
import { AddressForm } from './address-form';
import { ChangePassword } from './change-password';

@Component({
  imports: [FormsModule, RouterLink, ChangePassword, AddressForm],
  templateUrl: './account.html',
  styleUrl: './account.css',
})
export class AccountPage {
  readonly session = inject(Session);
  readonly roleNames: Record<Role, string> = {
    ADMIN: 'Quản trị viên', CUSTOMER: 'Khách hàng', TECHNICIAN: 'Kỹ thuật viên',
  };
  private readonly api = inject(HomeCareApi);
  private readonly router = inject(Router);
  readonly returnService = this.session.user()?.role === 'CUSTOMER'
    ? inject(ActivatedRoute).snapshot.queryParamMap.get('service') : null;
  readonly loading = signal(false);
  readonly busy = signal(false);
  readonly error = signal('');
  readonly feedback = signal('');
  readonly addresses = signal<Address[]>([]);
  readonly editing = signal<Address | null>(null);
  readonly confirmArchive = signal<string | null>(null);
  profile = { fullName: this.session.user()?.fullName ?? '', phone: this.session.user()?.phone ?? '' };

  readonly assignments = signal<{bookingId: string; startsAt: string; endsAt: string}[]>([]);

  constructor() {
    if (this.session.user()?.mustChangePassword) return;
    if (this.session.user()?.role === 'CUSTOMER') void this.loadAddresses();
    if (this.session.user()?.role === 'TECHNICIAN') {
      this.loading.set(true);
      let version = 0;
      const loadAssignments = () => {
        const request = ++version;
        void this.api.get<{bookingId:string; startsAt:string; endsAt:string}[]>('/account/assignments')
          .then(items => { if (request === version) this.assignments.set(items); })
          .catch(e => { if (request === version) this.error.set(message(e,'Không tải được lịch.')); })
          .finally(() => { if (request === version) this.loading.set(false); });
      };
      onBookingCompleted(loadAssignments);
      loadAssignments();
    }
  }

  async saveProfile(form: NgForm) {
    if (form.invalid || this.busy()) return;
    await this.run(async () => {
      this.session.user.set(await this.api.mutate<Account>('PUT', '/account/profile', this.profile));
      this.feedback.set('Đã lưu hồ sơ.');
    });
  }

  addressSaved(address: Address) {
    this.addresses.update(items => [...items.filter(item => item.id !== address.id), address]
      .sort((a, b) => a.label.localeCompare(b.label, 'vi')));
    this.editing.set(null);
    this.error.set('');
    this.feedback.set('Đã lưu địa chỉ.');
    if (this.returnService) {
      void this.router.navigate(['/dat-lich', this.returnService], { queryParams: { address: address.id } });
    }
  }

  async archive(id: string) {
    if (this.busy()) return;
    await this.run(async () => {
      await this.api.mutate<void>('DELETE', '/account/addresses/' + id);
      this.addresses.update(items => items.filter(item => item.id !== id));
      if (this.editing()?.id === id) this.editing.set(null);
      this.confirmArchive.set(null);
      this.feedback.set('Đã xóa địa chỉ khỏi danh sách.');
    });
  }

  private async loadAddresses() {
    this.loading.set(true);
    try {
      this.addresses.set(await this.api.get<Address[]>('/account/addresses'));
    } catch (error) {
      this.error.set(message(error, 'Không tải được địa chỉ.'));
    } finally {
      this.loading.set(false);
    }
  }

  private async run(action: () => Promise<void>) {
    this.error.set('');
    this.feedback.set('');
    this.busy.set(true);
    try {
      await action();
    } catch (error) {
      this.error.set(message(error, 'Không lưu được thay đổi.'));
    } finally {
      this.busy.set(false);
    }
  }
}

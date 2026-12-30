import { Component, inject, signal } from '@angular/core';
import { FormsModule, NgForm } from '@angular/forms';
import { Router } from '@angular/router';
import { HomeCareApi, Session, message } from '../../core/api';

@Component({
  selector: 'hc-change-password',
  imports: [FormsModule],
  styleUrl: './change-password.css',
  templateUrl: './change-password.html',
})
export class ChangePassword {
  readonly session = inject(Session);
  private readonly api = inject(HomeCareApi);
  private readonly router = inject(Router);
  readonly error = signal('');
  readonly busy = signal(false);
  currentPassword = '';
  newPassword = '';
  confirmation = '';

  get validationError() {
    if (this.newPassword && this.newPassword === this.currentPassword) return 'Mật khẩu mới phải khác mật khẩu hiện tại.';
    if (new TextEncoder().encode(this.newPassword).length > 72) return 'Mật khẩu mới vượt quá 72 byte UTF-8.';
    if (this.confirmation && this.newPassword !== this.confirmation) return 'Mật khẩu nhập lại chưa khớp.';
    return '';
  }

  async submit(form: NgForm) {
    if (form.invalid || this.validationError || this.busy()) return;
    this.error.set('');
    this.busy.set(true);
    try {
      await this.api.mutate<void>('PUT', '/account/password', {
        currentPassword: this.currentPassword, newPassword: this.newPassword,
      });
      this.currentPassword = this.newPassword = this.confirmation = '';
      this.session.user.set(null);
      await this.router.navigate(['/dang-nhap'], { replaceUrl: true, state: { passwordChanged: true } });
    } catch (error) {
      this.error.set(message(error, 'Không thể đổi mật khẩu. Vui lòng thử lại.'));
    } finally {
      this.busy.set(false);
    }
  }
}

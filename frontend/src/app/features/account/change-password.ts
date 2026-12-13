import { Component, inject, signal } from '@angular/core';
import { FormsModule, NgForm } from '@angular/forms';
import { Router } from '@angular/router';
import { HomeCareApi, Session, message } from '../../core/api';

@Component({
  selector: 'hc-change-password',
  imports: [FormsModule],
  styles: `
    details { border-top: 1px solid var(--line); margin-top: 1.25rem; padding-top: 1rem; }
    summary { color: var(--brand); cursor: pointer; font-weight: 600; }
    form { margin-top: 1rem; }
    .notice { margin: 0; }
  `,
  template: `
    <details [open]="session.user()?.mustChangePassword === true">
      <summary>Đổi mật khẩu</summary>
      <form #form="ngForm" (ngSubmit)="submit(form)">
        <input type="hidden" name="username" autocomplete="username" [value]="session.user()?.email">
        <label>Mật khẩu hiện tại
          <input type="password" name="currentPassword" autocomplete="current-password"
                 [(ngModel)]="currentPassword" required maxlength="72">
        </label>
        <label>Mật khẩu mới
          <input type="password" name="newPassword" autocomplete="new-password"
                 [(ngModel)]="newPassword" required minlength="10" maxlength="72">
          <small>Dùng ít nhất 10 ký tự, tối đa 72 byte UTF-8.</small>
        </label>
        <label>Nhập lại mật khẩu mới
          <input type="password" name="confirmation" autocomplete="new-password"
                 [(ngModel)]="confirmation" required maxlength="72">
        </label>
        @if (validationError) {
          <p class="notice error" role="alert">{{ validationError }}</p>
        } @else if (error()) {
          <p class="notice error" role="alert">{{ error() }}</p>
        }
        <small>Sau khi đổi mật khẩu, bạn sẽ đăng xuất trên tất cả thiết bị.</small>
        <button type="submit" class="button button-primary" [disabled]="form.invalid || !!validationError || busy()">
          {{ busy() ? 'Đang cập nhật…' : 'Cập nhật mật khẩu' }}
        </button>
      </form>
    </details>
  `,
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

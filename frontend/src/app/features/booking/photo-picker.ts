import { Component, computed, inject, input, output, signal } from '@angular/core';
import { HomeCareApi, message } from '../../core/api';
import { Photo } from './booking-shared';

interface Selection {
  key: string;
  file: File;
  photo?: Photo;
  error?: string;
}

@Component({
  selector: 'hc-photo-picker',
  templateUrl: './photo-picker.html',
  styleUrl: './photo-picker.css',
})
export class PhotoPicker {
  private readonly api = inject(HomeCareApi);
  readonly label = input('Ảnh mô tả yêu cầu (không bắt buộc)');
  readonly target = input('/bookings/uploads');
  readonly limit = input(5);
  readonly disabled = input(false);
  readonly submitted = output<Photo>();
  readonly entries = signal<Selection[]>([]);
  readonly busy = signal(false);
  readonly error = signal('');
  readonly ids = computed(() => this.entries().flatMap(item => item.photo ? [item.photo.id] : []));
  readonly ready = computed(() => !this.busy() && this.entries().every(item => !!item.photo));

  async select(event: Event) {
    const input = event.target as HTMLInputElement;
    const files = Array.from(input.files ?? []);
    input.value = '';
    this.error.set('');
    if (files.length + this.entries().length > this.limit()) {
      this.error.set('Số ảnh vượt quá giới hạn. Hãy chọn ít ảnh hơn.');
      return;
    }
    const items = files.map(file => ({ key: crypto.randomUUID(), file }));
    this.entries.update(rows => [...rows, ...items]);
    for (const item of items) await this.send(item);
  }

  async send(item: Selection) {
    if (this.busy() || item.photo) return;
    this.busy.set(true);
    this.error.set('');
    item.error = undefined;
    try {
      if (!['image/png', 'image/jpeg'].includes(item.file.type) || item.file.size > 5 * 1024 * 1024 || !item.file.size) {
        item.error = 'Chọn ảnh JPEG hoặc PNG hợp lệ, tối đa 5 MB.';
        return;
      }
      const body = new FormData();
      body.append('file', item.file);
      body.append('requestId', item.key);
      const target = this.target();
      const photo = await this.api.mutate<Photo>('POST', target, body);
      if (target !== this.target()) return;
      if (this.target() === '/bookings/uploads') item.photo = photo;
      else {
        this.entries.update(rows => rows.filter(row => row !== item));
        this.submitted.emit(photo);
      }
    } catch (e) {
      item.error = message(e, 'Không tải được ảnh.');
    } finally {
      this.entries.update(rows => [...rows]);
      this.busy.set(false);
    }
  }

  async remove(item: Selection) {
    if (this.busy()) return;
    this.busy.set(true);
    this.error.set('');
    try {
      if (item.photo) await this.api.mutate('DELETE', '/bookings/uploads/' + item.photo.id);
      this.entries.update(rows => rows.filter(row => row !== item));
    } catch (e) {
      this.error.set(message(e, 'Chưa bỏ được ảnh, vui lòng thử lại.'));
    } finally {
      this.busy.set(false);
    }
  }
}

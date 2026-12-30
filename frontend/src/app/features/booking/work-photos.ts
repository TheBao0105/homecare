import { Component, computed, effect, inject, input, signal } from '@angular/core';
import { HomeCareApi, Role, message } from '../../core/api';
import { Photo, orderPath } from './booking-shared';
import { PhotoList } from './photo-list';
import { PhotoPicker } from './photo-picker';

@Component({
  selector: 'hc-work-photos',
  imports: [PhotoPicker, PhotoList],
  templateUrl: './work-photos.html',
  styleUrl: './work-photos.css',
})
export class WorkPhotos {
  private readonly api = inject(HomeCareApi);
  readonly role = input.required<Role>();
  readonly order = input.required<{ id: string; status: string; requiresPhotos?: boolean; photoCount?: number }>();
  readonly url = computed(() => orderPath(this.role(), this.order().id) + '/photos');
  readonly photos = signal<Photo[]>([]);
  readonly error = signal('');
  readonly uploadType = computed(() => {
    if (this.role() !== 'TECHNICIAN') return '';
    return this.order().status === 'CONFIRMED' ? 'BEFORE' : this.order().status === 'IN_PROGRESS' ? 'AFTER' : '';
  });
  readonly remaining = computed(() => 5 - this.photos().filter(p => p.kind === this.uploadType() && p.mine).length);

  constructor() {
    effect(onCleanup => {
      const booking = this.order();
      this.photos.set([]);
      this.error.set('');
      if (!booking.photoCount) return;
      let current = true;
      onCleanup(() => { current = false; });
      this.api.get<Photo[]>(this.url()).then(rows => {
        if (current) this.photos.update(items => [...rows, ...items.filter(item => !rows.some(p => p.id === item.id))]);
      }).catch(e => { if (current) this.error.set(message(e, 'Không tải được ảnh dịch vụ.')); });
    });
  }

  add(photo: Photo) {
    this.photos.update(rows => rows.some(p => p.id === photo.id) ? rows : [...rows, photo]);
  }
}

import { Component, input } from '@angular/core';
import { localStamp } from '../../core/booking';
import { Photo } from './booking-shared';

const labels = { CUSTOMER_REQUEST: 'Ảnh yêu cầu', BEFORE: 'Hiện trạng', AFTER: 'Kết quả', COMPLAINT: 'Minh chứng' };

@Component({
  selector: 'hc-photo-list',
  templateUrl: './photo-list.html',
  styleUrl: './photo-list.css',
})
export class PhotoList {
  readonly photos = input.required<Photo[]>();
  readonly labels = labels;
  readonly stamp = localStamp;
}

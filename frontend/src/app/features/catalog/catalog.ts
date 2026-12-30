import { Component, inject, signal } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { FormsModule } from '@angular/forms';
import { ActivatedRoute, Router, RouterLink } from '@angular/router';
import { Category, HomeCareApi, Offering, Session, message } from '../../core/api';
import { ServiceFacts } from './service-facts';

@Component({
  imports: [FormsModule, RouterLink, ServiceFacts],
  templateUrl: './catalog.html',
  styleUrl: './catalog.css',
})
export class CatalogPage {
  private readonly api = inject(HomeCareApi);
  private readonly router = inject(Router);
  readonly session = inject(Session);
  readonly categories = signal<Category[]>([]);
  readonly offers = signal<Offering[]>([]);
  readonly loading = signal(false);
  readonly error = signal('');
  readonly expanded = signal(false);
  readonly previewCount = 6;
  readonly icons = new Set(['cleaning', 'maintenance', 'repair']);
  query = '';
  category = '';
  private term = '';
  private request = 0;

  constructor() {
    void this.api.get<Category[]>('/categories').then(rows => this.categories.set(rows)).catch(() => {});
    inject(ActivatedRoute).queryParamMap.pipe(takeUntilDestroyed()).subscribe(params => {
      this.category = params.get('category') ?? '';
      this.term = this.query = params.get('q') ?? '';
      this.expanded.set(params.get('all') === '1');
      void this.load();
    });
  }

  categoryName(code: string) {
    return this.categories().find(category => category.code === code)?.name ?? code;
  }

  clearIfEmpty(value: string) {
    if (!value && this.term) this.search(this.category, '');
  }

  search(category = this.category, query = this.query.trim()) {
    if (category === this.category && query === this.term) {
      void this.load();
      return;
    }
    void this.router.navigate(['/dich-vu'], {
      queryParams: { category: category || null, q: query || null }, replaceUrl: true,
    });
  }

  // Show each trade in the first rows. Keep the server's order within a trade and in search results.
  private mixCategories(offers: Offering[]) {
    const counts = new Map<string, number>();
    const rows: Offering[][] = [];
    for (const offer of offers) {
      const row = counts.get(offer.categoryCode) ?? 0;
      (rows[row] ??= []).push(offer);
      counts.set(offer.categoryCode, row + 1);
    }
    return rows.flat();
  }

  async load() {
    const current = ++this.request;
    this.loading.set(true);
    this.error.set('');
    try {
      const rows = await this.api.search(this.category, this.term);
      if (current !== this.request) return;
      this.offers.set(this.category || this.term ? rows : this.mixCategories(rows));
    } catch (error) {
      if (current === this.request) this.error.set(message(error, 'Không tải được danh mục.'));
    } finally {
      if (current === this.request) this.loading.set(false);
    }
  }
}

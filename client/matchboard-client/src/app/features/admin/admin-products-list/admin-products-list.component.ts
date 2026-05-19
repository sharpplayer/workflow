import { Component, EventEmitter, inject, Output, signal, computed, effect, input } from '@angular/core';
import { CommonModule } from '@angular/common';
import { FormsModule } from '@angular/forms';
import { ProductView, ProductService, ProductsResponse } from '../../../core/services/product.service';

interface ValidationErrorRow {
    item: string;
    field: string;
    value: string;
    message: string;
    raw: string;
}

@Component({
    selector: 'admin-products-list',
    standalone: true,
    imports: [CommonModule, FormsModule],
    template: `
    <div class="list-container">
        <div class="list-toolbar">
            @if (locked() || selectedProduct()) {
                <input
                    type="text"
                    [value]="selectedProduct()?.name ?? filterText()"
                    readonly
                />
            } @else {
                <input
                    type="text"
                    placeholder="Filter by name..."
                    [ngModel]="filterText()"
                    (ngModelChange)="onFilterChange($event)"
                />
            }

            @if (!hasSelectionListener) {
                <button class="reload-button" type="button" (click)="loadProducts()" [disabled]="loading()">
                    Reload
                </button>
            }
        </div>

        @if (loading()) {
            <div>Loading...</div>
        } @else {
            @if (!error()) {
                @if (filteredProducts().length > 0 || (collapsed() && selectedProduct())) {
                    <table>
                        <thead>
                            <tr>
                                <th>Name</th>
                                <th>Sage Name</th>
                                <th>Enabled</th>
                            </tr>
                        </thead>
                        <tbody [class.collapsed]="collapsed()">
                            @if (collapsed() && selectedProduct(); as product) {
                                <tr class="selected">
                                    <td>{{ product.name }}</td>
                                    <td>{{ product.oldName }}</td>
                                    <td [class.status-yes]="product.enabled"
                                        [class.status-no]="!product.enabled">{{ product.enabled ? 'Yes' : 'No' }}</td>
                                </tr>
                            } @else {
                                @for (product of filteredProducts(); track product.name) {
                                    <tr
                                        [class.selectable]="hasSelectionListener"
                                        [class.selected]="selectedProduct() === product"
                                        (click)="selectProduct(product)"
                                    >
                                        <td>{{ product.name }}</td>
                                        <td>{{ product.oldName }}</td>
                                        <td>{{ product.enabled ? 'Yes' : 'No' }}</td>
                                    </tr>
                                }
                            }
                        </tbody>
                    </table>
                } @else {
                    @if (hasSelectionListener && filterText().length === 0) {
                        <div>Select a product.</div>
                    } @else {
                        <div>No products match "{{ filterText() }}".</div>
                    }
                }

                @if (!hasSelectionListener && validationErrorRows().length > 0) {
                    <div class="validation-errors" role="region" aria-label="Product validation errors">
                        <h3>Validation errors</h3>
                        <table class="validation-error-table">
                            <thead>
                                <tr>
                                    <th>Item</th>
                                    <th>Field</th>
                                    <th>Value</th>
                                    <th>Message</th>
                                </tr>
                            </thead>
                            <tbody>
                                @for (err of validationErrorRows(); track err.raw) {
                                    <tr>
                                        <td>{{ err.item }}</td>
                                        <td>{{ err.field }}</td>
                                        <td>{{ err.value }}</td>
                                        <td>{{ err.message }}</td>
                                    </tr>
                                }
                            </tbody>
                        </table>
                    </div>
                }
            } @else {
                <div class="error">{{ error() }}</div>
            }
        }
    </div>
    `,
    styleUrls: ['./admin-products-list.component.css']
})
export class AdminProductListComponent {
    private productService = inject(ProductService);

    @Output() productSelected = new EventEmitter<ProductView>();
    @Output() hasResults = new EventEmitter<boolean>();
    @Output() selectionCleared = new EventEmitter<void>();

    products = signal<ProductsResponse>({
        products: [],
        validationErrors: ''
    });
    loading = signal(true);
    error = signal('');
    filterText = signal('');
    selectedProduct = signal<ProductView | null>(null);
    collapsed = signal(false);
    selectedProductInput = input<ProductView | null>(null);
    locked = input(false);

    filteredProducts = computed(() => {
        const term = this.filterText().toLowerCase().trim();
        const all = this.products().products ?? [];
        return term
            ? all.filter(p => p.name?.toLowerCase().includes(term))
            : (this.hasSelectionListener ? [] : all);
    });
    validationErrorRows = computed(() => this.parseValidationErrors(this.products().validationErrors));

    get hasSelectionListener(): boolean {
        return this.productSelected.observed;
    }

    constructor() {
        this.loadProducts();
        effect(() => {
            this.hasResults.emit(this.filteredProducts().length > 0);
        });
        effect(() => {
            const selected = this.selectedProductInput();
            const isLocked = this.locked();

            this.selectedProduct.set(selected);
            this.collapsed.set(!!selected || isLocked);

            if (selected) {
                this.filterText.set(selected.name);
            } else if (!isLocked) {
                this.filterText.set('');
            }
        });
    }

    onFilterChange(value: string): void {
        if (this.locked()) return;
        this.filterText.set(value);
        if (this.collapsed()) {
            this.collapsed.set(false);
            this.selectionCleared.emit();
        }
    }

    selectProduct(product: ProductView): void {
        if (!this.productSelected.observed) return;
        this.selectedProduct.set(product);
        this.productSelected.emit(product);
        this.collapsed.set(true);
    }

    async loadProducts() {
        this.loading.set(true);
        this.error.set('');
        try {
            const res = await this.productService.loadProducts();
            this.products.set(res);
        } catch (err) {
            console.error(err);
            this.error.set('Failed to load products');
        } finally {
            this.loading.set(false);
        }
    }

    clearFilter(): void {
        this.filterText.set('');
        this.selectedProduct.set(null);
        this.collapsed.set(false);
        this.selectionCleared.emit();
    }

    private parseValidationErrors(errors: string): ValidationErrorRow[] {
        return (errors ?? '')
            .split(/;\s+(?=Bad value )/)
            .map(error => error.trim())
            .filter(error => error.length > 0)
            .map(error => {
                const parsed = /^Bad value (.*?) for (.*?) on item (.*?)\((.*)\)$/.exec(error);
                if (!parsed) {
                    return {
                        item: '-',
                        field: '-',
                        value: '-',
                        message: error,
                        raw: error
                    };
                }

                return {
                    value: parsed[1],
                    field: parsed[2],
                    item: parsed[3],
                    message: parsed[4],
                    raw: error
                };
            });
    }
}

import {
  Component,
  DestroyRef,
  computed,
  effect,
  inject,
  input,
  output,
  signal
} from '@angular/core';
import { CommonModule } from '@angular/common';
import {
  CdkDragDrop,
  DragDropModule,
  moveItemInArray
} from '@angular/cdk/drag-drop';
import { AdminPhaseComponent } from '../admin-phase/admin-phase.component';
import { Phase, PhaseParam, ProductService } from '../../../core/services/product.service';

export interface JobPhase {
  phase: Phase;
  specialInstruction: string;
  order: number;
  selectedForDelete?: boolean;
}

export interface PhasesSelected {
  phases: JobPhase[];
  params: PhaseParam[];
}

@Component({
  selector: 'admin-phases-list',
  standalone: true,
  imports: [CommonModule, DragDropModule, AdminPhaseComponent],
  template: `
    <div>
      <table class="phases-table">
        <colgroup>
          <col class="col-drag" />
          <col class="col-select" />
          <col class="col-phase" />
          <col class="col-description" />
          <col class="col-instruction" />
          <col class="col-empty" />
        </colgroup>
        <thead>
          <tr class="caption-row">
            <th colspan="6" class="caption-th">
              <div class="caption-bar">
                <button
                  type="button"
                  class="toggle-button"
                  (click)="tableExpanded.update(e => !e)"
                  aria-label="Toggle phases table"
                >
                  <span class="toggle-icon" [class.expanded]="tableExpanded()">▼</span>
                </button>

                <div class="caption-text">
                  Phases
                  <span class="phase-count">({{ phaseCount() }})</span>
                  and
                  <span class="clickable" (click)="tableExpanded.set(true)">
                    Special Instructions
                  </span>
                </div>
              </div>
            </th>
          </tr>
          <tr class="detail-header-row" [class.collapsed]="!tableExpanded()">
            <th class="drag-column"></th>
            <th class="select-column">Delete</th>
            <th>Phase</th>
            <th>Description</th>
            <th>Special Instruction</th>
            <th></th>
          </tr>
        </thead>

        <tbody
          cdkDropList
          [cdkDropListData]="visiblePhases()"
          (cdkDropListDropped)="drop($event)"
          [class.collapsed-section]="!tableExpanded()"
        >
          @for (jp of visiblePhases(); track jp.phase.id; let phaseIndex = $index) {
            <tr cdkDrag [cdkDragDisabled]="readOnly()" [class.marked-for-delete]="jp.selectedForDelete">
              <td class="drag-cell">
                <span
                  class="drag-handle"
                  cdkDragHandle
                  title="Drag to reorder"
                  aria-label="Drag to reorder"
                >
                  ⋮⋮
                </span>
              </td>

              <td class="select-cell">
                <input
                  type="checkbox"
                  [checked]="!!jp.selectedForDelete"
                  [disabled]="readOnly()"
                  (change)="toggleDeleteSelection(jp, $any($event.target).checked)"
                  aria-label="Select phase for deletion"
                />
              </td>

              <td>{{ phaseIndex + 1 }}</td>
              <td>{{ jp.phase.description }}</td>
              <td>
                <input
                  type="text"
                  class="special-instruction"
                  [value]="jp.specialInstruction"
                  [readonly]="readOnly()"
                  (input)="updateSpecialInstruction(jp, $any($event.target).value)"
                />
              </td>
              <td></td>
            </tr>
          }
        </tbody>

        <tfoot [class.collapsed-section]="!tableExpanded()">
          <tr>
            <td colspan="4">
              @if (phaseCount() === 0) {
                <span class="error-message">This product has no phases.</span>
              }
            </td>
            <td colspan="2" class="add-phase-row">
              @if (!readOnly()) {
                <button type="button" (click)="addPhase()">Add Phase</button>
              }
              <button
                type="button"
                (click)="deleteSelectedPhases()"
                [disabled]="readOnly() || selectedDeleteCount() === 0"
              >
                Delete Selected
              </button>
              <button
                type="button"
                (click)="savePhases()"
                [disabled]="readOnly() || !hasUnsavedChanges()"
              >
                Update Product
              </button>
            </td>
          </tr>
        </tfoot>
      </table>
    </div>

    @if (isModalOpen()) {
      <admin-phase
        [excludedPhaseIds]="excludedPhaseIds()"
        [machineFilter]="machineFilter()"
        [usageFilter]="phaseUsageFilter()"
        (close)="closeModal()"
        (phaseSelected)="onPhaseSelected($event)"
      />
    }

  `,
  styleUrl: './admin-phases-list.component.css'
})
export class AdminPhasesListComponent {
  protected readonly productService = inject(ProductService);
  private readonly destroyRef = inject(DestroyRef);

  readonly productId = input.required<number>();
  readonly machineFilter = input.required<number[]>();
  readonly readOnly = input(false);
  readonly phaseUsageFilter = input<number | null>(null);
  readonly phasesSelected = output<PhasesSelected>();

  protected readonly isModalOpen = signal(false);
  protected readonly editablePhases = signal<JobPhase[]>([]);
  protected readonly tableExpanded = signal(false);
  protected readonly hasUnsavedChanges = signal(false);

  protected readonly visiblePhases = computed(() => {
    const filter = this.phaseUsageFilter();

    return this.editablePhases().filter(jp =>
      filter === null || (jp.phase.usage & filter) === filter
    );
  });

  protected readonly excludedPhaseIds = computed(() =>
    this.editablePhases().map(jp => jp.phase.id)
  );

  protected readonly phaseCount = computed(() => this.visiblePhases().length);

  protected readonly selectedDeleteCount = computed(() =>
    this.visiblePhases().filter(jp => jp.selectedForDelete).length
  );

  private destroyed = false;

  constructor() {
    this.destroyRef.onDestroy(() => {
      this.destroyed = true;
    });

    effect(() => {
      const productId = this.productId();
      const machineFilter = this.machineFilter();

      void this.loadInitialPhases(productId);
    });

    effect(() => {
      this.phaseUsageFilter();

      this.emitFilteredParams();
    });
  }

  private async loadInitialPhases(productId: number): Promise<void> {
    const phasesFromService = await this.productService.loadProductPhases(productId);
    if (this.destroyed) return;
    if (productId !== this.productId()) return;

    const phases: JobPhase[] = phasesFromService
      .map((p, i) => ({
        phase: p,
        specialInstruction: '',
        order: i + 1,
        selectedForDelete: false
      }));

    this.editablePhases.set(phases);
    this.hasUnsavedChanges.set(false);
    this.tableExpanded.set(phases.length === 0 || this.tableExpanded());
    this.emitFilteredParams();
  }

  addPhase(): void {
    if (this.readOnly()) return;
    this.isModalOpen.set(true);
  }

  closeModal(): void {
    this.isModalOpen.set(false);
  }

  async onPhaseSelected(phase: Phase): Promise<void> {
    const resolvedPhase = await this.productService.resolvePhase(this.productId(), phase.id);

    if (this.destroyed) return;

    const nextOrder = this.editablePhases().length + 1;

    const jobPhase: JobPhase = {
      phase: {
        ...resolvedPhase,
        order: nextOrder
      },
      specialInstruction: '',
      order: nextOrder,
      selectedForDelete: false
    };

    this.editablePhases.set([...this.editablePhases(), jobPhase]);
    this.hasUnsavedChanges.set(true);

    this.closeModal();
    this.emitFilteredParams();
  }

  updateSpecialInstruction(jp: JobPhase, value: string): void {
    if (this.readOnly()) return;

    this.editablePhases.update(phases =>
      phases.map(p => (p === jp ? { ...p, specialInstruction: value } : p))
    );
    this.emitFilteredParams();
  }

  toggleDeleteSelection(jp: JobPhase, checked: boolean): void {
    if (this.readOnly()) return;

    this.editablePhases.update(phases =>
      phases.map(p => (p === jp ? { ...p, selectedForDelete: checked } : p))
    );
  }

  deleteSelectedPhases(): void {
    if (this.readOnly()) return;

    const selectedIds = new Set(
      this.visiblePhases()
        .filter(p => p.selectedForDelete)
        .map(p => p.phase.id)
    );

    if (selectedIds.size === 0) return;

    this.editablePhases.update(phases =>
      phases
        .filter(p => !selectedIds.has(p.phase.id))
        .map((p, i) => ({
          ...p,
          order: i + 1,
          selectedForDelete: false
        }))
    );

    this.hasUnsavedChanges.set(true);
    this.emitFilteredParams();
  }

  savePhases(): void {
    if (this.readOnly()) return;

    const phasesToSave = this.editablePhases().map(jp => ({
      ...jp.phase,
      order: jp.order
    }));

    this.productService.savePhases(this.productId(), phasesToSave)
      .then(() => {
        if (this.destroyed) return;
        this.hasUnsavedChanges.set(false);
      })
      .catch(err => console.error('Failed to save phases', err));
  }

  drop(event: CdkDragDrop<JobPhase[]>): void {
    if (this.readOnly()) return;

    if (event.previousIndex === event.currentIndex) {
      return;
    }

    this.editablePhases.update(phases => {
      const visible = this.visiblePhases();
      const updatedVisible = [...visible];
      moveItemInArray(updatedVisible, event.previousIndex, event.currentIndex);
      const visibleIds = new Set(visible.map(p => p.phase.id));
      let nextVisibleIndex = 0;
      const updated = phases.map(phase =>
        visibleIds.has(phase.phase.id) ? updatedVisible[nextVisibleIndex++] : phase
      );

      return updated.map((p, i) => ({
        ...p,
        order: i + 1
      }));
    });

    this.emitFilteredParams();
  }

  private emitFilteredParams(): void {
    if (this.destroyed) return;

    const editable = this.visiblePhases().map((jp, i) => ({
      ...jp,
      phase: {
        ...jp.phase,
        order: i + 1
      },
      order: i + 1
    }));

    const filtered = editable.flatMap(jp =>
      jp.phase.params
        .filter(p => p.input === 1 || p.input === 2)
        .map(p => ({
          ...p,
          phaseId: jp.phase.id,
          phaseNumber: jp.order
        }))
    );

    this.phasesSelected.emit({
      phases: editable,
      params: filtered
    });
  }

}

import { Component, computed, effect, inject, input, output, signal, ViewChild } from '@angular/core';
import { CommonModule } from '@angular/common';
import { FormsModule } from '@angular/forms';
import { Phase, PhaseParam, ProductService, ProductView } from '../../../core/services/product.service';
import { ConfigItem, ConfigService } from '../../../core/services/config.service';
import { AdminProductListComponent } from '../admin-products-list/admin-products-list.component';
import { AdminPhasesListComponent, JobPhase, PhasesSelected } from '../admin-phases-list/admin-phases-list.component';
import {
    AdminPhaseParamComponent,
    PhaseParamData,
    PhaseParamSelected,
    PhaseParamValidationError
} from '../admin-phase-param/admin-phase-param.component';
import { CrossJobParameters } from '../admin-jobs/admin-jobs.component';
import { ParamStatus } from '../../../core/services/job.service';
import { PromptService } from '../../../core/services/prompt.service';

export interface ProductSave {
    mode: 'add' | 'update';
    product: ProductView;
    phases: JobPhase[];
    params: PhaseParamSelected[];
    phaseUpdateScope: PhaseUpdateScope | null;
}

export type PhaseUpdateScope = 'job-only' | 'current-product' | 'all-products';

export const PHASE_PARAM_ID_QUANTITY = -1;
export const PHASE_PARAM_ID_PAYMENT = -2;
export const PHASE_PARAM_ID_CALLOFF = -3;
export const PHASE_PARAM_ID_FINISHED = -4;
export const PHASE_PARAM_ID_DUE_DATE = -5;
export const PHASE_PARAM_ID_CUSTOMER = -6;
export const PHASE_PARAM_ID_CARRIER = -7;
export const PHASE_PARAM_ID_MATERIAL = -8;
export const USAGE_FROM_CALL_OFF = 1;
export const USAGE_TO_CALL_OFF = 2;

export const PHASE_PARAM_QUANTITY: PhaseParam = {
    phaseId: 0,
    phaseParamId: PHASE_PARAM_ID_QUANTITY,
    phaseNumber: 0,
    paramName: 'Quantity',
    paramConfig: '',
    input: 1,
    evaluation: '(Input At Job Create)',
    type: 'int',
    optional: false
};

const PHASE_PARAM_PAYMENT: PhaseParam = {
    phaseId: 0,
    phaseParamId: PHASE_PARAM_ID_PAYMENT,
    phaseNumber: 0,
    paramName: 'Payment Confirmed',
    paramConfig: '',
    input: 1,
    evaluation: '(Input At Job Start)',
    type: 'date',
    value: '',
    optional: true
};

export const PHASE_PARAM_CALLOFF: PhaseParam = {
    phaseId: 0,
    phaseParamId: PHASE_PARAM_ID_CALLOFF,
    phaseNumber: 0,
    paramName: 'Call Off Stock Order',
    paramConfig: '',
    input: 1,
    evaluation: '(Input At Job Create)',
    type: 'boolean',
    value: 'false',
    optional: false
};

const PHASE_PARAM_FINISHED: PhaseParam = {
    phaseId: 0,
    phaseParamId: PHASE_PARAM_ID_FINISHED,
    phaseNumber: 0,
    paramName: 'Allocate From Stock',
    paramConfig: '',
    input: 1,
    evaluation: '(Input At Job Create)',
    type: 'boolean',
    value: 'false',
    optional: false
};

const PHASE_PARAM_DUE_DATE: PhaseParam = {
    phaseId: 0,
    phaseParamId: PHASE_PARAM_ID_DUE_DATE,
    phaseNumber: 0,
    paramName: 'Due',
    paramConfig: '',
    input: 1,
    evaluation: '(Input At Job Create)',
    type: 'date',
    optional: false
};

const PHASE_PARAM_CUSTOMER: PhaseParam = {
    phaseId: 0,
    phaseParamId: PHASE_PARAM_ID_CUSTOMER,
    phaseNumber: 0,
    paramName: 'Customer',
    paramConfig: 'customer',
    input: 1,
    evaluation: '(Select)',
    type: 'string[]',
    searchable: true,
    editable: false,
    optional: true
};

const PHASE_PARAM_CARRIER: PhaseParam = {
    phaseId: 0,
    phaseParamId: PHASE_PARAM_ID_CARRIER,
    phaseNumber: 0,
    paramName: 'Carrier',
    paramConfig: 'carrier',
    input: 1,
    evaluation: '(Select For Non Call Off)',
    type: 'string[]',
    searchable: true,
    editable: true,
    optional: true
};

export const PHASE_PARAM_MATERIAL: PhaseParam = {
    phaseId: 0,
    phaseParamId: PHASE_PARAM_ID_MATERIAL,
    phaseNumber: 0,
    paramName: 'Material Available',
    paramConfig: '',
    input: 1,
    evaluation: '(Input At Job Create)',
    type: 'boolean',
    value: 'true',
    optional: false
};

export const PHASE_PARAM_MAP: Map<number, PhaseParam> = new Map([
    [PHASE_PARAM_ID_QUANTITY, PHASE_PARAM_QUANTITY],
    [PHASE_PARAM_ID_PAYMENT, PHASE_PARAM_PAYMENT],
    [PHASE_PARAM_ID_CALLOFF, PHASE_PARAM_CALLOFF],
    [PHASE_PARAM_ID_FINISHED, PHASE_PARAM_FINISHED],
    [PHASE_PARAM_ID_DUE_DATE, PHASE_PARAM_DUE_DATE],
    [PHASE_PARAM_ID_CUSTOMER, PHASE_PARAM_CUSTOMER],
    [PHASE_PARAM_ID_CARRIER, PHASE_PARAM_CARRIER],
    [PHASE_PARAM_ID_MATERIAL, PHASE_PARAM_MATERIAL],
]);

@Component({
    selector: 'admin-job-page',
    standalone: true,
    imports: [
        CommonModule,
        FormsModule,
        AdminProductListComponent,
        AdminPhasesListComponent,
        AdminPhaseParamComponent
    ],
    template: `
        <div class="jobs-container">
            <admin-products-list
                #productsList
                [selectedProductInput]="selectedPart()?.product ?? null"
                [locked]="!!selectedPart() || readOnly()"
                (productSelected)="onProductSelected($event)"
                (hasResults)="hasResults = $event"
                (selectionCleared)="manualSelectedProduct.set(null)"
            />

            @if ((selectedPart()?.product ?? manualSelectedProduct()) && hasResults) {
                <admin-phases-list
                    #phasesList
                    [productId]="(selectedPart()?.product ?? manualSelectedProduct())!.id"
                    [machineFilter]="(selectedPart()?.product ?? manualSelectedProduct())!.machineIds"
                    [readOnly]="readOnly()"
                    [phaseUsageFilter]="phaseUsageFilter()"
                    (phasesSelected)="phaseSelected($event)"
                    (productPhasesChanged)="onProductPhasesChanged($event)"
                />

                <admin-phase-param
                    [phaseParams]="phaseParamsToShow()"
                    [validationErrors]="validationErrors()"
                    [readOnly]="readOnly()"
                    [readOnlyParamIds]="readOnlyParamIds()"
                    (paramsSelected)="paramsSelected($event)"
                />

                <div class="actions">
                    @if (!readOnly() && productPhasesChanged()) {
                        <label class="phase-update-scope">
                            Phase updates
                            <select
                                [ngModel]="phaseUpdateScope()"
                                (ngModelChange)="phaseUpdateScope.set($event)"
                            >
                                <option [ngValue]="null">Select how to save phase changes</option>
                                <option value="job-only">Update this job only</option>
                                <option value="current-product">Update this product only</option>
                                @if (hasPhaseDefinitionChanges()) {
                                    <option value="all-products">Update all products using edited phases</option>
                                }
                            </select>
                        </label>
                    }
                    <button (click)="cancelAdd()">Cancel</button>
                    @if (!readOnly()) {
                        <button [disabled]="!canAddProduct()" (click)="addProduct()">
                            {{ buttonText() }}
                        </button>
                    }
                </div>
            }
        </div>
    `,
    styleUrls: ['./admin-job.component.css']
})
export class AdminJobComponent {
    private configService = inject(ConfigService);
    private promptService = inject(PromptService);
    private productService = inject(ProductService);

    manualSelectedProduct = signal<ProductView | null>(null);
    phaseParamsToShow = signal<PhaseParamData[]>([]);
    selectedPhases = signal<JobPhase[]>([]);
    lastParamsSelected = signal<PhaseParamSelected[] | null>(null);
    validationErrors = signal<PhaseParamValidationError[]>([]);
    productPhasesChanged = signal(false);
    phaseUpdateScope = signal<PhaseUpdateScope | null>(null);

    productSave = output<ProductSave>();
    cancel = output<void>();
    crossJobParamsChanged = output<CrossJobParameters>();
    private cleanSnapshot = signal<string>('');
    private pendingEditHydration = false;

    private editSnapshot = computed(() => JSON.stringify({
        productId: this.effectiveSelectedProduct()?.id ?? null,
        phases: this.selectedPhases().map(p => ({
            id: p.phase.id,
            specialInstruction: p.specialInstruction,
            order: p.order
        })),
        params: this.lastParamsSelected() ?? []
    }));

    hasUnsavedChanges(): boolean {
        return this.editSnapshot() !== this.cleanSnapshot();
    }

    hasPendingChanges(): boolean {
        const params = this.lastParamsSelected();
        if (!params || this.getValidationErrors(params).length > 0) return false;

        return this.hasUnsavedChanges();
    }

    private markClean(): void {
        this.cleanSnapshot.set(this.editSnapshot());
    }

    hasResults = true;

    crossJobParams = input<CrossJobParameters>({
        jobId: 0,
        jobNumber: 0,
        paymentConfirmed: '',
        dueDate: '',
        customer: '',
        carrier: '',
        callOff: false,
        status: 0
    });

    selectedPart = input<ProductSave | null>(null);
    readOnly = input(false);
    lockCallOff = input(false);

    effectiveSelectedProduct = computed(() => {
        const part = this.selectedPart();
        return part ? part.product : this.manualSelectedProduct();
    });

    hasSelectedPhases = computed(() => this.selectedPhases().length > 0);
    isEditing = computed(() => !!this.selectedPart());
    buttonText = computed(() => this.isEditing() ? 'Update Job Part' : 'Add Job Part');
    hasPhaseDefinitionChanges = computed(() =>
        this.selectedPhases().some(jp => jp.phase.hasBreakingChanges)
    );
    phaseUsageFilter = computed(() => {
        const isToCallOffStockOrder = this.isCallOffSelected();
        const isFromCallOffStock = this.isAllocateFromStockSelected();

        if (isToCallOffStockOrder) return USAGE_TO_CALL_OFF;
        if (isFromCallOffStock) return USAGE_FROM_CALL_OFF;
        return null;
    });
    readOnlyParamIds = computed(() => {
        const ids: number[] = [];

        if (this.lockCallOff()) {
            ids.push(PHASE_PARAM_ID_CALLOFF);
        }

        if (this.isAllocateFromStockSelected()) {
            ids.push(PHASE_PARAM_ID_CALLOFF);
        }

        if (this.isCallOffSelected()) {
            ids.push(
                PHASE_PARAM_ID_PAYMENT,
                PHASE_PARAM_ID_CUSTOMER,
                PHASE_PARAM_ID_CARRIER,
                PHASE_PARAM_ID_FINISHED
            );
        }

        return ids;
    });

    @ViewChild('productsList') productsList!: AdminProductListComponent;
    @ViewChild('phasesList') phasesList?: AdminPhasesListComponent;

    canAddProduct = computed(() => {
        if (!this.hasSelectedPhases()) return false;

        const params = this.lastParamsSelected();
        if (!params) return false;

        if (this.getValidationErrors(params).length > 0) return false;
        if (this.productPhasesChanged() && !this.phaseUpdateScope()) return false;

        return !this.isEditing() || this.hasUnsavedChanges();
    });

    constructor() {
        queueMicrotask(() => this.markClean());

        effect(() => {
            const job = this.selectedPart();
            if (!job) return;

            this.loadJob(job);
        });

        effect(() => {
            const params = this.lastParamsSelected();

            if (!params) {
                this.validationErrors.set([]);
                return;
            }

            this.validationErrors.set(this.getValidationErrors(params));
        });
    }

    async onProductSelected(product: ProductView): Promise<void> {
        if (this.readOnly()) return;
        if (this.effectiveSelectedProduct()?.id === product.id) return;
        if (!await this.canDiscardChanges()) return;

        this.manualSelectedProduct.set(product);
        this.phaseParamsToShow.set([]);
        this.selectedPhases.set([]);
        this.lastParamsSelected.set(null);
        this.productPhasesChanged.set(false);
        this.phaseUpdateScope.set(null);
    }

    async phaseSelected(phases: PhasesSelected): Promise<void> {
        this.selectedPhases.set(phases.phases);

        if (this.phaseUpdateScope() === 'all-products' && !this.hasPhaseDefinitionChanges()) {
            this.phaseUpdateScope.set(null);
        }

        const cross = this.crossJobParams();
        const selected = this.selectedPart();

        const dateParam: PhaseParam = {
            ...PHASE_PARAM_DUE_DATE,
            value: this.getCurrentParamValue(PHASE_PARAM_ID_DUE_DATE, cross.dueDate)
        };
        const callOffParam: PhaseParam = { ...PHASE_PARAM_CALLOFF, value: this.isCallOffSelected() ? 'true' : 'false' };
        const paymentParam: PhaseParam = {
            ...PHASE_PARAM_PAYMENT,
            value: callOffParam.value === 'true'
                ? ''
                : this.getCurrentParamValue(PHASE_PARAM_ID_PAYMENT, cross.paymentConfirmed)
        };
        const customerParam: PhaseParam = {
            ...PHASE_PARAM_CUSTOMER,
            value: callOffParam.value === 'true'
                ? ''
                : this.getCurrentParamValue(PHASE_PARAM_ID_CUSTOMER, cross.customer)
        };
        const carrierParam: PhaseParam = {
            ...PHASE_PARAM_CARRIER,
            value: callOffParam.value === 'true'
                ? ''
                : this.getCurrentParamValue(PHASE_PARAM_ID_CARRIER, cross.carrier)
        };

        const params: PhaseParam[] = [
            dateParam,
            callOffParam,
            paymentParam,
            customerParam,
            carrierParam,
            PHASE_PARAM_QUANTITY,
            ...phases.params,
            { ...PHASE_PARAM_FINISHED, value: this.isAllocateFromStockSelected() ? 'true' : 'false' },
            PHASE_PARAM_MATERIAL
        ];

        let jobPartParams: PhaseParamSelected[] | null = this.lastParamsSelected()
            ?.map(p => ({ ...p })) ?? null;

        if (selected && selected.product.id === this.effectiveSelectedProduct()?.id) {
            const crossJobParamValueMap = new Map<number, string>([
                [paymentParam.phaseParamId, paymentParam.value ?? ''],
                [dateParam.phaseParamId, dateParam.value ?? ''],
                [customerParam.phaseParamId, customerParam.value ?? ''],
                [carrierParam.phaseParamId, carrierParam.value ?? ''],
                [callOffParam.phaseParamId, callOffParam.value ?? '']
            ]);

            const selectedParams = jobPartParams ?? selected.params;
            jobPartParams = selectedParams.map(p => ({
                ...p,
                value: crossJobParamValueMap.get(p.phaseParamId) ?? p.value
            }));
        }

        const rows = await this.buildPhaseParamRows(phases.phases, params, jobPartParams);
        const selectedParams = this.normalizeExclusiveJobPartParams(
            rows.map(row => this.toSelectedParam(row))
        );
        const selectedParamValueMap = new Map(
            selectedParams.map(p => [p.phaseParamId, p.value])
        );
        const normalizedRows = rows.map(row => ({
            ...row,
            value: selectedParamValueMap.get(row.phaseParamId) ?? row.value
        }));

        this.phaseParamsToShow.set(normalizedRows);

        this.lastParamsSelected.set(selectedParams);

        if (this.pendingEditHydration) {
            this.pendingEditHydration = false;
            queueMicrotask(() => this.markClean());
        }
    }

    paramsSelected(params: PhaseParamSelected[]): void {
        if (this.readOnly()) return;

        const normalizedParams = this.normalizeExclusiveJobPartParams(params);

        this.lastParamsSelected.set(normalizedParams);

        if (normalizedParams !== params) {
            const normalizedParamValueMap = new Map(
                normalizedParams.map(p => [p.phaseParamId, p.value])
            );

            this.phaseParamsToShow.update(rows =>
                rows.map(row =>
                    normalizedParamValueMap.has(row.phaseParamId)
                        ? {
                            ...row,
                            value: normalizedParamValueMap.get(row.phaseParamId) ?? row.value
                        }
                        : row
                )
            );
        }

        const errors = this.getValidationErrors(normalizedParams);
        if (errors.length > 0) {
            return;
        }

        const current = this.crossJobParams();

        const paymentParam = normalizedParams.find(p => p.phaseParamId === PHASE_PARAM_ID_PAYMENT)?.value ?? '';
        const dueDateParam = normalizedParams.find(p => p.phaseParamId === PHASE_PARAM_ID_DUE_DATE)?.value ?? '';
        const customerParam = normalizedParams.find(p => p.phaseParamId === PHASE_PARAM_ID_CUSTOMER)?.value ?? '';
        const carrierParam = normalizedParams.find(p => p.phaseParamId === PHASE_PARAM_ID_CARRIER)?.value ?? '';
        const callOffParam = normalizedParams.find(p => p.phaseParamId === PHASE_PARAM_ID_CALLOFF)?.value === 'true';

        const newValue: CrossJobParameters = {
            jobId: current.jobId,
            jobNumber: current.jobNumber,
            paymentConfirmed: paymentParam,
            dueDate: dueDateParam,
            customer: customerParam,
            carrier: carrierParam,
            callOff: callOffParam,
            status: current.status
        };

        const hasChanged =
            newValue.paymentConfirmed !== current.paymentConfirmed ||
            newValue.dueDate !== current.dueDate ||
            newValue.customer !== current.customer ||
            newValue.carrier !== current.carrier ||
            newValue.callOff !== current.callOff;

        if (hasChanged) {
            this.crossJobParamsChanged.emit(newValue);
        }
    }

    onProductPhasesChanged(changed: boolean): void {
        this.productPhasesChanged.set(changed);

        if (!changed) {
            this.phaseUpdateScope.set(null);
        } else if (this.phaseUpdateScope() === 'all-products' && !this.hasPhaseDefinitionChanges()) {
            this.phaseUpdateScope.set(null);
        }
    }

    async addProduct(): Promise<void> {
        if (this.readOnly()) return;

        const product = this.effectiveSelectedProduct();
        let params = this.lastParamsSelected()?.slice() ?? [];
        let phases = this.selectedPhases();

        if (!product) {
            console.error('No product selected!');
            return;
        }

        const errors = this.getValidationErrors(params);

        if (errors.length > 0) {
            console.error('Invalid params detected:', errors);
            return;
        }

        const scope = this.productPhasesChanged() ? this.phaseUpdateScope() : null;

        if (this.productPhasesChanged() && !scope) {
            console.error('Phase update scope must be selected.');
            return;
        }

        try {
            const materialized = await this.materializePhaseChanges(phases, params, scope);
            phases = materialized.phases;
            params = materialized.params;

            if (scope === 'all-products') {
                await Promise.all(
                    materialized.templateReplacements.map(replacement =>
                        this.productService.replacePhaseForAllProducts(
                            replacement.oldPhaseId,
                            replacement.newPhaseId
                        )
                    )
                );
            }

            if (scope === 'current-product' || scope === 'all-products') {
                await this.productService.savePhases(
                    product.id,
                    phases.map(jp => ({
                        ...jp.phase,
                        order: jp.order
                    }))
                );
                this.phasesList?.markProductPhasesClean();
            }
        } catch (err) {
            console.error('Failed to save phase updates', err);
            return;
        }

        this.productSave.emit({
            mode: this.isEditing() ? 'update' : 'add',
            product,
            phases,
            params,
            phaseUpdateScope: scope
        });

        this.productsList.clearFilter();
        this.reset();
    }

    cancelAdd(): void {
        this.cancel.emit();
        this.productsList.clearFilter();
        this.reset();
    }

    private loadJob(job: ProductSave): void {
        this.pendingEditHydration = true;
        this.selectedPhases.set([...job.phases]);
        this.lastParamsSelected.set(job.params.map(p => ({ ...p })));
        this.productPhasesChanged.set(false);
        this.phaseUpdateScope.set(null);
    }

    private canDiscardChanges(): Promise<boolean> {
        if (!this.hasUnsavedChanges()) {
            return Promise.resolve(true);
        }

        return this.promptService.confirm(
            'You have unsaved changes. Continue without saving them?',
            'Unsaved changes'
        );
    }

    private async buildPhaseParamRows(
        phases: JobPhase[],
        params: PhaseParam[],
        jobPartParams: PhaseParamSelected[] | null
    ): Promise<PhaseParamData[]> {
        const selectedMap = new Map(
            (jobPartParams ?? []).map(p => [p.phaseParamId, p.value])
        );

        const filtered = params.filter(p => this.isWrappedEvaluation(p));
        const result: PhaseParamData[] = [];

        for (const p of filtered) {
            let options: ConfigItem[] = [];
            let type = p.type ?? null;
            let def = '';

            if (p.paramConfig && !this.isPrimitive(p.paramConfig)) {
                if (p.paramConfig.startsWith('CHECK(')) {
                    def = p.paramConfig.substring(6, p.paramConfig.length - 1);
                    type = 'check';
                } else {
                    try {
                        const list = await this.configService.getList(p.paramConfig);
                        options = list.value;

                        if (p.input === 1 && options.length > 0 && !p.optional) {
                            def = options[0].key;
                        }
                    } catch (err) {
                        console.error(`Failed to load list for ${p.paramName} because config is ${p.paramConfig} type is ${p.type}`, err);
                    }
                }
            }

            const defaults: ConfigItem[] = [];

            const value = selectedMap.get(p.phaseParamId) ?? p.value ?? def;

            const finalOptions = [...options];

            if (
                value &&
                !finalOptions.some(o => o.key === value) &&
                !defaults.some(d => d.key === value)
            ) {
                finalOptions.unshift({ key: value, value });
            }

            result.push({
                phaseId: p.phaseId,
                phaseParamId: p.phaseParamId,
                phaseNumber: p.phaseNumber,
                key: p.paramName,
                value,
                paramConfig: p.paramConfig,
                type,
                options: [...defaults, ...finalOptions],
                input: p.input,
                searchable: p.searchable ?? false,
                editable: p.editable ?? false,
                optional: p.optional ?? false,
                status: type === 'check' ? ParamStatus.INITIALISED : ParamStatus.MATCHING,
                phaseUsage: phases.find(ph => ph.phase.id === p.phaseId)?.phase.usage ?? 0
            });
        }

        return result;
    }

    private toSelectedParam(param: PhaseParamData): PhaseParamSelected {
        return {
            phaseId: param.phaseId,
        phaseParamId: param.phaseParamId,
        clonedFromPhaseParamId: param.clonedFromPhaseParamId,
        phaseNumber: param.phaseNumber,
            key: param.key,
            value: param.value,
            input: param.input,
            phaseUsage: param.phaseUsage
        };
    }

    private isWrappedEvaluation(evaluation: PhaseParam): boolean {
        return evaluation.input === 1 && !!evaluation.evaluation &&
            evaluation.evaluation.trim().startsWith('(') &&
            evaluation.evaluation.trim().endsWith(')');
    }

    private getValidationErrors(params: PhaseParamSelected[]): PhaseParamValidationError[] {
        const errors: PhaseParamValidationError[] = [];

        const quantityParam = params.find(p => p.phaseParamId === PHASE_PARAM_ID_QUANTITY);
        if (quantityParam && (!/^\d+$/.test(quantityParam.value) || Number(quantityParam.value) <= 0)) {
            errors.push({
                phaseParamId: quantityParam.phaseParamId,
                message: 'Quantity must be a whole number greater than 0.'
            });
        }

        const dueDateParam = params.find(p => p.phaseParamId === PHASE_PARAM_ID_DUE_DATE);
        const today = new Date();
        today.setHours(0, 0, 0, 0);

        if (dueDateParam) {
            const selected = new Date(dueDateParam.value);

            if (isNaN(selected.getTime())) {
                errors.push({
                    phaseParamId: dueDateParam.phaseParamId,
                    message: 'Please enter a valid due date.'
                });
            } else if (this.crossJobParams().jobId === 0 && selected < today) {
                errors.push({
                    phaseParamId: dueDateParam.phaseParamId,
                    message: 'Due date cannot be in the past.'
                });
            }
        }

        const callOffParam = params.find(p => p.phaseParamId === PHASE_PARAM_ID_CALLOFF);
        const isCallOff = callOffParam?.value === 'true';

        const customerParam = params.find(p => p.phaseParamId === PHASE_PARAM_ID_CUSTOMER);
        if (customerParam) {
            const customerValue = Number(customerParam.value);

            if (isCallOff && customerValue > 0) {
                errors.push({
                    phaseParamId: customerParam.phaseParamId,
                    message: 'Customer must not be selected for call off jobs.'
                });
            }

            if (!isCallOff && customerValue <= 0) {
                errors.push({
                    phaseParamId: customerParam.phaseParamId,
                    message: 'Please select a customer.'
                });
            }
        }

        const paidParam = params.find(p => p.phaseParamId === PHASE_PARAM_ID_PAYMENT);
        const hasPaymentDate = !!paidParam?.value;

        if (isCallOff && hasPaymentDate && paidParam) {
            errors.push({
                phaseParamId: paidParam.phaseParamId,
                message: 'Payment should not be received for call off jobs.'
            });
        }

        const carrierParam = params.find(p => p.phaseParamId === PHASE_PARAM_ID_CARRIER);
        if (carrierParam) {
            const carrierValue = Number(carrierParam.value);

            if (isCallOff && carrierValue > 0) {
                errors.push({
                    phaseParamId: carrierParam.phaseParamId,
                    message: 'Carrier must not be selected for call off jobs.'
                });
            }

            if (!isCallOff && carrierValue <= 0) {
                errors.push({
                    phaseParamId: carrierParam.phaseParamId,
                    message: 'Please select a carrier.'
                });
            }
        }

        const emptyParams = params.filter(
            p => p.phaseParamId > 0 && p.input === 1 && !p.value
        );

        emptyParams.forEach(emptyParam => {
            errors.push({
                phaseParamId: emptyParam.phaseParamId,
                message: 'Please specify.'
            });
        });

        return errors;
    }

    reset(): void {
        this.manualSelectedProduct.set(null);
        this.selectedPhases.set([]);
        this.phaseParamsToShow.set([]);
        this.lastParamsSelected.set(null);
        this.validationErrors.set([]);
        this.hasResults = true;
        this.pendingEditHydration = false;
        this.productPhasesChanged.set(false);
        this.phaseUpdateScope.set(null);
        this.markClean();
    }

    private async materializePhaseChanges(
        phases: JobPhase[],
        params: PhaseParamSelected[],
        scope: PhaseUpdateScope | null
    ): Promise<{
        phases: JobPhase[];
        params: PhaseParamSelected[];
        templateReplacements: { oldPhaseId: number; newPhaseId: number }[];
    }> {
        if (!scope) {
            return { phases, params, templateReplacements: [] };
        }

        let nextPhases = phases.map(jp => ({
            ...jp,
            phase: {
                ...jp.phase,
                params: [...jp.phase.params]
            }
        }));
        let nextParams = params.map(p => ({ ...p }));
        const templateReplacements: { oldPhaseId: number; newPhaseId: number }[] = [];

        for (const jp of nextPhases) {
            if (!jp.phase.hasBreakingChanges) continue;

            const originalPhase = jp.phase;
            const sourcePhaseId = originalPhase.sourcePhaseId ?? originalPhase.id;
            const savedPhase = await this.productService.createPhase({
                ...originalPhase,
                clonedFromPhaseId: sourcePhaseId,
                params: originalPhase.params.map(param => ({
                    ...param,
                    clonedFromPhaseParamId: param.clonedFromPhaseParamId ?? null
                }))
            });

            nextParams = this.replacePhaseParamIds(nextParams, originalPhase, savedPhase);

            if (scope === 'all-products') {
                templateReplacements.push({
                    oldPhaseId: sourcePhaseId,
                    newPhaseId: savedPhase.id
                });
            }

            jp.phase = {
                ...savedPhase,
                order: originalPhase.order
            };
        }

        return { phases: nextPhases, params: nextParams, templateReplacements };
    }

    private replacePhaseParamIds(
        params: PhaseParamSelected[],
        originalPhase: Phase,
        savedPhase: Phase
    ): PhaseParamSelected[] {
        const paramIdMap = new Map<number, number>();

        originalPhase.params.forEach((param, index) => {
            const savedParam = savedPhase.params[index];

            if (savedParam) {
                paramIdMap.set(param.phaseParamId, savedParam.phaseParamId);
            }
        });

        return params.map(param => {
            if (param.phaseId !== originalPhase.id) return param;

            return {
                ...param,
                phaseId: savedPhase.id,
                phaseParamId: paramIdMap.get(param.phaseParamId) ?? param.phaseParamId,
                clonedFromPhaseParamId: param.phaseParamId
            };
        });
    }

    isPrimitive(config: string) {
        const normalized = config.toLowerCase();
        return normalized === 'photo' ||
            normalized === 'string' ||
            normalized === 'string[]' ||
            normalized === 'int' ||
            normalized === 'float' ||
            normalized === 'boolean' ||
            normalized.startsWith('range(');
    }

    private isCallOffSelected(): boolean {
        const localValue = this.lastParamsSelected()
            ?.find(p => p.phaseParamId === PHASE_PARAM_ID_CALLOFF)
            ?.value;

        return localValue !== undefined
            ? localValue === 'true'
            : this.crossJobParams().callOff;
    }

    private getCurrentParamValue(phaseParamId: number, fallback: string): string {
        return this.lastParamsSelected()
            ?.find(p => p.phaseParamId === phaseParamId)
            ?.value ?? fallback;
    }

    private isAllocateFromStockSelected(): boolean {
        return this.lastParamsSelected()
            ?.find(p => p.phaseParamId === PHASE_PARAM_ID_FINISHED)
            ?.value === 'true';
    }

    private normalizeExclusiveJobPartParams(params: PhaseParamSelected[]): PhaseParamSelected[] {
        const isCallOff = params.find(p => p.phaseParamId === PHASE_PARAM_ID_CALLOFF)?.value === 'true';
        const isAllocateFromStock = params.find(p => p.phaseParamId === PHASE_PARAM_ID_FINISHED)?.value === 'true';

        if (!isCallOff && !isAllocateFromStock) {
            return params;
        }

        const normalized = params.map(p => this.normalizeExclusiveJobPartParam(p, isCallOff, isAllocateFromStock));
        const changed = normalized.some((p, i) => p !== params[i]);

        return changed ? normalized : params;
    }

    private normalizeExclusiveJobPartParam(
        param: PhaseParamSelected,
        isCallOff: boolean,
        isAllocateFromStock: boolean
    ): PhaseParamSelected {
        if (
            isCallOff &&
            (param.phaseParamId === PHASE_PARAM_ID_CUSTOMER ||
                param.phaseParamId === PHASE_PARAM_ID_CARRIER ||
                param.phaseParamId === PHASE_PARAM_ID_PAYMENT) &&
            param.value !== ''
        ) {
            return { ...param, value: '' };
        }

        if (
            isCallOff &&
            param.phaseParamId === PHASE_PARAM_ID_FINISHED &&
            param.value !== 'false'
        ) {
            return { ...param, value: 'false' };
        }

        if (
            !isCallOff &&
            isAllocateFromStock &&
            param.phaseParamId === PHASE_PARAM_ID_CALLOFF &&
            param.value !== 'false'
        ) {
            return { ...param, value: 'false' };
        }

        return param;
    }
}

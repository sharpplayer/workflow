import { inject, Injectable, signal } from "@angular/core";
import { firstValueFrom } from "rxjs";
import { API_BASE_URL } from "../../app.config";
import { HttpClient, HttpErrorResponse } from "@angular/common/http";

export interface ConfigItem {
    key: string;
    value: string;
}

export interface RawConfig {
    name: string;
    type: string;
    value: string;
}

interface ConfigResponse {
    value: ConfigItem[];
    type: string;
}

interface RawConfigsResponse {
    configs: RawConfig[];
}

export interface MachineInput {
    id: number;
    name: string;
    group: string;
    thicknessSetup: number;
    edgeSetup: number;
    pitchSetup: number;
    profileSetup: number;
    majorProfileSetup: number;
}

interface MachineConfigResponse {
    value: MachineInput[];
    type: string;
}

@Injectable({ providedIn: 'root' })
export class ConfigService {

    private http = inject(HttpClient);

    async getList(config: string): Promise<ConfigResponse> {
        const res = await firstValueFrom(
            this.http.get<ConfigResponse>(`${API_BASE_URL}/api/config/${encodeURIComponent(config)}`)
        );
        return res;
    }

    async getMachineList(): Promise<MachineInput[]> {
        const res = await firstValueFrom(
            this.http.get<MachineConfigResponse>(`${API_BASE_URL}/api/config/machine`)
        );
        return res.value;
    }

    async getConfigs(): Promise<RawConfig[]> {
        const res = await firstValueFrom(
            this.http.get<RawConfigsResponse>(`${API_BASE_URL}/api/config`)
        );
        return res.configs;
    }

    async createConfig(config: RawConfig): Promise<RawConfig> {
        try {
            return await firstValueFrom(
                this.http.post<RawConfig>(`${API_BASE_URL}/api/config`, config, {
                    withCredentials: true
                })
            );
        } catch (err) {
            throw new Error(this.getErrorMessage(err, 'Failed to create configuration.'));
        }
    }

    async updateConfig(currentName: string, config: RawConfig): Promise<RawConfig> {
        try {
            return await firstValueFrom(
                this.http.patch<RawConfig>(
                    `${API_BASE_URL}/api/config/${encodeURIComponent(currentName)}`,
                    config,
                    { withCredentials: true }
                )
            );
        } catch (err) {
            throw new Error(this.getErrorMessage(err, 'Failed to update configuration.'));
        }
    }

    async updateMachine(machine: MachineInput): Promise<MachineInput> {
        try {
            return await firstValueFrom(
                this.http.patch<MachineInput>(
                    `${API_BASE_URL}/api/config/machine/${encodeURIComponent(machine.id)}`,
                    machine,
                    { withCredentials: true }
                )
            );
        } catch (err) {
            throw new Error(this.getErrorMessage(err, 'Failed to update machine.'));
        }
    }

    async addItem(configItem: string, body: any): Promise<ConfigItem> {
        const res = await firstValueFrom(
            this.http.post<ConfigItem>(
                `${API_BASE_URL}/api/config/${configItem.toLowerCase()}`,
                body,
                { withCredentials: true }
            )
        );

        return res;
    }

    private getErrorMessage(err: unknown, fallback: string): string {
        if (err instanceof HttpErrorResponse) {
            return err.error?.message || err.message || fallback;
        }

        if (err instanceof Error) {
            return err.message;
        }

        return fallback;
    }
}

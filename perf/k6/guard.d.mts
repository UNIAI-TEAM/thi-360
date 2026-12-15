export const DEFAULT_ALLOWED_HOSTS: string[];
export function checkBaseUrl(baseUrl: string | undefined, allowedHosts: string[]): { ok: true; host: string } | { ok: false; reason: string };
export function allowedHostsFrom(extra?: string): string[];
export function assertAllowedBaseUrl(baseUrl: string | undefined, allowedHosts: string[]): string;

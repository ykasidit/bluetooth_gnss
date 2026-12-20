// Ambient declarations for the type checker: the vendored MapLibre global and the bridge the shell injects.
declare const maplibregl: any;
declare const qrcode: any;
interface Window {
	btgnss?: { postMessage(s: string): void; onmessage: ((ev: { data: string }) => void) | null };
	btgnssReceive?: (data: unknown) => void;
	__pilot?: unknown;
}

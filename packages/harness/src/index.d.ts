import type { CapabilityDoc, DatasetDoc } from '@jkos/weave';

export type Catalog = Map<string, { id: string; label: string; datasets: Map<string, unknown>; capabilities: Map<string, unknown> }>;
export interface Message { role: 'system' | 'user' | 'assistant' | 'tool'; content: string; tool_name?: string; tool_calls?: unknown[] }
export interface ToolCall { name: string; arguments: Record<string, unknown> }
/** One write, as the person is asked about it. */
export interface Proposal { app: string; appLabel: string; action: string; label: string; /** The row it changes, by the name its app gave it; null for something new. */ subject: string | null; body: Record<string, unknown>; destructive: boolean }
export interface HarnessEvent { type: 'read' | 'act' | 'done' | 'declined' | 'error'; app?: string; label?: string; text?: string }

export const MAX_STEPS: number;
export function buildCatalog(apps: { id: string; label: string; datasets?: DatasetDoc | null; capabilities?: CapabilityDoc | null }[]): Catalog;
export function systemPrompt(catalog: Catalog, now: { day: string; weekday: string; time: string }): string;
export function toolsFor(catalog: Catalog): unknown[];
export function checkBody(cap: object, raw: unknown): { body?: Record<string, unknown>; error?: string };
export function shapeRead(def: object, data: unknown, args: Record<string, unknown>): { answer?: Record<string, unknown>; error?: string };
export function trimHistory(messages: Message[], max?: number): Message[];
export function runTurn(o: {
  catalog: Catalog; history?: Message[]; text: string; now: { day: string; weekday: string; time: string };
  think: (o: { messages: Message[]; tools: unknown[] }) => Promise<{ content: string; tool_calls?: ToolCall[] }>;
  read: (app: string, dataset: string, params: Record<string, unknown>) => Promise<{ data?: unknown; error?: string }>;
  act: (app: string, action: string, body: Record<string, unknown>) => Promise<{ ok: boolean; data?: unknown; error?: string }>;
  confirm: (p: Proposal) => Promise<boolean>;
  onEvent?: (e: HarnessEvent) => void;
  /** Names of the rows read so far. Keep one Map beside `history`. */
  seen?: Map<string, string>;
  signal?: AbortSignal;
}): Promise<{ answer: string; history: Message[]; done: { app: string; action: string; body: Record<string, unknown> }[] }>;

import type { CapabilityDoc, DatasetDoc } from '@jkos/weave';

export type Catalog = Map<string, { id: string; label: string; datasets: Map<string, unknown>; capabilities: Map<string, unknown> }>;
export interface Message { role: 'system' | 'user' | 'assistant' | 'tool'; content: string; tool_name?: string; tool_calls?: unknown[] }
export interface ToolCall { name: string; arguments: Record<string, unknown> }
/** One row's change. `subject` is the name its app gave the row, null for something new. `shown`
 *  has the words for values the person cannot read: the playlist's songs for their ids. */
export interface Change { subject: string | null; body: Record<string, unknown>; shown: Record<string, string> }
/** What the person is asked about once: one change, or several of the same action. The first one's
 *  fields are repeated on the proposal itself; `changes` has them all, and a yes covers them all. */
export interface Proposal extends Change { app: string; appLabel: string; action: string; label: string; destructive: boolean; changes: Change[] }
/** How to take one confirmed change back. Opaque to the host, which only keeps it. */
export interface Undo { app: string; label: string; changes: { action: string; subject: string | null; body: Record<string, unknown> }[] | null }
export interface HarnessEvent { type: 'read' | 'act' | 'done' | 'declined' | 'error'; app?: string; label?: string; text?: string }

export const MAX_STEPS: number;
export function buildCatalog(apps: { id: string; label: string; datasets?: DatasetDoc | null; capabilities?: CapabilityDoc | null }[]): Catalog;
export function systemPrompt(catalog: Catalog, now: { day: string; weekday: string; time: string }): string;
export function toolsFor(catalog: Catalog): unknown[];
export function checkBody(cap: object, raw: unknown, opts?: { today?: string }): { body?: Record<string, unknown>; error?: string };
export function shapeRead(def: object, data: unknown, args: Record<string, unknown>, opts?: { today?: string; more?: Record<string, object> }): { answer?: Record<string, unknown>; error?: string };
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
  /** The changes made so far, newest last. Keep one list beside `history`; `undo` pops it. */
  undo?: Undo[];
  signal?: AbortSignal;
}): Promise<{ answer: string; history: Message[]; done: { app: string; action: string; body: Record<string, unknown> }[] }>;

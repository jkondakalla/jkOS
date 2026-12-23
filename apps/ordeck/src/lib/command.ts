/** lib/command.ts — run a capability by its app and id, for ORDECK's own code (a widget's
 *  command goes through the renderer). A door that dedups gets its own key each time. */
import { fetchCapabilities, getCapability, runCommand, suiteApp, type AppId, type CommandResult } from '@jkos/weave';

export async function command(appId: AppId, id: string, body: Record<string, unknown>): Promise<CommandResult> {
  const app = suiteApp(appId), cap = getCapability(await fetchCapabilities(appId), id);
  if (!app || !cap) return { ok: false, status: 0, error: `${app?.label ?? appId} is not available.` };
  const key = (cap.body ?? []).some((f) => f.name === 'idempotency_key') ? { idempotency_key: crypto.randomUUID() } : {};
  return runCommand(app, cap, { ...body, ...key });
}

/** Everything a model needs to write an ORDECK card, built from the manifest and the apps' declarations. */
export function widgetBrief(o: { docs: Record<string, { datasets?: object | null; capabilities?: object | null }>; request?: string }): string;
/** The widget JSON inside a pasted answer (a code block, or words around it); the text unchanged when there is none. */
export function widgetIn(text: string): string;
export const BRIEF_EXAMPLES: object[];

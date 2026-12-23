// brief.js — everything a model needs to write an ORDECK card, in one text.
//
// Built from the manifest and from the apps' own declarations at the moment it is asked
// for, so it cannot describe a node or a field that is not there. The Workshop copies it for
// Claude, `pnpm widget brief` prints it, and `pnpm widget skill` packs it as a Claude skill.
// Whoever writes the card, it is held to the same two checks when it comes back.
//
// It describes what may be PUBLISHED (validate.js checkPublished): no host slices, molecules,
// parts, pages or host actions, because nothing a server vouches for stands behind those.
import { NODES, FRAME, SOURCES, TONES, ICON_NAMES, LIMITS, TIER_COLS, STATE_TYPES } from './manifest.js'
import { FORMATS } from '@jkos/weave/binding'

const NOT_PUBLISHED = new Set(['use'])
const publishable = Object.keys(NODES).filter((t) => NODES[t].kind !== 'molecule' && !NOT_PUBLISHED.has(t))

const ICONS = ICON_NAMES.join('|')
const prop = ([name, p]) => {
  const values = p.type === 'enum' ? ` ${p.values.join('|')}` : p.type === 'tone' ? ' tone' : p.type === 'binding' ? '' : ` ${p.type}`
  return `${name}${p.required ? '*' : ''}${values}${p.row ? ' ($)' : ''}`
}
function node(t) {
  const n = NODES[t]
  const place = n.placement?.outside ? ` In a form with field, anywhere else with ${n.placement.outside}.` : n.placement?.form === 'inside' ? ' Only inside a form.' : ''
  const one = (n.oneOf ?? []).map((g) => ` Exactly one of ${g.join(' or ')}.`).join('')
  const on = Object.keys(n.events ?? {}).length ? ` on: ${Object.keys(n.events).join(', ')}.` : ''
  return `- ${t}: ${n.hint ?? n.label}. ${Object.entries(n.props).filter(([k]) => k !== 'on').map(prop).join(', ')}.${one}${place}${on}`
}

const fieldText = (f, deep = true) => `${f.name}${f.required ? '*' : ''}:${f.type}${f.enum ? `(${f.enum.join('|')})` : ''}${deep && Array.isArray(f.item) ? `[${f.item.map((x) => fieldText(x, false)).join(' ')}]` : ''}`
const params = (path) => [...path.matchAll(/:(\w+)/g)].map((m) => `${m[1]}*`)

function appText(id, { datasets, capabilities }) {
  const out = [`## ${id}`]
  for (const d of datasets?.datasets ?? []) {
    if (!d.item?.length) continue
    const p = [...params(d.path), ...(d.filters ?? []).filter((f) => !params(d.path).includes(`${f.name}*`)).map((f) => `${f.name}${f.required ? '*' : ''}`)]
    out.push(`- dataset ${d.id} (${d.cardinality === 'one' ? 'one document' : 'a list'}): ${d.label}.${p.length ? ` params: ${p.join(', ')}.` : ''} fields: ${d.item.map((f) => fieldText(f)).join(', ')}`)
  }
  for (const c of capabilities?.capabilities ?? []) {
    if (c.ai === false) continue
    const body = (c.body ?? []).filter((f) => f.ai !== false && f.name !== 'idempotency_key')
    const inPath = [...c.path.matchAll(/:(\w+)/g)].map((m) => m[1]).filter((n) => !body.some((f) => f.name === n)).map((name) => ({ name, type: 'string', required: true }))
    out.push(`- capability ${c.id}: ${c.label}. body: ${[...inPath, ...body].map((f) => fieldText(f)).join(', ') || 'none'}${c.resolves ? `. Answers later; $result: ${c.resolves.map((f) => fieldText(f)).join(', ')}` : ''}`)
  }
  return out.length > 1 ? out.join('\n') : null
}

/** Two cards that pass both checks, whichever apps are there (the package's test holds them to it). */
export const BRIEF_EXAMPLES = [
  {
    id: 'claude-open-tasks', label: 'Open tasks',
    sizing: { desktop: { w: 4, h: 6 }, mobile: { w: 2, h: 5 }, min: { w: 3, h: 4 } },
    spec: {
      frame: { eyebrow: 'OPEN TASKS', source: 'BEIGEBOARD', empty: 'Nothing open.' },
      sources: { items: { kind: 'dataset', app: 'beigeboard', dataset: 'items', params: { completed: false }, poll: 120 } },
      body: { t: 'rows', from: { src: 'items' }, title: { src: '$', path: 'title' }, detail: { src: '$', path: 'due_date', fmt: 'date' }, max: 8 },
    },
  },
  {
    id: 'claude-quick-note', label: 'Quick add',
    sizing: { desktop: { w: 4, h: 4 }, mobile: { w: 2, h: 4 }, min: { w: 3, h: 3 } },
    spec: {
      frame: { eyebrow: 'QUICK ADD', source: 'BEIGEBOARD' },
      body: {
        t: 'form', submit: 'ADD',
        cmd: { app: 'beigeboard', capability: 'createItem', body: { title: { src: '$form', path: 'title' }, due_date: { src: '$form', path: 'due' } } },
        children: [{ t: 'input', field: 'title', placeholder: 'What needs doing?' }, { t: 'input', field: 'due', itype: 'date' }],
      },
    },
  },
]

/** @param {{ docs: Record<string, {datasets?: object|null, capabilities?: object|null}>, request?: string }} o */
export function widgetBrief({ docs, request = '' }) {
  const patterns = publishable.filter((t) => NODES[t].kind === 'pattern')
  const rest = publishable.filter((t) => NODES[t].kind !== 'pattern')
  return `# Make a card for ORDECK

ORDECK is the home screen of jkOS, a private suite of apps. A card is one JSON object. It draws data the apps declare and may run actions they declare. There is no code, HTML or CSS in it.

Answer with the finished JSON in one \`\`\`json block, then one sentence on what it shows. Use only the node kinds, apps, datasets, fields and capabilities listed here: the card is checked against them, and one wrong name refuses it. If the data for the request is not listed, say what is missing instead of inventing it. The person pastes the JSON into ORDECK → Widgets → JSON.

## The object
{ "id", "label", "sizing", "spec": { "frame", "sources", "state", "body" } }
- id: lower case, matches ${LIMITS.ID_PATTERN}, starts with "claude-". label: two to four words.
- sizing (all three required here): "desktop" {w,h} on ${TIER_COLS.desktop} columns, "mobile" {w,h} on ${TIER_COLS.mobile}, "min" {w,h} the smallest that still reads. A row is about 60 px. A list: 4×6, 2×5, 3×4. One number: 3×3, 1×3, 2×3.
- frame: ${Object.keys(FRAME).filter((k) => k !== 'href').join(', ')}. eyebrow is the title in capitals, source the app in capitals, empty one plain sentence for when there is no data. The frame draws loading, offline and signed-out itself. Never draw those.
- sources: name → { "kind": "dataset", ${Object.keys(SOURCES.dataset.props).join(', ')} }. poll is in seconds; 60 or more unless it must be live. Or { "kind": "fetch", "url", "poll" } for a public https JSON address outside jkOS that needs no key.
- state: name → { "type": ${STATE_TYPES.join('|')}, "default" }, read as $state.
- body: one node. Start with a pattern; compose the other nodes only when none fits.

## Values
Any value is a literal or a binding { "src", "path", "fallback", "map", "fmt" }.
- src: one of the card's sources, "$" (the row, inside a list), "$state", "$form" (inside a form's cmd), "$result" and "$job" (after a command), "$now".
- path: dots and list indexes ("now.title", "results.0.title"); "length" counts a list.
- map: value → shown value, then fallback. fmt: ${FORMATS.join(', ')}. percent takes a fraction, duration takes seconds.
- Conditions: { "eq": [a, b] }, { "in": [a, [x, y]] }, { "not": a }.
- Tones: ${TONES.join(', ')}. Icons: ${ICONS}.
- A card cannot add, filter or sort rows. Use the dataset's params to narrow, or show what the app gives.

## Actions
- cmd (on form, button, ask): { "app", "capability", "body": { field: value } }. Every field marked * must be there; a form's inputs are read as { "src": "$form", "path": "<field>" }.
- on.<event>: { "run": cmd }, { "set": "<state>", "to": value }, or a list of them in order.

## Patterns (* required, ($) bound into the row)
${patterns.map(node).join('\n')}

## Other nodes
${rest.map(node).join('\n')}

# What the apps declare (* required)
${Object.entries(docs).map(([id, d]) => appText(id, d)).filter(Boolean).join('\n\n')}

# Two cards that pass
${BRIEF_EXAMPLES.map((e) => `\`\`\`json\n${JSON.stringify(e)}\n\`\`\``).join('\n')}
${request.trim() ? `\n# The card to make\n${request.trim()}\n` : ''}`
}

/** The widget in a pasted answer: the JSON itself, or the first object in a code block or
 *  among the words around it. The text unchanged when there is none. */
export function widgetIn(text) {
  const fits = (s) => { try { const v = JSON.parse(s); return v && typeof v === 'object' && !Array.isArray(v) ? v : null } catch { return null } }
  if (fits(text)) return text
  for (const m of text.matchAll(/```(?:json)?\s*\n([\s\S]*?)```/g)) { const v = fits(m[1]); if (v?.spec) return JSON.stringify(v, null, 2) }
  const from = text.indexOf('{'), to = text.lastIndexOf('}')
  const v = from >= 0 && to > from ? fits(text.slice(from, to + 1)) : null
  return v?.spec ? JSON.stringify(v, null, 2) : text
}

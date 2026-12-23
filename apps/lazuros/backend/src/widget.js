'use strict';
// widget.js — a widget from a sentence. The model is asked only what a person would be
// asked: which data, which layout, which fields. Each is a choice from a list, and this file
// assembles the definition, so a draft cannot bind something that does not exist.
const { validateWidget } = require('@jkos/widgets');
const { ComputeError } = require('./ollama');

const S = { type: 'string' };
const pick = (values) => ({ type: 'string', enum: values });
const object = (properties) => ({ type: 'object', properties, required: Object.keys(properties) });

const MAX_DATASETS = 60;
const MAX_FIELDS = 60;
const NAME = /^[A-Za-z][\w-]{0,63}$/;
const NONE = 'none';

/** What a draft may show: the declared lists the caller handed over. Null when malformed. */
function readDatasets(v) {
  if (!Array.isArray(v) || !v.length || v.length > MAX_DATASETS) return null;
  const out = [];
  for (const d of v) {
    if (!NAME.test(d?.app) || !NAME.test(d?.dataset) || !Array.isArray(d.fields)) return null;
    const fields = d.fields.slice(0, MAX_FIELDS).filter((f) => NAME.test(f?.name) && typeof f.type === 'string')
      .map((f) => ({ name: f.name, type: f.type.slice(0, 20) }));
    // Yes-or-no filters: the one kind of narrowing a sentence states plainly ('open', 'finished').
    const flags = (Array.isArray(d.flags) ? d.flags : []).filter((f) => NAME.test(f)).slice(0, 10);
    if (fields.length) out.push({ app: d.app, dataset: d.dataset, label: String(d.label || '').slice(0, 80), fields, flags });
  }
  return out.length ? out : null;
}

const slug = (s) => String(s).toLowerCase().replace(/[^a-z0-9]+/g, '-').replace(/^-+|-+$/g, '').slice(0, 40);
const words = (s, max) => String(s || '').replace(/\s+/g, ' ').trim().slice(0, max);

function bind(fields, name) {
  const f = fields.find((x) => x.name === name);
  if (!f) return undefined;
  const fmt = /_at$/.test(f.name) ? 'ago' : f.type === 'date' ? 'date' : f.type === 'time' ? 'time' : undefined;
  return { src: '$', path: f.name, ...(fmt ? { fmt } : {}) };
}

/** The fields the description names outright: "with their due dates" is due_date. */
function mentioned(description, names) {
  const said = new Set(String(description).toLowerCase().split(/[^a-z]+/).flatMap((w) => [w, w.replace(/s$/, '')]));
  return names.filter((n) => n.toLowerCase().split('_').filter((w) => w !== 'at').every((w) => said.has(w)));
}

async function draftWidget(askJson, { description, datasets }) {
  const key = (d) => `${d.app}.${d.dataset}`;
  const first = await askJson({
    system: 'A person describes a card for their dashboard. Choose the one data source that fits best, a layout and the words on it.\n'
      + 'Layouts: list (rows of things), feed (what happened, newest first), count (one number: how many there are).\n'
      + 'label: two to four words that name the card. empty: one short sentence for when there is nothing to show.\n\n'
      + `Data sources:\n${datasets.map((d) => `${key(d)}: ${d.label} (${d.fields.map((f) => f.name).join(', ')})`).join('\n')}`,
    user: description, maxTokens: 300,
    format: object({ source: pick(datasets.map(key)), layout: pick(['list', 'feed', 'count']), label: S, empty: S }),
  });
  const data = datasets.find((d) => key(d) === first.source);
  if (!data) throw new ComputeError('The model did not choose any of your data. Say which app the card is about.');

  let params;
  if (data.flags.length) {
    const choices = data.flags.flatMap((f) => [`${f}: yes`, `${f}: no`]);
    const { only } = await askJson({
      system: `The card shows "${data.label}". Choose which rows belong on it. "all" unless the person asks for only some, for example open or unfinished ones.\nChoices: all, ${choices.join(', ')}`,
      user: description, maxTokens: 60, format: object({ only: pick(['all', ...choices]) }),
    });
    const [flag, value] = String(only).split(': ');
    if (data.flags.includes(flag)) params = { [flag]: value === 'yes' };
  }

  const label = words(first.label, 60) || data.label || data.dataset;
  const frame = { eyebrow: label.toUpperCase().slice(0, 32), source: data.app.toUpperCase(), empty: words(first.empty, 120) || 'Nothing here yet.' };
  let body;
  if (first.layout === 'count') {
    body = { t: 'stat', value: { src: 'data', path: 'length' }, label: data.label || data.dataset };
  } else {
    // json fields hold structures, which a line of text cannot show;
    // and ids, colours and the like say nothing to a person.
    const shown = data.fields.filter((f) => f.type !== 'json' && !/(^|_)(id|ref)$|^accent$/.test(f.name)).map((f) => f.name);
    // What names a row is known, not guessed. A list of bare ids would pass every check and tell nobody anything.
    const named = ['title', 'name', 'album', 'artist', 'label'].find((n) => shown.includes(n));
    if (!named) throw new ComputeError(`The rows of "${data.label || data.dataset}" have no name to list. "Copy for Claude" can combine it with other data.`);
    const chosen = await askJson({
      system: `Choose which fields each row of the card shows. Its title is ${named}. detail: a short value at its end. Take the one the person mentions (a due date, a year); otherwise a date or a status. `
        + `sub: a second line. Use "${NONE}" when nothing suits, and never the same field twice.\n\nFields: ${data.fields.map((f) => `${f.name} (${f.type})`).join(', ')}`,
      user: description, maxTokens: 200,
      format: object({ detail: pick([...shown, NONE]), sub: pick([...shown, NONE]) }),
    });
    const title = bind(data.fields, named);
    const asked = mentioned(description, shown.filter((n) => n !== named));
    const extra = (name) => (name !== named ? bind(data.fields, name) : undefined);
    const detail = extra(asked[0] ?? chosen.detail);
    const sub = asked[1] ? extra(asked[1]) : asked[0] || chosen.sub === chosen.detail ? undefined : extra(chosen.sub);
    const at = data.fields.find((f) => /_at$/.test(f.name));
    body = first.layout === 'feed' && at
      ? { t: 'feed', from: { src: 'data' }, text: title, at: { src: '$', path: at.name }, ...(detail && detail.path !== at.name ? { detail } : {}) }
      : { t: 'rows', from: { src: 'data' }, title, ...(detail ? { detail } : {}), ...(sub ? { sub } : {}), max: 8 };
  }
  const small = first.layout === 'count';
  const spec = {
    id: slug(`${data.app}-${label}`) || `${data.app}-card`, label,
    sizing: small
      ? { desktop: { w: 3, h: 3 }, mobile: { w: 1, h: 3 }, min: { w: 2, h: 3 } }
      : { desktop: { w: 4, h: 6 }, mobile: { w: 2, h: 5 }, min: { w: 3, h: 4 } },
    spec: { frame, sources: { data: { kind: 'dataset', app: data.app, dataset: data.dataset, ...(params ? { params } : {}), poll: 60 } }, body },
  };
  const problems = validateWidget(spec, { published: true });
  if (problems.length) {
    console.error('[lazuros] a drafted widget failed its check:', JSON.stringify(problems.slice(0, 3)));
    throw new ComputeError('The draft did not pass the widget check. Try describing the card another way.');
  }
  return { spec };
}

module.exports = { draftWidget, readDatasets };

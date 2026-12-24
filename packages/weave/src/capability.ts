/**
 * weave/capability.ts — the capability contract.
 *
 * An app declares what can be DONE to it by serving a CapabilityDoc at its
 * `capabilitiesPath` (GET /api/<app>/capabilities). This is the write-side mirror
 * of jkAuth's read-side `app_registry`: app-owned data, served by the app about
 * itself. jkAuth stores only WHERE to find it (capabilities_path), never the
 * capabilities themselves — so adding an app's write surface needs no central
 * edit, and the blast radius of a malformed capability stays inside that app.
 *
 * These are pure data shapes. How a widget BINDS form fields to a capability's
 * body (CommandRef + Bindings) lives in the widget engine; the dispatcher here
 * takes an already-resolved plain body.
 */

export type FieldType =
  | 'string'   // single-line text
  | 'text'     // multi-line text
  | 'number'
  | 'boolean'
  | 'date'     // YYYY-MM-DD
  | 'time'     // HH:MM (24h)
  | 'enum'     // one of `enum`
  | 'json'     // a structured DOCUMENT (nested tree / arbitrary object), not a flat
               // form field. ⚠️ Not automatically an escape hatch — see `schema`
               // below. A `json` field with no `schema` is an opaque blob a GUI/AI
               // cannot snap a stud onto, and the capability-completeness probe
               // flags it; one WITH a schema is an honest description of something
               // that genuinely is a document, and is not a gap.
  | 'ref';     // a reference to another primitive's row — a typed STUD. The target
               // collection is named by `ref` ('<app>.<dataset>'), so a GUI/AI knows
               // this field IS "a task" / "an event" / "a device", not just a string.

/** One field in a capability's request body, or one column of a returned row. The
 *  server still validates; this drives the GUI mapper and client-side required/shape
 *  hints, plus AI composition (a self-describing stud). */
export interface BodyField {
  name: string;          // wire key, e.g. 'title'
  type: FieldType;
  label?: string;        // human label for the workshop mapper
  required?: boolean;
  enum?: string[];       // when type === 'enum'
  ref?: string;          // when type === 'ref': the referenced dataset, '<app>.<dataset>'
                         // (e.g. 'beigeboard.items') — the typed stud another lego snaps onto.
                         // On a 'string', the value is that dataset's field of the same name (an artist)
  default?: unknown;     // literal default if the form omits it
  max?: number;          // length cap (string/text)
  words?: Record<string, string>; // for a value kept as a code: what a person says, and the code for
                         // it ({ monday: '0' }). Codes join with commas; the assistant takes words only
  implies?: Record<string, unknown>; // set together with this field by the assistant ({ kind: 'routine' })
  ai?: false;            // not offered to the assistant (@jkos/harness); the door still takes it

  /**
   * ⭐ FOR `type: 'json'` ONLY — what this document IS, and where its shape is
   * written down (D3's remainder).
   *
   * ⚠️ THE DECISION THIS FIELD RECORDS. Seven capabilities were flagged for "using
   * the json escape hatch", and treating that as one defect was wrong: the flagged
   * fields are two different things.
   *
   *   A LIST OF KNOWN ROWS — `blocked_by` is item rows, `candidate` is a
   *     metadataSearch row, `warnings` is a fixed {path,code,message} shape. These
   *     WERE a defect: the shape was known and simply not declared, so a GUI had to
   *     be told it out of band.
   *
   *   A RECURSIVE DOCUMENT — a routine `spec` is forty steps with phases, variants
   *     and progression rules; an import `items` is an arbitrarily nested tree.
   *     Flattening either into a `BodyField[]` is not possible, and pretending
   *     otherwise would produce a declaration that lies. Here the hatch is an HONEST
   *     DESCRIPTION, and the real defect was that nothing said so or said where the
   *     shape lives.
   *
   * So: name the schema. Either form is checkable, and `capability-completeness`
   * requires one:
   *
   *   '<app>.<dataset>'          the document is that dataset's row shape (or an
   *                              array/tree of it) — the probe asserts the dataset
   *                              actually exists in that app's declaration
   *   'Documentation/FILE.md'    the shape is prose, in a file the probe asserts
   *                              exists
   */
  schema?: string;

  /**
   * FOR `type: 'json'` ONLY — the two shapes a document field most often has, declared
   * INLINE rather than pointed at, so a reader can bind into it without a lookup:
   *
   *   of    a list of scalars: `{ name: 'tags', type: 'json', of: 'string' }` is a
   *         string[]. (`genres` and `tags` used to point `schema` at a doc that never
   *         mentioned them — the escape hatch wearing a label.)
   *   item  the fields of each row, when the value is a list of rows, or of the object
   *         itself: `{ name: 'results', type: 'json', item: TRACK_ROW }`. What lets a
   *         one-document dataset ({ basis, results }) keep its rows described.
   *
   * Either one satisfies `capability-completeness`, as `schema` does, and each app's
   * smoke holds the answered value to it (shared/datasetShape.js).
   */
  of?: FieldType;
  item?: BodyField[];

  /** FOR A ROW OR DOCUMENT FIELD (`returns`, a dataset's `item`): the answer may leave
   *  it out — a document whose fields depend on its state (a mesh still 'pending'
   *  answers only { state, track_id }). Unmarked means always present, which each
   *  app's smoke holds. (`required` is the request-body word and stays that.) */
  optional?: boolean;
}

/** One action an app can perform on behalf of the caller. */
export interface CapabilityDef {
  id: string;                       // stable within the app, e.g. 'createItem'
  label: string;                    // 'Add a task'
  method: 'POST' | 'PATCH' | 'DELETE';
  path: string;                     // RELATIVE to the app's apiBase: '/items' or '/items/:id'
  body?: BodyField[];               // omit for DELETE
  returns?: BodyField[];            // the shape THE CALL ANSWERS WITH — the immediate HTTP
                                    // response. For a synchronous capability this is also the
                                    // result, and it is the primitive's OUTPUT stud (mirror of
                                    // DatasetDef.item), so a GUI/AI can wire one lego's result
                                    // into the next's input. Omit only for a pure side-effect
                                    // (e.g. DELETE) whose body echo is the request.

  /**
   * ⭐ ASYNC ONLY (WV-5). What the WORK eventually produces, as distinct from what the
   * CALL answers with.
   *
   * ⚠️ THE BUG THIS EXISTS TO CLOSE. Every capability of the old AI gateway declared
   * `returns: [{ name:'job_id', type:'string' }]`. That is CORRECT for the HTTP response
   * — you get a job handle — and useless for composition, because a binding engine
   * reading `returns` sees a `string` where the real result lives, and will cheerfully
   * type-check a job UUID into a task title. It would not error. It would create a task
   * called `a3f1c8e2-…`, and the only symptom is a nonsense row.
   *
   * ⚠️ THE PRESENCE OF THIS FIELD IS THE DECLARATION THAT THE CAPABILITY IS ASYNC.
   * There is deliberately no separate `async: true` — two fields that must agree are two
   * fields that can disagree, and this suite has paid for that shape before.
   *
   * A binder must therefore use `resolves` when it is present and NEVER `returns`, and
   * the trigger that consumes an async capability fires on the job's COMPLETION, not on
   * the call. See server/trigger.js's validateTriggerTypes, and `pnpm check:async` which
   * fails any capability that returns a bare handle without saying what it resolves to.
   */
  resolves?: BodyField[];
  /**
   * ⭐ THE RESERVED IDEMPOTENCY FIELD (WEAVE.md §3.4). A write capability accepts an
   * optional `idempotency_key` in its body, and the trigger engine ALWAYS sends one.
   *
   * ⚠️ Why it matters here specifically: a trigger's DO is a write fired by an event,
   * and both halves of that sentence can repeat — a webhook redelivers, a dispatch
   * times out and is retried, a peer replays. Without a key the second attempt is a
   * second task on someone's board and the user cannot tell which is real.
   *
   * The engine's key is DERIVED, never random: same trigger + same event ⇒ same key,
   * which is the only property that makes a retry recognisable AS one. A random key
   * makes every attempt look new, which is worse than no key because it looks solved.
   *
   * ⭐ THE RECEIVER EXISTS AS OF 2026-09-10. `defineCollection` declares this field on
   * every `create*` capability and its POST route runs `withIdempotency` — so a
   * retried DO to any collection door replays the first attempt's response instead
   * of writing a second row. See server/idempotency.js.
   *
   * ⚠️ **THAT COVERS THE COLLECTION DOORS, NOT EVERY WRITE.** A hand-rolled POST that
   * does not go through `defineCollection` still drops the key as an unknown body
   * field, and still double-writes. Read the presence of THIS field in a capability's
   * declared `body` as the protection — not the presence of the constant.
   */
  invalidates?: string[];           // resource keys to refetch after success: ['beigeboard.items']
  roles?: string[];                 // coarse gate (defaults to the app's allowed_roles)
  scopes?: string[];                // fine gate, enforced by the resource app
  /** false: the app's own machinery (a player reporting its position), which the assistant
   *  is not offered (@jkos/harness). The door itself is unchanged; its scopes decide who
   *  may call it. */
  ai?: boolean;
  doc?: string;                     // long-form description (a non-flat body or AI hint) — markdown ok
}

/** The reserved body field every write capability may accept, and that the trigger
 *  engine always sends. Named once so no app spells it differently.
 *
 *  ⚠️ RE-EXPORTED, NOT DECLARED. The one declaration lives in `shared/idempotency.js`
 *  because the server half is CommonJS and cannot import a `.ts` — which is exactly
 *  how this constant and `trigger.js`'s hardcoded `'idempotency_key'` came to be two
 *  spellings of one fact, agreeing by coincidence. */
export { IDEMPOTENCY_FIELD, IDEMPOTENCY_MAX_LEN, idempotencyBodyField } from './shared/idempotency';

/** What an app returns from its capabilitiesPath. */
export interface CapabilityDoc {
  app: string;                      // must match the manifest id
  version: number;                  // bump on breaking body changes
  capabilities: CapabilityDef[];
}

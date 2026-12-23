# LazurOS's widgets

Four cards, compiled into ORDECK at build time, so they are on every HUD's shelf after a deploy.
The AI switch in a person's profile hides all of them. (The **Assistant** card is ORDECK's own,
`apps/ordeck/widgets/assistant.json`: it needs LazurOS but draws a molecule.)

- **`lazuros-query.json` — Ask LazurOS.** One question, one answer, about nothing in the suite.
  Its model picker offers the unfiltered model; the server refuses it to anyone whose role isn't
  allowed.
- **`lazuros-tasks.json` — Add tasks from text.** `parse-document`, then BeigeBoard's
  `importItems` when the person presses Add. The result carries an `import_key`, so pressing twice
  adds once.
- **`lazuros-goal.json` — Plan a goal.** `breakdown-goal`, then the same import, nested: goal,
  milestones, tasks.
- **`lazuros-jobs.json` — LazurOS jobs.** What you asked and where it has got to, with
  "PC busy" while it waits for the graphics card.

The add buttons run BeigeBoard's capability with the person's own session. LazurOS never writes.

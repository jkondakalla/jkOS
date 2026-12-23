// The card brief as a Claude skill, so "make me an ORDECK card that…" works in the Claude app.
// The skill is a copy of the declarations on the day it was made: make it again after an app
// declares something new. A card written from an old copy is still checked on the way in.
import { mkdirSync, writeFileSync } from 'node:fs';
import { execFileSync } from 'node:child_process';
import { join } from 'node:path';

const FRONT = `---
name: ordeck-card-builder
description: Makes a card (widget) for ORDECK, the home screen of the person's jkOS suite, as one JSON file to paste into ORDECK's Widgets page. Use when they ask for an ORDECK card, a jkOS widget, a HUD card or tile, or a dashboard card about their BeigeBoard tasks, KourOS music and audiobooks or LazurOS jobs. Not for an Android or iPhone Home Screen widget.
---

`;

export function writeSkill(out, brief) {
  const dir = join(out, 'ordeck-card-builder');
  mkdirSync(dir, { recursive: true });
  writeFileSync(join(dir, 'SKILL.md'), FRONT + brief);
  try { execFileSync('zip', ['-qr', 'ordeck-card-builder.zip', 'ordeck-card-builder'], { cwd: out }); } catch { return dir; }
  return join(out, 'ordeck-card-builder.zip');
}

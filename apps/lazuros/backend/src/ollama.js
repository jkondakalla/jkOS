'use strict';
// ollama.js — the one way LazurOS reaches a model.
//
// OLLAMA_URL is the gate on the PC with the graphics card (emily-ai, a separate project). It
// says "busy" while a game or other heavy work has the card; the question waits here (queue.js).
//
// node:http rather than fetch(): fetch gives up when no headers arrive within five minutes,
// and a model load and a long answer can together come close to that.
const http = require('node:http');
const { randomBytes } = require('node:crypto');

const NUM_CTX = 16384;          // the one context size, for both models: changing it reloads a model
const PROBE_MS = 3000;

class ComputeError extends Error {}
/** The PC is in use, restarting or off: nothing is wrong with the question, so it can wait. */
class ComputeAway extends ComputeError {}

function request(url, { method = 'GET', body, headers, timeoutMs, signal }) {
  return new Promise((resolve, reject) => {
    const data = body === undefined ? undefined : JSON.stringify(body);
    const req = http.request(url, {
      method, signal, agent: false,
      headers: data === undefined ? headers : { ...headers, 'Content-Type': 'application/json', 'Content-Length': Buffer.byteLength(data) },
    }, (res) => {
      const chunks = [];
      res.on('data', (c) => chunks.push(c));
      res.on('error', reject);
      res.on('end', () => {
        clearTimeout(timer);
        let json = null;
        try { json = JSON.parse(Buffer.concat(chunks).toString('utf8')); } catch { /* not JSON */ }
        resolve({ status: res.statusCode, headers: res.headers, json });
      });
    });
    const timer = setTimeout(() => req.destroy(Object.assign(new Error('timed out'), { code: 'ETIMEDOUT' })), timeoutMs);
    req.on('error', (e) => { clearTimeout(timer); reject(e); });
    req.end(data);
  });
}

function createOllama({ url, timeoutMs, tasks }) {
  // Names of the work in line, so the PC can say what a shutdown would cut off. Never the question or whose it is.
  const sender = randomBytes(4).toString('hex');
  const line = () => ({ 'X-Lazuros': JSON.stringify({ id: sender, ...tasks() }).replace(/[^\x20-\x7e]/g, '?') });
  const base = String(url || '').trim().replace(/\/+$/, '');
  if (base && !/^http:\/\/[^/]+$/.test(base)) throw new Error(`OLLAMA_URL must look like http://192.168.1.50:11434 (got ${base})`);

  /** 'awake', 'busy' (somebody is using the graphics card) or 'unreachable'. */
  async function state() {
    if (!base) return 'unconfigured';
    try {
      const r = await request(`${base}/api/version`, { headers: line(), timeoutMs: PROBE_MS });
      if (r.headers['x-emily'] === 'busy') return 'busy';
      return r.status === 200 ? 'awake' : 'unreachable';
    } catch { return 'unreachable'; }
  }

  /** One exchange with a model. */
  async function chat({ model, system, user, messages, tools, format, maxTokens, temperature }) {
    let r;
    try {
      r = await request(`${base}/api/chat`, {
        method: 'POST', headers: line(), timeoutMs,
        body: {
          model, stream: false, think: false, ...(format ? { format } : {}),
          messages: messages ?? [{ role: 'system', content: system }, { role: 'user', content: user }],
          ...(tools ? { tools } : {}),
          options: { num_ctx: NUM_CTX, num_predict: maxTokens, temperature },
        },
      });
    } catch (e) {
      if (e.code === 'ETIMEDOUT') throw new ComputeError('The AI computer took too long to answer.');
      throw new ComputeAway('The AI computer could not be reached.');
    }
    if (r.headers['x-emily']) throw Object.assign(new ComputeAway('The AI computer is in use.'), { refused: true });
    if (r.status === 404) throw new ComputeError(`The model ${model} is not installed on the AI computer.`);
    if (r.status !== 200) throw new ComputeError(String(r.json?.error || `The AI computer answered ${r.status}.`).slice(0, 300));
    const content = r.json?.message?.content;
    if (typeof content !== 'string') throw new ComputeError('The AI computer sent an answer that could not be read.');
    const calls = Array.isArray(r.json.message.tool_calls) ? r.json.message.tool_calls : [];
    return {
      content: content.trim(), cut: r.json.done_reason === 'length',
      calls: calls.map((c) => ({ name: c?.function?.name, arguments: c?.function?.arguments ?? {} })).filter((c) => typeof c.name === 'string'),
    };
  }

  return { configured: !!base, state, chat };
}

module.exports = { createOllama, ComputeError, ComputeAway };

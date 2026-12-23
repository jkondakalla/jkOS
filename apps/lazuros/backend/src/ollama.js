'use strict';
// ollama.js — the one way LazurOS reaches a model.
//
// OLLAMA_URL is normally the Raspberry Pi (wakepi), which answers for the sleeping PC,
// wakes it when a real question arrives and passes the question on. The PC's own address
// works too, but only while it is awake.
//
// node:http rather than fetch(): fetch gives up when no headers arrive within five minutes,
// and a wake, a model load and a long answer can together come close to that.
const http = require('node:http');

const NUM_CTX = 16384;          // the one context size, for both models: changing it reloads a model
const PROBE_MS = 3000;

class ComputeError extends Error {}

function request(url, { method = 'GET', body, timeoutMs, signal }) {
  return new Promise((resolve, reject) => {
    const data = body === undefined ? undefined : JSON.stringify(body);
    const req = http.request(url, {
      method, signal, agent: false,
      headers: data === undefined ? {} : { 'Content-Type': 'application/json', 'Content-Length': Buffer.byteLength(data) },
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

function createOllama({ url, timeoutMs }) {
  const base = String(url || '').trim().replace(/\/+$/, '');
  if (base && !/^http:\/\/[^/]+$/.test(base)) throw new Error(`OLLAMA_URL must look like http://192.168.1.50:11434 (got ${base})`);

  /** 'awake', 'asleep' (the Pi answers in its place) or 'unreachable'. Never wakes the PC. */
  async function state() {
    if (!base) return 'unconfigured';
    try {
      const r = await request(`${base}/api/version`, { timeoutMs: PROBE_MS });
      if (r.headers['x-wakepi'] === 'cached') return 'asleep';
      if (r.status === 503 && /asleep/i.test(r.json?.error || '')) return 'asleep';
      return r.status === 200 ? 'awake' : 'unreachable';
    } catch { return 'unreachable'; }
  }

  /** One exchange with a model. Waits through a wake. */
  async function chat({ model, system, user, messages, tools, format, maxTokens, temperature }) {
    let r;
    try {
      r = await request(`${base}/api/chat`, {
        method: 'POST', timeoutMs,
        body: {
          model, stream: false, think: false, ...(format ? { format } : {}),
          messages: messages ?? [{ role: 'system', content: system }, { role: 'user', content: user }],
          ...(tools ? { tools } : {}),
          options: { num_ctx: NUM_CTX, num_predict: maxTokens, temperature },
        },
      });
    } catch (e) {
      throw new ComputeError(e.code === 'ETIMEDOUT' ? 'The AI computer took too long to answer.' : 'The AI computer could not be reached.');
    }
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

module.exports = { createOllama, ComputeError };

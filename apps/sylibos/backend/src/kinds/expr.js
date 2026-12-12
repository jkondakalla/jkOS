'use strict';
// expr.js — a small, safe arithmetic expression reader for the `expr` exercise kind
// (calculus, algebra, finance formulas). It parses into a tree and evaluates the tree;
// nothing is ever passed to eval or Function, so an answer is data, not code.
//
// Grammar:  sum   := prod (('+'|'-') prod)*
//           prod  := unary (('*'|'/') unary | <implicit> unary)*
//           unary := '-' unary | '+' unary | power
//           power := atom ('^' unary)?          (right-assoc: 2^3^2 = 2^9)
//           atom  := number | name | name '(' sum ')' | '(' sum ')'
// Implicit multiplication covers "2x", "3(x+1)", "x(x-1)" and "2sin(x)".

const FUNCS = {
  sin: Math.sin, cos: Math.cos, tan: Math.tan, asin: Math.asin, acos: Math.acos, atan: Math.atan,
  sinh: Math.sinh, cosh: Math.cosh, tanh: Math.tanh,
  exp: Math.exp, ln: Math.log, log: Math.log10, sqrt: Math.sqrt, abs: Math.abs,
};
const CONSTS = { pi: Math.PI, e: Math.E };

function tokenize(src) {
  const out = [];
  let i = 0;
  while (i < src.length) {
    const c = src[i];
    if (/\s/.test(c)) { i++; continue; }
    if (/[0-9.]/.test(c)) {
      let j = i;
      while (j < src.length && /[0-9.]/.test(src[j])) j++;
      if (j < src.length && /[eE]/.test(src[j]) && /[-+0-9]/.test(src[j + 1] || '')) {
        j++;
        if (/[-+]/.test(src[j])) j++;
        while (j < src.length && /[0-9]/.test(src[j])) j++;
      }
      const v = Number(src.slice(i, j));
      if (!Number.isFinite(v)) throw new Error(`bad number '${src.slice(i, j)}'`);
      out.push({ t: 'num', v });
      i = j;
      continue;
    }
    if (/[A-Za-z_]/.test(c)) {
      let j = i;
      while (j < src.length && /[A-Za-z_0-9]/.test(src[j])) j++;
      out.push({ t: 'name', v: src.slice(i, j).toLowerCase() });
      i = j;
      continue;
    }
    if ('+-*/^()'.includes(c)) { out.push({ t: c }); i++; continue; }
    if (c === '×' || c === '·') { out.push({ t: '*' }); i++; continue; }
    if (c === '−') { out.push({ t: '-' }); i++; continue; }
    throw new Error(`unexpected '${c}'`);
  }
  return out;
}

function parse(src, vars = []) {
  if (typeof src !== 'string' || src.length > 500) throw new Error('expression must be a string under 500 characters');
  const toks = tokenize(src);
  const allowed = new Set(vars.map((v) => v.toLowerCase()));
  let p = 0;
  const peek = () => toks[p];
  const eat = (t) => { if (!toks[p] || toks[p].t !== t) throw new Error(`expected '${t}'`); return toks[p++]; };
  const startsAtom = (tk) => tk && (tk.t === 'num' || tk.t === 'name' || tk.t === '(');

  function sum() {
    let n = prod();
    while (peek() && (peek().t === '+' || peek().t === '-')) n = { op: toks[p++].t, a: n, b: prod() };
    return n;
  }
  function prod() {
    let n = unary();
    for (;;) {
      const tk = peek();
      if (tk && (tk.t === '*' || tk.t === '/')) { p++; n = { op: tk.t, a: n, b: unary() }; }
      else if (startsAtom(tk)) n = { op: '*', a: n, b: power() };
      else return n;
    }
  }
  function unary() {
    if (peek() && peek().t === '-') { p++; return { op: 'neg', a: unary() }; }
    if (peek() && peek().t === '+') { p++; return unary(); }
    return power();
  }
  function power() {
    const base = atom();
    if (peek() && peek().t === '^') { p++; return { op: '^', a: base, b: unary() }; }
    return base;
  }
  function atom() {
    const tk = toks[p++];
    if (!tk) throw new Error('unexpected end');
    if (tk.t === 'num') return { num: tk.v };
    if (tk.t === '(') { const n = sum(); eat(')'); return n; }
    if (tk.t === 'name') {
      if (FUNCS[tk.v] && peek() && peek().t === '(') { p++; const a = sum(); eat(')'); return { fn: tk.v, a }; }
      if (allowed.has(tk.v)) return { v: tk.v };
      if (tk.v in CONSTS) return { num: CONSTS[tk.v] };
      throw new Error(`unknown name '${tk.v}'`);
    }
    throw new Error(`unexpected '${tk.t}'`);
  }
  const tree = sum();
  if (p !== toks.length) throw new Error(`unexpected '${toks[p].t === 'num' ? toks[p].v : toks[p].t}'`);
  return tree;
}

function evaluate(n, env) {
  if ('num' in n) return n.num;
  if ('v' in n) return env[n.v];
  if ('fn' in n) return FUNCS[n.fn](evaluate(n.a, env));
  const a = evaluate(n.a, env);
  switch (n.op) {
    case 'neg': return -a;
    case '+': return a + evaluate(n.b, env);
    case '-': return a - evaluate(n.b, env);
    case '*': return a * evaluate(n.b, env);
    case '/': return a / evaluate(n.b, env);
    case '^': return Math.pow(a, evaluate(n.b, env));
    default: throw new Error(`bad node ${n.op}`);
  }
}

/** Deterministic sample points (a 32-bit LCG), so the watch and the server test the
 *  same x values and agree on every answer. */
function samplePoints(vars, domain, count, seed = 7) {
  let s = seed >>> 0;
  const next = () => { s = (Math.imul(s, 1664525) + 1013904223) >>> 0; return s / 4294967296; };
  const [lo, hi] = domain;
  const pts = [];
  for (let i = 0; i < count; i++) {
    const env = {};
    for (const v of vars) env[v.toLowerCase()] = lo + (hi - lo) * next();
    pts.push(env);
  }
  return pts;
}

/** Same function? Compare at sample points with a relative tolerance. Points where the
 *  reference is undefined (log of a negative, a pole) are skipped; at least half must
 *  remain, so "1/0" cannot pass by being undefined everywhere. */
function equivalent(answerSrc, responseSrc, { vars = ['x'], domain = [-3, 3], samples = 12, tolerance = 1e-6 } = {}) {
  const ref = parse(answerSrc, vars);
  let got;
  try { got = parse(responseSrc, vars); } catch (err) { return { correct: false, error: err.message }; }
  let checked = 0;
  for (const env of samplePoints(vars, domain, samples)) {
    const a = evaluate(ref, env);
    if (!Number.isFinite(a)) continue;
    const b = evaluate(got, env);
    if (!Number.isFinite(b)) return { correct: false };
    if (Math.abs(a - b) > tolerance * Math.max(1, Math.abs(a))) return { correct: false };
    checked++;
  }
  return { correct: checked >= Math.ceil(samples / 2) };
}

module.exports = { parse, evaluate, equivalent, samplePoints, FUNCS };

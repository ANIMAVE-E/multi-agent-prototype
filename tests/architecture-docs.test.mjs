// The architecture diagram, its generator, the docs and the code must agree.
// - architecture.svg is the output of architecture.html (every text in the
//   generator is in the svg)
// - nothing the code does not do is claimed as built (only under "Not built yet")
// - every module drawn has a row in docs/ARCHITECTURE.md and a real function
// Run: node tests/architecture-docs.test.mjs
import { readFileSync } from 'node:fs';
const read = (f) => readFileSync(new URL('../' + f, import.meta.url), 'utf8');
const gen = read('docs/architecture.html'), svg = read('docs/architecture.svg');
const doc = read('docs/ARCHITECTURE.md'), srv = read('workspace-server/server.js');
let fails = 0;
const ok = (n, c, d = '') => { console.log((c ? 'PASS' : 'FAIL') + ': ' + n + (!c && d ? ' — ' + d : '')); if (!c) fails++; };
const unesc = (t) => t.replace(/&amp;/g, '&').replace(/&lt;/g, '<').replace(/&gt;/g, '>');

/* 1. svg is the rendering of the generator */
const svgTexts = new Set([...svg.matchAll(/<text[^>]*>([^<]*)<\/text>/g)].map((m) => unesc(m[1])));
const genStrings = [];
for (const m of gen.matchAll(/title:"([^"]+)"/g)) genStrings.push(m[1]);
for (const m of gen.matchAll(/lines:\[([^\]]*)\]/g))
  for (const q of m[1].matchAll(/"((?:[^"\\]|\\.)*)"|'((?:[^'\\]|\\.)*)'/g)) genStrings.push((q[1] || q[2] || '').replace(/\\'/g, "'"));
ok('generator has the expected amount of text', genStrings.length > 60, String(genStrings.length));
const missing = genStrings.filter((t) => !svgTexts.has(t));
ok('every card title and line in architecture.html is in architecture.svg', missing.length === 0, missing.slice(0, 4).join(' | '));
ok('svg title matches the generator', /<title>Multi Agent Architecture — Efficiency, Accuracy &amp; Power<\/title>/.test(svg)
  && gen.includes('<title>Multi Agent Architecture'));

/* 2. no unbuilt claims outside the "Not built yet" line */
const built = [...svgTexts].filter((t) => !/^Not built yet/.test(t)).join('\n');
for (const bad of ['Area lock', 'circuit', 'Watchdog', '~20–35', '96–98', 'Conflict-free merge', 'auto-escalate', 'Auto-rebalances', 'schema & contract', 'Design 2'])
  ok('diagram does not claim: ' + bad, !built.includes(bad));
ok('diagram lists what is not built yet', [...svgTexts].some((t) => /^Not built yet: .*area lock.*circuit breaker.*semantic/.test(t)));

/* 3. every module drawn is documented and has code behind it */
const modules = { 'DAG Dealer & Splitter': 'withDependencyContext', 'Guard & Smart Router': 'function routeWorker',
  'Checker & Merger': 'function validateProject', 'Shared Context & Semantic Cache': 'function shortenResult',
  'Scoped Workspace & Tool Sandbox': 'function resolveInside', 'Closed-Loop Monitor & Rebalancer': 'function runStatus',
  'Targeted Retry-Fix Loop': 'async function checkCard', 'Context Compactor & Result Store': 'function compactOldResults' };
for (const [name, fn] of Object.entries(modules)) {
  ok(name + ': drawn', svgTexts.has(name));
  ok(name + ': has a row in docs/ARCHITECTURE.md', doc.includes(name));
  ok(name + ': code exists (' + fn + ')', srv.includes(fn));
}
ok('Context Compactor is documented as a new module', /### New module: Context Compactor/.test(doc));
ok('tools named in the diagram exist', ['validate_project', 'run_status', 'read_result', 'run_pipeline'].every((t) => srv.includes("name: '" + t + "'")));
ok('check flag and retry limit exist in code', srv.includes('c.check && worker') && srv.includes('Math.min(3, Math.max(0'));

console.log(fails ? fails + ' FAIL' : 'ALL PASS');
process.exit(fails ? 1 : 0);

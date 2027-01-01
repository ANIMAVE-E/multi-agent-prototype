// Web-side efficiency logic, extracted from the shipped page:
// fast-path classifier, stable history summary, token accounting,
// Anthropic cache markers, stable manifest in the system prompt.
// Run: node tests/efficiency-web.test.mjs
import { readFileSync } from 'node:fs';
const html = readFileSync(new URL('../index.html', import.meta.url), 'utf8');
let fails = 0;
const ok = (n, c, d = '') => { console.log((c ? 'PASS' : 'FAIL') + ': ' + n + (!c && d ? ' — ' + d : '')); if (!c) fails++; };
const slice = (from, to) => {
  const a = html.indexOf(from); const b = html.indexOf(to, a);
  if (a < 0 || b < 0) throw new Error('marker not found: ' + from + ' / ' + to);
  return html.slice(a, b);
};

/* ---- fast path ---- */
const isSmallTask = new Function(slice('function isSmallTask(text){', 'window.__isSmallTask') + ';return isSmallTask;')();
const small = ['hi', 'Hello!', 'thanks', 'what is a closure', 'explain recursion in simple words',
  'how does dns work', 'write a function to reverse a string', 'make a simple landing page for my cafe',
  'draw a diagram of the water cycle', 'make a single card with my name', 'ok', 'कैसे हो', 'tell me a joke'];
const big = ['build a website for my bakery', 'create a full e-commerce store with cart and payments',
  'develop a todo app with login', 'build an api server with a database', 'make a game like snake',
  'audit the repo and fix the bugs', 'use employees to build my portfolio', 'build a dashboard for sales',
  'implement user authentication for my app', 'run this in parallel across 5 employees',
  'x'.repeat(601)];
small.forEach((t) => ok('small: ' + t.slice(0, 40), isSmallTask(t) === true));
big.forEach((t) => ok('not small: ' + t.slice(0, 40), isSmallTask(t) === false));

/* ---- stable history summary ---- */
const compactHistory = new Function(slice('function compactHistory(messages,keep){', 'window.__compactHistory') + ';return compactHistory;')();
const conv = (n) => Array.from({ length: n }, (_, i) => ({ role: i % 2 ? 'assistant' : 'user', content: 'message number ' + i + ' ' + 'x'.repeat(30) }));
const keep = 12;
let summaryChanges = 0, prefixBroken = 0, prev = null;
for (let n = 13; n <= 72; n++) {
  const out = compactHistory(conv(n), keep);
  const summary = out[0].content.startsWith('[Earlier') ? out[0].content : '';
  if (prev && summary !== prev.summary) summaryChanges++;
  else if (prev && summary) {
    /* same summary: the previous output must be an exact prefix of this one */
    const same = prev.out.every((m, i) => JSON.stringify(m) === JSON.stringify(out[i]));
    if (!same) prefixBroken++;
  }
  prev = { summary, out };
}
ok('summary advances in blocks, not every message (60 turns)', summaryChanges <= 11, 'changes ' + summaryChanges);
ok('between advances each turn only appends (prefix identical)', prefixBroken === 0, 'broken ' + prefixBroken);
const out40 = compactHistory(conv(40), keep);
ok('recent messages are kept verbatim', out40.slice(-keep).every((m, i) => m.content === conv(40)[40 - keep + i].content));
ok('summary mentions the earliest and later old messages',
  /message number 0\b/.test(out40[0].content) && /message number 2\d\b/.test(out40[0].content));
ok('short chats are untouched', compactHistory(conv(10), keep).length === 10);
ok('window stays bounded (keep .. keep+step-1 plus summary)', compactHistory(conv(200), keep).length <= keep + 6);

/* ---- token accounting + Anthropic cache markers ---- */
const fns = new Function(slice('function usageOf(json,kind){', '/* ---------- attachments') + ';return {usageOf,anthropicCached};')();
const a = fns.usageOf({ usage: { input_tokens: 50, cache_read_input_tokens: 900, cache_creation_input_tokens: 50, output_tokens: 7 } }, 'anthropic');
ok('Anthropic: tokIn is the full prompt', a.tokIn === 1000 && a.tokCached === 900 && a.tokOut === 7, JSON.stringify(a));
const o = fns.usageOf({ usage: { prompt_tokens: 1000, prompt_tokens_details: { cached_tokens: 640 }, completion_tokens: 5 } }, 'openai');
ok('OpenAI: cached is part of the prompt, uncached = 360', o.tokIn === 1000 && o.tokCached === 640 && o.tokIn - o.tokCached === 360);
const g = fns.usageOf({ usageMetadata: { promptTokenCount: 500, cachedContentTokenCount: 400, candidatesTokenCount: 3 } }, 'openai');
ok('Gemini cached tokens', g.tokIn === 500 && g.tokCached === 400);
const r = fns.usageOf({ usage: { input_tokens: 300, input_tokens_details: { cached_tokens: 100 }, output_tokens: 2 } }, 'responses');
ok('Responses API cached tokens', r.tokIn === 300 && r.tokCached === 100);
ok('no usage object does not throw', fns.usageOf({}, 'openai').tokIn === 0);

const msgs = [{ role: 'user', content: 'first' }, { role: 'assistant', content: [{ type: 'text', text: 'a' }] },
  { role: 'user', content: [{ type: 'tool_result', tool_use_id: 't1', content: 'r1' }, { type: 'tool_result', tool_use_id: 't2', content: 'r2' }] }];
const before = JSON.stringify(msgs);
const c = fns.anthropicCached('SYS', msgs, [{ name: 'a' }, { name: 'b' }]);
ok('system is a cached block', c.system[0].cache_control.type === 'ephemeral' && c.system[0].text === 'SYS');
ok('only the last tool definition is marked', !c.tools[0].cache_control && !!c.tools[1].cache_control);
ok('only the last block of the newest message is marked',
  !c.messages[2].content[0].cache_control && !!c.messages[2].content[1].cache_control && !c.messages[1].content[0].cache_control);
ok('request copy only: stored history is not mutated', JSON.stringify(msgs) === before);
const markers = JSON.stringify(c).split('cache_control').length - 1;
ok('at most 4 cache markers', markers <= 4, String(markers));
const cs = fns.anthropicCached('S', [{ role: 'user', content: 'plain text' }], []);
ok('string message becomes a marked text block', cs.messages[0].content[0].cache_control && cs.messages[0].content[0].text === 'plain text');

/* ---- stable manifest in the system prompt ---- */
const manifestStable = new Function('manifest', slice('function manifestStable(){', 'window.archManifestStable=manifestStable;') + ';return manifestStable;');
const fake = (n) => () => ({
  agents: [{ name: 'Main Agent', leader: true, role: '', model: 'm', effort: 'Low', provider: 'P', connected: true, configVersion: n, toolScope: null }],
  leaderTools: ['give_task_to_agent'], employeeTools: ['use_chatbot'],
  mcpServers: [{ name: 's', enabled: true, transport: 'http', tools: ['t'], health: n % 2 ? 'ok' : 'error', lastError: 'e' + n, lastOkAt: n }],
  capacity: { active: n, waiting: [] }, activeRuns: [{ id: 'r' + n }], guardMode: 'warn', checkerMode: 'advisory',
  workspace: { available: true, configured: true, host: 'h', info: 'i', lastTest: { at: n }, state: 's' + n },
  bridge: { configured: false, lastError: 'x' + n }, artifacts: n, blackboardPosts: n, peerMessages: n,
  sync: { lastSeq: n, events: n },
});
const m1 = JSON.stringify(manifestStable(fake(1))()), m2 = JSON.stringify(manifestStable(fake(2))());
ok('stable manifest is identical when only live values change', m1 === m2);
ok('stable manifest keeps the function/access information', /give_task_to_agent/.test(m1) && /"name":"s"/.test(m1) && /site_access/.test(m1));
ok('no counters, timestamps or health in the stable manifest',
  !/lastSeq|activeRuns|blackboard|lastOkAt|lastError|lastTest|capacity|health/.test(
    JSON.stringify({ ...JSON.parse(m1), live: undefined })));
ok('system prompt uses the stable manifest',
  /archManifestStable==='function'\)lines\.push\('Manifest \(function\/access information\): '\+JSON\.stringify\(archManifestStable\(\)\)\)/.test(html));
ok('run history uses the block summary, not a sliding window',
  html.includes('var history=compactHistory(hist.slice(0,-1)') && !html.includes('hist.slice(0,-1).slice(-20)'));
ok('Monitor log carries cached tokens per model call', html.includes('tokCached:Number(meta.tokCached)||0')
  && html.includes('a.cached+=e.tokCached||0'));

console.log(fails ? fails + ' FAIL' : 'ALL PASS');
process.exit(fails ? 1 : 0);

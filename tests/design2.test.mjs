import {readFileSync} from 'fs';
const html=readFileSync(new URL('../index.html',import.meta.url),'utf8');
let fails=0;const ok=(n,c)=>{console.log((c?'PASS':'FAIL')+': '+n);if(!c)fails++;};
// pure logic extracted from the shipped page
const pure=html.split('/*DESIGN2_PURE_START*/')[1].split('/*DESIGN2_PURE_END*/')[0];
const {d2NormCards,d2ValidateDag,d2ReadyCards,d2CriticalPath,d2CheckOutput,d2Hash}
  =new Function(pure+';return{d2NormCards,d2ValidateDag,d2ReadyCards,d2CriticalPath,d2CheckOutput,d2Hash};')();
const cards=d2NormCards([
 {id:'a',task:'research',owner:'E1',checklist:['sources']},
 {id:'b',task:'write',owner:'E2',depends_on:['a']},
 {id:'c',task:'check',owner:'E1',depends_on:['b'],output_schema:{title:1}}]);
ok('dag valid',d2ValidateDag(cards).ok);
ok('ready only a',d2ReadyCards(cards,{}).map(c=>c.id).join()==='a');
ok('critical path 3',d2CriticalPath(cards)===3);
ok('cycle detected',!d2ValidateDag(d2NormCards([{id:'x',task:'t',depends_on:['y']},{id:'y',task:'t',depends_on:['x']}])).ok);
ok('missing dep detected',!d2ValidateDag(d2NormCards([{id:'x',task:'t',depends_on:['z']}])).ok);
ok('dup detected',!d2ValidateDag(d2NormCards([{id:'x',task:'t'},{id:'x',task:'t'}])).ok);
ok('checker checklist fail',!d2CheckOutput(cards[0],'no refs').ok);
ok('checker checklist pass',d2CheckOutput(cards[0],'has sources here').ok);
ok('checker schema fail',!d2CheckOutput(cards[2],'plain').ok);
ok('checker schema pass',d2CheckOutput(cards[2],'{"title":"t"}').ok);
ok('checker schema in prose',d2CheckOutput(cards[2],'Here: {"title":"t"} done').ok);
ok('string depends_on/checklist guarded',(()=>{const c=d2NormCards([{id:'a',task:'t',depends_on:'b',checklist:'must x'}])[0];
  return c.depends_on.join()==='b'&&c.checklist.join()==='must x';})());
ok('hash stable',d2Hash('abc')===d2Hash('abc')&&d2Hash('abc')!==d2Hash('abd'));
// wiring in shipped page
for(const s of ['plan_pipeline','run_pipeline','rebalance_suggest','MAIN_TOOLS.push(PLAN_PIPELINE',
 'parallel cap','area locks','watchdog','circuit','cacheHits','Checker failed after retries',
 'suggest-only','honest zero','d2-diag-bar','data-d2','Font','Labels','Return','Lens',
 'window is only a viewpoint','Same diagram in plain text',
 'per-run budget, not lifetime total','dependents of a failed card are skipped',
 'quota guard: huge outputs not cached','picker picks belong to old provider',
 'cardStarted','_preLens'])
  ok('wired: '+s,html.includes(s));
ok('composer untouched marker',html.includes('composer seam no black line')||html.includes('composer-wrap'));
console.log(fails?fails+' FAIL':'ALL PASS');process.exit(fails?1:0);

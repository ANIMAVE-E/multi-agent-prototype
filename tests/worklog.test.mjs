import {readFileSync} from 'fs';
const html=readFileSync(new URL('../index.html',import.meta.url),'utf8');
const server=readFileSync(new URL('../workspace-server/server.js',import.meta.url),'utf8');
let fails=0;const ok=(n,c)=>{console.log((c?'PASS':'FAIL')+': '+n);if(!c)fails++;};
const pure=html.split('/*WORKLOG_PURE_START*/')[1].split('/*WORKLOG_PURE_END*/')[0];
const P=new Function(pure+';return{wlScrubText,wlScrubDeep,wlFilesFromArgs,'
  +'wlArgsSummary,wlNormalize,wlAnnotateRepeats,wlWhoDidWhat,wlFilter,wlMarkdown};')();

// secrets never survive scrubbing
ok('scrub sk key',!P.wlScrubText('key sk-abcdefgh12345678 end').includes('abcdefgh'));
ok('scrub bearer',P.wlScrubText('Authorization: Bearer abcdefgh1234').includes('***'));
ok('scrub token field',!P.wlScrubText('token=supersecretvalue').includes('supersecret'));
const deep=P.wlScrubDeep({apiKey:'sk-abcdefgh12345678',nested:{token:'abc123456'},path:'a.js',content:'x'.repeat(900)});
ok('deep scrub keys',deep.apiKey==='***'&&deep.nested.token==='***');
ok('deep truncates content',deep.content.length<450&&deep.content.includes('900 chars'));

// files from args (browser + backend shapes)
ok('files workspace path',P.wlFilesFromArgs('workspace_files',{action:'read',path:'src/app.js'}).join()==='src/app.js');
ok('files github repo+path',P.wlFilesFromArgs('github',{action:'read_file',repo:'ANIMAVE-E/x',path:'index.html'}).join()==='ANIMAVE-E/x/index.html');
ok('files from exec command',P.wlFilesFromArgs('workspace_exec',{command:'node tests/a.test.mjs && cat README.md'}).join()==='tests/a.test.mjs,README.md');
ok('args summary hides content',P.wlArgsSummary('workspace_files',{action:'write',path:'a.js',content:'secret body'}).includes('content=11 chars'));

// normalize legacy + enriched events, run inference
const evs=[
 {seq:1,ts:1000,type:'run_started',actor:'Main Agent',detail:'chat turn',ref:'run-1'},
 {seq:2,ts:2000,type:'model_call',actor:'Main Agent',detail:'decided to call workspace_files',
  meta:{runId:'run-1',model:'m1',effort:'Low',durationMs:1200,tokIn:100,tokOut:20,status:'ok',reason:'model chose tool(s): workspace_files'}},
 {seq:3,ts:3000,type:'tool_call',actor:'Employee One',detail:'workspace_files',
  ref:{action:'read',projectId:'p',path:'src/app.js'}},
 {seq:4,ts:4000,type:'tool_done',actor:'Employee One',detail:'workspace_files finished',
  meta:{tool:'workspace_files',action:'read',files:['src/app.js'],durationMs:300,status:'ok',resultChars:500}},
 {seq:5,ts:5000,type:'tool_call',actor:'Employee One',detail:'workspace_files',
  ref:{action:'read',projectId:'p',path:'src/app.js'}},
 {seq:6,ts:6000,type:'tool_call',actor:'Main Agent',detail:'github',
  ref:{action:'read_file',repo:'ANIMAVE-E/x',path:'index.html',token:'supersecretvalue'}},
 {seq:7,ts:7000,type:'backend_model_call',actor:'Employee One',detail:'replied directly (9 chars)',
  meta:{runId:'backend:r9',model:'m2',durationMs:900,tokIn:50,tokOut:10,status:'ok'}},
 {seq:8,ts:8000,type:'run_finished',actor:'Main Agent',detail:'ok: chat turn',ref:'run-1',
  meta:{runId:'run-1',durationMs:7000,status:'ok'}},
];
const entries=P.wlNormalize(evs);
ok('run inferred for legacy tool_call',entries[2].runId==='run-1'&&entries[2].runLabel==='chat turn');
ok('legacy files derived',entries[2].files.join()==='src/app.js');
ok('backend source + run',entries[6].source==='VM backend'&&entries[6].runId==='backend:r9');
ok('tokens/duration kept',entries[1].tokIn===100&&entries[1].durationMs===1200);
ok('repeated file read flagged',entries[4].repeat===true&&entries[4].repeatCount===2);
ok('first read not flagged',entries[2].repeat===false);
ok('tool_done not double-counted as repeat',entries[3].repeat===false);
ok('repeat groups listed',entries.repeatGroups.length===1&&entries.repeatGroups[0].file==='src/app.js'&&entries.repeatGroups[0].count===2);

// who did what %
const who=P.wlWhoDidWhat(entries);
const emp=who.find(a=>a.actor==='Employee One'),main=who.find(a=>a.actor==='Main Agent');
ok('who steps counted (tool_done/run edges excluded)',emp.steps===3&&main.steps===2);
ok('who step % sums ~100',who.reduce((n,a)=>n+a.stepsPct,0)>=99);
ok('who tokens',main.tokens===120&&emp.tokens===60);
ok('who files + repeats',emp.files.includes('src/app.js')&&emp.repeats===1);

// filters
ok('filter by agent',P.wlFilter(entries,{actor:'Main Agent'}).every(e=>e.actor==='Main Agent'));
ok('filter by run',P.wlFilter(entries,{run:'backend:r9'}).length===1);
ok('filter repeats only',P.wlFilter(entries,{onlyRepeats:true}).length===1);
ok('filter search file',P.wlFilter(entries,{q:'app.js'}).length===3);

// markdown download: detailed, repeated flagged, no secrets
const md=P.wlMarkdown(entries,'test');
ok('md who table',md.includes('## Who did what')&&md.includes('Employee One'));
ok('md repeated section',md.includes('Repeated checks')&&md.includes('×2'));
ok('md every step with time/tokens/files',md.includes('tokens 100 in / 20 out')&&md.includes('`src/app.js`')&&md.includes('Decision/reason'));
ok('md no secret',!md.includes('supersecretvalue'));

// wiring in shipped page: tabs, panel, downloads, capture enrichment
for(const s of ['data-mon-tab-btn','Detailed Log','id="monTabs"','id="workLog"',
  'id="monitorAgents"','data-mon-tab="overview"','data-mon-tab="agents"',
  'data-mon-tab="log"','Detailed agent work log','Who did what',
  'Repeated checks','data-wl-filter','data-wl-search','data-wl-act="md"',
  'data-wl-act="json"','agent-work-log-','multi-agent-monitor-tab',
  "'model_call'",'tool_done','delegation_done','wlFilesFromArgs',
  'backendSeq','__worklog','API keys/tokens are never logged'])
  ok('wired: '+s,html.includes(s));
// backend enrichment
for(const s of ["'model_call'","'tool_done'",'wlFilesFromArgs','wlArgsSummary',
  'durationMs: Date.now() - toolStarted','tokIn: (out.usage'])
  ok('server wired: '+s,server.includes(s));
ok('reset-stats tap handler not blocked by React',!html.includes('if(window.React&&window.ReactDOM)return; /* React onClick owns it */')&&html.includes('statsResetNote'));
ok('composer marker untouched',html.includes('composer (exact card)'));

// empty/network failure: bounded backoff retry, same model, honest end message
const archPure=html.split('/*ARCH_PURE_START*/')[1].split('/*ARCH_PURE_END*/')[0];
const A=new Function(archPure+';return{archBackoffDecision};')();
ok('empty reply retried',A.archBackoffDecision({emptyReply:true},0).retry);
ok('empty reply bounded at 2',!A.archBackoffDecision({emptyReply:true},2).retry);
ok('network retried with backoff',A.archBackoffDecision({message:'Failed to fetch'},1).delayMs===3000);
ok('auth still not retried',!A.archBackoffDecision({status:401},0).retry);
for(const s of ['e.emptyReply=true','err.retries=attempt',
  'even after ','automatic ','connect the VM workspace',
  'Long agent work belongs on the VM backend','named employee'])
  ok('retry wired: '+s,html.includes(s)||s==='named employee'&&html.includes('work addressed'));
ok('server empty-reply retry',server.includes('provider_backoff')
  &&server.includes('empty reply; retry'));

console.log(fails?fails+' FAIL':'ALL PASS');
process.exit(fails?1:0);
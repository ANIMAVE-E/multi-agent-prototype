import {readFileSync} from 'fs';
const html=readFileSync(new URL('../index.html',import.meta.url),'utf8');
let fails=0;const ok=(n,c)=>{console.log((c?'PASS':'FAIL')+': '+n);if(!c)fails++;};
// pure logic extracted from the shipped page
const pure=html.split('/*ARCH_PURE_START*/')[1].split('/*ARCH_PURE_END*/')[0];
const P=new Function(pure+';return{archHash,archNextSeq,archTruncateDetail,archDiffLines,'
  +'archBackoffDecision,archCapacity,archGuardDecision,archCheckerDecision,archScopeAllows,'
  +'archPriorityRank,archSyncState,archMergeEvents};')();
ok('hash stable + content-sensitive',P.archHash('abc')===P.archHash('abc')&&P.archHash('abc')!==P.archHash('abd'));
ok('next seq monotonic past max',P.archNextSeq([{seq:3},{seq:9},{seq:5}],2)===10);
ok('next seq empty',P.archNextSeq([],0)===1);
const tr=P.archTruncateDetail('x'.repeat(900),500);
ok('detail truncated with hash ref',tr.detail.length<=501&&!!tr.hash&&tr.len===900);
ok('short detail untouched',P.archTruncateDetail('hi',500).detail==='hi');
const diff=P.archDiffLines('a\nb\nc','a\nx\nc\nd');
ok('diff marks removed',diff.includes('- b'));
ok('diff marks added',diff.includes('+ x')&&diff.includes('+ d'));
ok('diff keeps context',diff.includes('  a')&&diff.includes('  c'));
ok('backoff 429 retry-after honoured',(()=>{const d=P.archBackoffDecision({status:429,retryAfterMs:3000},0);
  return d.retry&&d.delayMs===3000;})());
ok('backoff retry-after capped 10s',P.archBackoffDecision({status:503,retryAfterMs:60000},0).delayMs===10000);
ok('backoff network pre-response',P.archBackoffDecision({message:'Failed to fetch'},1).retry);
ok('backoff max 2 retries',!P.archBackoffDecision({status:429},2).retry);
ok('backoff auth immediate error',!P.archBackoffDecision({status:401},0).retry);
ok('backoff other 4xx immediate',!P.archBackoffDecision({status:400},0).retry);
ok('backoff timeout not retried',!P.archBackoffDecision({isTimeout:true},0).retry);
ok('capacity hardware based',P.archCapacity(12,null)===12);
ok('capacity leader override any value',P.archCapacity(4,25)===25);
ok('capacity fallback',P.archCapacity(0,null)===4);
ok('guard warn default',P.archGuardDecision(undefined)==='warn'&&P.archGuardDecision('warn')==='warn');
ok('guard pause only explicit',P.archGuardDecision('pause')==='pause');
ok('checker advisory default',P.archCheckerDecision(undefined)==='advisory');
ok('checker enforce only explicit',P.archCheckerDecision('enforce')==='enforce');
ok('scope none allows all',P.archScopeAllows(null,'srv','tool'));
ok('scope list allows listed',P.archScopeAllows(['read'],'srv','read'));
ok('scope list blocks unlisted',!P.archScopeAllows(['read'],'srv','write'));
ok('scope server map',P.archScopeAllows({srv:['read']},'srv','read')
  &&!P.archScopeAllows({srv:['read']},'srv','write')
  &&P.archScopeAllows({srv:['read']},'other','write'));
ok('scope wildcard',P.archScopeAllows(['*'],'srv','anything')
  &&P.archScopeAllows(['srv:*'],'srv','anything'));
ok('priority rank order',P.archPriorityRank('high')>P.archPriorityRank('normal')
  &&P.archPriorityRank('normal')>P.archPriorityRank('background'));
ok('sync live/stale/offline',P.archSyncState(true,1000,2000)==='live'
  &&P.archSyncState(true,1000,999999)==='stale'
  &&P.archSyncState(false,1000,2000)==='offline');
const merged=P.archMergeEvents(
  [{seq:1,id:'a'},{seq:2,id:'b'}],
  [{seq:2,id:'b'},{seq:3,id:'c'},{seq:3,id:'c'}]);
ok('import dedupe by seq+id',merged.added===1&&merged.events.length===3);
ok('import sorted by seq',merged.events.map(e=>e.seq).join()==='1,2,3');
// wiring in shipped page
for(const s of ['ARCH_FINAL_WEB','appendEvent','multi-agent-events-v1','payloadHash',
  'run_started','run_finished','run_interrupted','unfinished on load',
  'archManifest','Manifest (function/access information)','manifest:(typeof archManifest',
  'blackboard_post','blackboard_read','peer_message','artifact_create','artifact_list',
  'artifact_get','artifact_fork','artifact_diff','capacity_info','workspace_info',
  'guard_set','tool_scope_set','run_fork','EMPLOYEE_ARCH','handleArchTool',
  'multi-agent-artifacts-v1','parentVersion','forkedFrom','show_output',
  'multi-agent-blackboard-v1','toolScope','mcp_disconnect','lastError','bridge_failure',
  'markInterrupted','intervention','archGate','data-arch-act','Steer run','Pause run',
  'Cancel run','takeWakeups','Wakeups since your last turn',
  'queue_waiting','queue_started','waiting for a capacity slot','set_priority',
  'data-arch-queue-priority','data-arch-run-priority',
  'provider_backoff','archBackoffTry','same model/provider',
  'exportEvents','importEvents','export_events','import_events','dedupe by seq+id',
  'data-arch-filter','Live event timeline','sync:',
  'chat_fork','parentThreadId','archived:!!t.archived','archive_parent',
  'config_version','configVersion','cfgChanged',
  'warn-only by default','checker advisory','warn-only, continuing',
  'capacity-based parallel, no fixed clamp','hardwareConcurrency',
  'provider-required','budget+32768',
  'No token cap on normal chat','max_output_tokens only for ping/test',
  'workspace:{available:false','AWS workspace is the final phase',
  'tool_call','delegation','queue_priority','sync_import'])
  ok('wired: '+s,html.includes(s));
// removed hard limits
ok('no slice(-100) history prune',!html.includes('.slice(-100)'));
ok('no parallel clamp 8',!html.includes('Math.min(8,Number(args.parallel)'));
ok('no ready batch slice 20',!html.includes('ready.slice(0,20)'));
ok('no Responses token floors',!html.includes('floors[eff]')&&!html.includes('max:16000'));
ok('no Anthropic budget+2048 cap',!html.includes('budget+2048'));
ok('responses cap only when maxTokens passed',
  html.includes('...(opts&&opts.maxTokens?{max_output_tokens:(opts&&opts.maxTokens)}:{})'));
// composer / UI lock untouched markers still present
ok('composer untouched marker',html.includes('composer seam no black line')||html.includes('composer-wrap'));
// every inline script parses
let si=0;for(const m of html.matchAll(/<script(?![^>]*src=)[^>]*>([\s\S]*?)<\/script>/g)){
  si++;try{new Function(m[1]);}catch(e){ok('inline script '+si+' parses: '+e.message,false);}}
ok('inline scripts all parse ('+si+')',si>=10);
console.log(fails?fails+' FAIL':'ALL PASS');process.exit(fails?1:0);

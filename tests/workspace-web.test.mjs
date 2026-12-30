import {readFileSync} from 'fs';
const html=readFileSync(new URL('../index.html',import.meta.url),'utf8');
let fails=0;const ok=(n,c)=>{console.log((c?'PASS':'FAIL')+': '+n);if(!c)fails++;};

/* static wiring */
for(const s of ['workspace_info','workspace_project','workspace_exec',
  'workspace_files','workspace_git','multi-agent-workspace',
  'id="wsUrl"','id="wsToken"','type="password"','id="wsSave"','id="wsTest"',
  'Test connection','Save workspace','workspaceSettingsHTML',
  'workspaceManifestInfo','workspaceAccessInfo','workspaceStatusLine',
  "workspaceFetch('GET','/info'","workspaceFetch('GET','/projects'",
  "workspaceFetch('POST','/projects'","workspaceFetch('POST','/exec'",
  "scopedQuery('/files'","scopedQuery('/file'","workspaceFetch('PUT','/file'",
  "workspaceFetch('POST','/git'","'Authorization']='Bearer '+cfg.token",
  'out.workspace=workspaceManifestInfo()',
  'workspace:(typeof workspaceManifestInfo'])
  ok('wired: '+s,html.includes(s));
ok('no stale workspace-unavailable-until-AWS text',
  !html.includes('workspace unavailable until AWS'));
ok('no per-employee pre-creation endpoint in web wiring',
  !html.includes("'/employees'")&&!html.includes('"/employees"'));
const mod=html.split('/* ---------- AWS workspace')[1].split('</script>')[0];
ok('manifest path never returns raw token',
  !mod.includes('token:cfg.token')&&mod.includes('token:workspaceTokenInfo(cfg)'));
ok('token scrubbed from tool results',mod.includes('workspaceScrub'));
ok('project scope in tool descriptions',
  mod.includes('employeeId optionally scopes to a subdir inside the project'));

/* functional: run the shipped workspace module with stubs */
const store=new Map();
const localStorage={getItem:k=>store.has(k)?store.get(k):null,
  setItem:(k,v)=>store.set(k,String(v)),removeItem:k=>store.delete(k)};
let calls=[],queue=[];
const fetchWithTimeout=(url,init,ms)=>{calls.push({url,init,ms});
  const r=queue.shift();
  if(!r)return Promise.reject(new Error('no stubbed response'));
  if(r.reject)return Promise.reject(r.reject);
  return Promise.resolve({ok:r.status<300,status:r.status,
    text:()=>Promise.resolve(typeof r.body==='string'?r.body:JSON.stringify(r.body))});};
const MAIN_TOOLS=[],EMPLOYEE_TOOLS=[];
const window={};
const esc=s=>String(s==null?'':s).replace(/[&<>"]/g,
  c=>({'&':'&amp;','<':'&lt;','>':'&gt;','"':'&quot;'}[c]));
const keyFingerprint=k=>{let h=5381;for(const c of String(k))h=((h<<5)+h+c.charCodeAt(0))>>>0;
  return 'k'+h.toString(36)+'-'+String(k).length;};
const wsStart=html.indexOf('/* ---------- AWS workspace');
const script=html.slice(wsStart,html.indexOf('</script>',wsStart));
const W=new Function('window','localStorage','fetchWithTimeout','MAIN_TOOLS',
  'EMPLOYEE_TOOLS','esc','keyFingerprint','fmtTime','$','toast','document',
  script+';return{workspaceTool,workspaceManifestInfo,workspaceAccessInfo,'
  +'workspaceStatusLine,workspaceSettingsHTML,WORKSPACE_TOOLS};')(
  window,localStorage,fetchWithTimeout,MAIN_TOOLS,EMPLOYEE_TOOLS,esc,
  keyFingerprint,()=>'12:00',()=>null,()=>{},undefined);
const leader={name:'Leader',leader:true},emp={name:'Coder',leader:false};
const names=a=>a.map(t=>t.name);
ok('tools defined for Leader',
  ['workspace_info','workspace_project','workspace_exec','workspace_files',
   'workspace_git'].every(n=>names(MAIN_TOOLS).includes(n)));
ok('tools defined for Employees',
  ['workspace_info','workspace_project','workspace_exec','workspace_files',
   'workspace_git'].every(n=>names(EMPLOYEE_TOOLS).includes(n)));

let out=JSON.parse(await W.workspaceTool(leader,'workspace_info',{}));
ok('unconfigured info honest error',out.ok===false&&out.state==='unavailable'
  &&/Leader Settings/.test(out.howToConnect)&&calls.length===0);
out=JSON.parse(await W.workspaceTool(emp,'workspace_exec',
  {projectId:'p1',command:'ls'}));
ok('unconfigured exec clear error, nothing run',
  out.ok===false&&/not configured/.test(out.error)&&calls.length===0);
ok('unconfigured manifest unavailable host null',
  W.workspaceManifestInfo().available===false
  &&W.workspaceManifestInfo().host===null);
ok('unconfigured settings status honest',
  W.workspaceSettingsHTML().includes('unavailable, not configured')
  &&W.workspaceSettingsHTML().includes('id="wsToken" type="password"'));

const TOKEN='ws-secret-token-123';
store.set('multi-agent-workspace',
  JSON.stringify({url:'https://ws.example.com:8443/',token:TOKEN}));
const man=W.workspaceManifestInfo();
ok('configured manifest available + host-only url',
  man.available===true&&man.configured===true
  &&man.url==='ws.example.com:8443'&&man.host==='ws.example.com:8443');
ok('manifest token masked fingerprint only',
  !JSON.stringify(man).includes(TOKEN)&&/masked \(set, fingerprint/.test(man.token));
ok('access info has no raw token, project scope stated',
  !W.workspaceAccessInfo().includes(TOKEN)
  &&/project-based/.test(W.workspaceAccessInfo()));
ok('status line configured host',/workspace configured/.test(W.workspaceStatusLine())
  &&W.workspaceStatusLine().includes('ws.example.com:8443'));

queue=[{status:200,body:{ok:true,version:'1',projects:2}}];
out=JSON.parse(await W.workspaceTool(leader,'workspace_info',{}));
ok('info fetches GET /info with Bearer, real result',
  out.ok===true&&out.state==='connected'&&out.result.version==='1'
  &&calls.at(-1).url==='https://ws.example.com:8443/info'
  &&calls.at(-1).init.headers.Authorization==='Bearer '+TOKEN
  &&!JSON.stringify(out).includes(TOKEN));

queue=[{status:200,body:{id:'my-app',path:'/srv/my-app'}}];
out=JSON.parse(await W.workspaceTool(leader,'workspace_project',
  {action:'create',name:'My App!'}));
ok('project create POST /projects slug id',
  out.ok===true&&out.projectId==='my-app'
  &&calls.at(-1).url.endsWith('/projects')
  &&JSON.parse(calls.at(-1).init.body).id==='my-app'
  &&JSON.parse(calls.at(-1).init.body).name==='My App!');
queue=[{status:200,body:{projects:[{id:'my-app'}]}}];
out=JSON.parse(await W.workspaceTool(emp,'workspace_project',{action:'list'}));
ok('project list GET /projects',
  out.ok===true&&calls.at(-1).init.method==='GET'
  &&calls.at(-1).url.endsWith('/projects'));
queue=[{status:200,body:{id:'my-app',opened:true}}];
out=JSON.parse(await W.workspaceTool(leader,'workspace_project',
  {action:'open',projectId:'my-app'}));
ok('project open POST /projects ensure',
  out.ok===true&&JSON.parse(calls.at(-1).init.body).id==='my-app');

const before=calls.length;
out=JSON.parse(await W.workspaceTool(emp,'workspace_exec',{command:'ls'}));
ok('exec without projectId error, no fetch',
  out.ok===false&&/needs projectId/.test(out.error)&&calls.length===before);
queue=[{status:200,body:{exitCode:0,stdout:'hi\n',stderr:''}}];
out=JSON.parse(await W.workspaceTool(emp,'workspace_exec',
  {projectId:'my-app',employeeId:'coder-1',command:'echo hi',timeoutMs:5000}));
const execBody=JSON.parse(calls.at(-1).init.body);
ok('exec POST /exec project+employee scoped',
  out.ok===true&&out.result.stdout==='hi\n'
  &&calls.at(-1).url.endsWith('/exec')
  &&execBody.projectId==='my-app'&&execBody.employeeId==='coder-1'
  &&execBody.command==='echo hi'&&execBody.timeoutMs===5000);
queue=[{status:200,body:{exitCode:0,stdout:'',stderr:''}}];
await W.workspaceTool(leader,'workspace_exec',{projectId:'my-app',command:'pwd'});
ok('exec employeeId optional (omitted, project root)',
  !('employeeId' in JSON.parse(calls.at(-1).init.body)));

queue=[{status:200,body:{entries:['a.txt']}}];
out=JSON.parse(await W.workspaceTool(emp,'workspace_files',
  {action:'list',projectId:'my-app',path:'src'}));
ok('files list GET /files scoped query',
  out.ok===true&&calls.at(-1).url.includes('/files?projectId=my-app')
  &&calls.at(-1).url.includes('path=src'));
queue=[{status:200,body:{path:'src/a.txt',content:'hello'}}];
out=JSON.parse(await W.workspaceTool(emp,'workspace_files',
  {action:'read',projectId:'my-app',employeeId:'coder-1',path:'src/a.txt'}));
ok('files read GET /file scoped query',
  out.ok===true&&out.result.content==='hello'
  &&calls.at(-1).url.includes('/file?projectId=my-app&employeeId=coder-1')
  &&calls.at(-1).url.includes('path=src%2Fa.txt'));
queue=[{status:200,body:{written:true}}];
out=JSON.parse(await W.workspaceTool(emp,'workspace_files',
  {action:'write',projectId:'my-app',path:'src/b.txt',content:'new'}));
const putBody=JSON.parse(calls.at(-1).init.body);
ok('files write PUT /file body',
  out.ok===true&&calls.at(-1).init.method==='PUT'
  &&putBody.projectId==='my-app'&&putBody.path==='src/b.txt'
  &&putBody.content==='new');

queue=[{status:200,body:{cloned:true}}];
out=JSON.parse(await W.workspaceTool(emp,'workspace_git',
  {action:'clone',projectId:'my-app',url:'https://github.com/x/y.git'}));
ok('git clone POST /git',
  out.ok===true&&calls.at(-1).url.endsWith('/git')
  &&JSON.parse(calls.at(-1).init.body).action==='clone');
queue=[{status:200,body:{clean:true}}];
out=JSON.parse(await W.workspaceTool(emp,'workspace_git',
  {action:'status',projectId:'my-app'}));
ok('git status POST /git',out.ok===true&&out.result.clean===true);
out=JSON.parse(await W.workspaceTool(emp,'workspace_git',
  {action:'commit',projectId:'my-app'}));
ok('git commit without message clear error',
  out.ok===false&&/needs message/.test(out.error));

queue=[{status:500,body:{error:'boom '+TOKEN}}];
out=JSON.parse(await W.workspaceTool(leader,'workspace_exec',
  {projectId:'my-app',command:'false'}));
ok('server HTTP error clear JSON, token scrubbed',
  out.ok===false&&/HTTP 500/.test(out.error)&&!JSON.stringify(out).includes(TOKEN));
queue=[{reject:new Error('Failed to fetch')}];
out=JSON.parse(await W.workspaceTool(leader,'workspace_info',{}));
ok('unreachable info clear error, state honest',
  out.ok===false&&out.state==='configured but unreachable'
  &&/unreachable/.test(out.error));
ok('settings HTML configured status + masked field',
  W.workspaceSettingsHTML().includes('ws.example.com:8443')
  &&W.workspaceSettingsHTML().includes('type="password"'));

console.log(fails?fails+' FAIL':'ALL PASS');process.exit(fails?1:0);

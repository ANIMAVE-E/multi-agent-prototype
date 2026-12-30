/* GitHub connect/clone/tools mock tests. No real GitHub, no real keys. */
import { spawn, execSync } from 'node:child_process';
import http from 'node:http';
import fs from 'node:fs';
import os from 'node:os';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

const root = path.dirname(fileURLToPath(import.meta.url)) + '/..';
let pass = 0, fail = 0;
const ok = (name, cond, extra='') => { if (cond) { pass++; console.log('PASS', name); }
  else { fail++; console.log('FAIL', name, extra); } };

const TOKEN = 'ghp_mocktoken1234567890';
const ghCalls = [];
const gh = http.createServer((req, res) => {
  let body=''; req.on('data',c=>body+=c); req.on('end',()=>{
    ghCalls.push({method:req.method,url:req.url,auth:req.headers.authorization,body});
    res.setHeader('Content-Type','application/json');
    const j=(o)=>res.end(JSON.stringify(o));
    if (req.url==='/user') return j({login:'mockuser',avatar_url:'https://x/a.png'});
    if (req.url.startsWith('/user/repos')) return j([{full_name:'mockuser/demo',private:true,clone_url:'https://github.com/mockuser/demo.git',default_branch:'main'}]);
    if (req.url==='/repos/mockuser/demo/contents/README.md' && req.method==='GET')
      return j({path:'README.md',sha:'abc',content:Buffer.from('# Demo').toString('base64')});
    if (req.url==='/repos/mockuser/demo/contents/README.md' && req.method==='PUT')
      return j({commit:{sha:'deadbeef'}});
    if (req.url==='/repos/mockuser/demo/issues' && req.method==='POST')
      return j({number:7,html_url:'https://github.com/mockuser/demo/issues/7'});
    if (req.url.startsWith('/repos/mockuser/demo/issues')) return j([{number:1,title:'Bug',state:'open'}]);
    if (req.url.startsWith('/repos/mockuser/demo/pulls')) return j([]);
    if (req.url.startsWith('/search/code')) return j({total_count:1,items:[{repository:{full_name:'mockuser/demo'},path:'a.js'}]});
    res.statusCode=404; j({message:'not found'});
  });
});
await new Promise(r=>gh.listen(0,'127.0.0.1',r));
const ghBase = 'http://127.0.0.1:'+gh.address().port;

/* mock provider: leader calls github list_repos, then read_file, then answers */
let round=0;
const prov = http.createServer((req,res)=>{
  let body=''; req.on('data',c=>body+=c); req.on('end',()=>{
    round++;
    res.setHeader('Content-Type','application/json');
    const toolNames = (JSON.parse(body).tools||[]).map(t=>t.function?t.function.name:t.name);
    if (round===1) {
      ok('backend leader tools include github', toolNames.includes('github'), toolNames.join(','));
      return res.end(JSON.stringify({choices:[{message:{role:'assistant',content:'',
        tool_calls:[{id:'c1',type:'function',function:{name:'github',
          arguments:JSON.stringify({action:'list_repos'})}}]}}],usage:{}}));
    }
    if (round===2) return res.end(JSON.stringify({choices:[{message:{role:'assistant',content:'',
      tool_calls:[{id:'c2',type:'function',function:{name:'github',
        arguments:JSON.stringify({action:'read_file',repo:'mockuser/demo',path:'README.md'})}}]}}],usage:{}}));
    res.end(JSON.stringify({choices:[{message:{role:'assistant',
      content:'Repos checked, README read.'}}],usage:{prompt_tokens:5,completion_tokens:5}}));
  });
});
await new Promise(r=>prov.listen(0,'127.0.0.1',r));
const provBase='http://127.0.0.1:'+prov.address().port+'/v1';

const tmp=fs.mkdtempSync(path.join(os.tmpdir(),'gh-test-'));
/* local bare repo for clone test */
const src=path.join(tmp,'src'); fs.mkdirSync(src);
execSync('git init -q -b main && git config user.email a@b.c && git config user.name t && echo hello > f.txt && git add -A && git commit -qm init',{cwd:src});
const bare=path.join(tmp,'demo.git');
execSync(`git clone -q --bare ${src} ${bare}`);

const port=18799;
const srv=spawn('node',[path.join(root,'workspace-server/server.js')],{env:{...process.env,
  WORKSPACE_TOKEN:'test-token',WORKSPACE_PORT:String(port),
  WORKSPACE_ROOT:path.join(tmp,'ws'),GITHUB_API_BASE:ghBase,
  WORKSPACE_ALLOW_LOCAL_CLONE:'1'},stdio:'pipe'});
const H={Authorization:'Bearer test-token','Content-Type':'application/json'};
const api=async(m,p,b)=>{const r=await fetch('http://127.0.0.1:'+port+p,
  {method:m,headers:H,body:b?JSON.stringify(b):undefined});
  return {status:r.status,json:await r.json().catch(()=>({}))};};
try{
  for(let i=0;i<50;i++){try{const r=await fetch('http://127.0.0.1:'+port+'/health');
    if(r.ok)break;}catch(e){} await new Promise(r=>setTimeout(r,200));}

  /* clone flow */
  const clone=await api('POST','/github/clone',
    {cloneUrl:'file://'+bare,projectId:'demo',token:TOKEN});
  ok('clone to VM ok',clone.status===200&&clone.json.ok,JSON.stringify(clone));
  ok('cloned file present',fs.existsSync(path.join(tmp,'ws','demo','f.txt')));
  const gitConfig=fs.readFileSync(path.join(tmp,'ws','demo','.git','config'),'utf8');
  ok('token NOT in git config',!gitConfig.includes(TOKEN));
  ok('clone url has no token',!gitConfig.includes('x-access-token'));
  const bad=await api('POST','/github/clone',
    {cloneUrl:'https://evil.example.com/x.git',projectId:'evil',token:TOKEN});
  ok('non-github clone url rejected',bad.status===400);

  /* backend run with github tool */
  const run=await api('POST','/runs',{agentId:1,userText:'check my repos',
    system:'You are Main.',history:[],
    githubToken:TOKEN,
    agents:[{id:1,name:'Main Agent',leader:true,provider:'Mock',kind:'openai',
      baseUrl:provBase,apiKey:'mock-key',model:'mock-1',effort:'Low'}]});
  ok('run created',run.status===200||run.status===201,JSON.stringify(run).slice(0,200));
  const runId=run.json.run&&run.json.run.id;
  let final=null;
  for(let i=0;i<60;i++){const r=await api('GET','/runs/'+runId+'?since=0');
    const rr=r.json.run||r.json;
    if(['done','failed','cancelled'].includes(rr.status)){final=rr;break;}
    await new Promise(r=>setTimeout(r,300));}
  ok('run done',final&&final.status==='done',JSON.stringify(final&&final.error));
  ok('github api called with bearer',ghCalls.some(c=>c.auth==='Bearer '+TOKEN));
  ok('list_repos called',ghCalls.some(c=>c.url.startsWith('/user/repos')));
  ok('read_file called',ghCalls.some(c=>c.url.includes('/contents/README.md')));
  ok('token NOT in public run',!JSON.stringify(final).includes(TOKEN));
  const runFiles=fs.readdirSync(path.join(tmp,'ws','.vm-log','runs'));
  const raw=runFiles.map(f=>fs.readFileSync(path.join(tmp,'ws','.vm-log','runs',f),'utf8')).join('');
  ok('token NOT plaintext in run file (encrypted)',!raw.includes(TOKEN));
  const events=fs.existsSync(path.join(tmp,'ws','.vm-log','events.jsonl'))
    ?fs.readFileSync(path.join(tmp,'ws','.vm-log','events.jsonl'),'utf8'):'';
  ok('token NOT in events log',!events.includes(TOKEN));

  /* web wiring */
  const html=fs.readFileSync(path.join(root,'index.html'),'utf8');
  ok('web shelf github chip',html.includes('id="shelfGithub"'));
  ok('github chip initialised + labelled + clickable',
    html.includes('githubChipLabel();')&&
    html.includes("$('shelfGithub').onclick")&&
    html.includes('<span>GitHub</span>')&&
    html.includes('#shelfGithub span{display:inline'));
  ok('web github sheet + clone button',html.includes('Clone to VM')&&html.includes('openGithubSheet'));
  ok('web github tool for main+employees',html.includes("MAIN_TOOLS.push(GITHUB_TOOL)")&&html.includes("EMPLOYEE_TOOLS.push(GITHUB_TOOL)"));
  ok('web token device-only storage',html.includes("multi-agent-github"));
  ok('github logo 20px in chip + static fallback',
    html.includes('#shelfGithub svg{flex:0 0 auto;display:block;width:20px;height:20px}')
    && (html.match(/width="20" height="20" viewBox="0 0 24 24"/g)||[]).length>=2);
  ok('paste repo link field + clone',html.includes('id="ghRepoLink"')
    &&html.includes('id="ghCloneLink"')&&html.includes('function parseRepoLink'));
  ok('connected repo stored + leader informed',html.includes('multi-agent-connected-repo')
    &&html.includes('Connected GitHub repo:'));
  ok('workspace_git push/pull web+server',html.includes("'push','pull'")
    &&fs.readFileSync(path.join(root,'workspace-server/server.js'),'utf8')
      .includes("'pull', '--ff-only'"));
  ok('backend run sends github token + connected repo',
    html.includes('connectedRepo:(typeof connectedRepo'));
  ok('chat sync payload has no github token field',
    !/githubToken/.test(html.split('function chatSyncPayload')[1]?.split('function ')[0]||''));
}finally{ srv.kill(); gh.close(); prov.close(); }
console.log(`\n${pass} PASS, ${fail} FAIL`);
process.exit(fail?1:0);

const {chromium}=require('playwright-core');
const fs=require('fs');const path=require('path');
(async()=>{
 const exe=fs.readdirSync(process.env.HOME+'/.cache/ms-playwright')
   .filter(d=>d.startsWith('chromium-')).sort().pop();
 const base=process.env.HOME+'/.cache/ms-playwright/'+exe;
 const candidates=[base+'/chrome-linux64/chrome',base+'/chrome-linux/headless_shell',
   base+'/chrome-headless-shell-linux64/chrome-headless-shell'];
 const executablePath=candidates.find(p=>fs.existsSync(p));
 console.log('exe',executablePath);
 const browser=await chromium.launch({executablePath,args:['--no-sandbox']});
 const page=await browser.newPage({viewport:{width:354,height:792},deviceScaleFactor:2});
 const shots=[['chat','view=chat&nokey=1'],['chat-configured','view=chat'],['ctx-picker','view=chat&ctx=1'],['picker-nokey','view=chat&picker=1&nokey=1'],['picker','view=chat&picker=1'],['drawer','view=chat&drawer=1'],
  ['agents','view=agents'],['monitor','view=monitor'],['mcp','view=mcp'],
  ['guide','view=guide'],['settings','view=settings'],['agent-picker','view=chat&agentPicker=1'],['drop-provider','view=settings&drop=provider'],['drop-effort','view=settings&drop=effort'],['drop-filter','view=settings&drop=filter'],['drawer-downloading','view=chat&drawer=1&upd='+encodeURIComponent('Downloading v1.4.10 · 47%')],['drawer-permission','view=chat&drawer=1&upd='+encodeURIComponent('Allow install permission, then tap again')],['drawer-uptodate','view=chat&drawer=1&upd='+encodeURIComponent('Up to date ✓ v1.4.10')]];
 for(const [name,q] of shots){
  await page.goto('file://'+path.join(__dirname,'render.html')+'?'+q);
  await page.waitForTimeout(600);
  await page.screenshot({path:path.join(__dirname,'shots',name+'.png')});
  console.log(name);}
 await browser.close();})();

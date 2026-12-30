import {readFileSync} from 'fs';
const html=readFileSync(new URL('../index.html',import.meta.url),'utf8');
let fails=0;const ok=(n,c)=>{console.log((c?'PASS':'FAIL')+': '+n);if(!c)fails++;};
for(const s of [
 '.board-view{height:360px!important',
 '@media(min-width:900px){.board-view{height:420px!important',
 'clampK(k){return Math.max(0.1,Math.min(10,k));}',
 'SHARP ZOOM: resize SVG geometry','d2-diag-bar','flow order inside a band',
 'window is only a viewpoint','Same diagram in plain text',
 'rich-table','chart-card','data-rich="copy"','data-rich="dl"','data-rich="preview"','data-rich="code"','rich-toggle','rich-icon-btn','Same window: preview replaces code in place','aria-label="Copy"','aria-label="Download"',
 'draw_diagram','draw_chart','hydrateDiagrams','parseMermaid',
 'DIAGRAM_THEME_SHARP','prefers-color-scheme:light','EMPLOYEE_DIAGRAM_ACCESS','show_output','EMPLOYEE_TOOLS.push(SHOW_OUTPUT)','MAIN_TOOLS.push(SHOW_OUTPUT)','arrowChainSpec','dia gram','Employees have work-related access','DIAGRAM_TIGHT_FIT','APP_ACTION_ACCESS','app_action','clear_chart','clear_diagram','clear_output','clear_history','MAIN_TOOLS.push(APP_ACTION)','EMPLOYEE_TOOLS.push(APP_ACTION)','does not remain for reference','full access to this website/app equal to the user','CHATS_ORGANIZED','data-history-chat','data-delete-chat','current chat','newThreadFor','switchThread','deleteThread','chatThreads','currentChatByAgent','read another chat','New chat never erases'])
  ok('wired: '+s,html.includes(s));
// every inline script must parse (a block once landed inside a JS string,
// killing rich cards/draw_chart/employee diagram while string checks passed)
let si=0;for(const m of html.matchAll(/<script(?![^>]*src=)[^>]*>([\s\S]*?)<\/script>/g)){
  si++;try{new Function(m[1]);}catch(e){ok('inline script '+si+' parses: '+e.message,false);}}
ok('inline scripts all parse ('+si+')',si>=10);
ok('employee block is real script, not preview string',
  html.indexOf('EMPLOYEE_DIAGRAM_ACCESS')>html.indexOf('function drawChartTool'));
ok('no CSS scale zoom on pan',!/\.board-pan\{[^}]*scale\(/.test(html));
ok('no text Copy/Download/Preview buttons',!/>Copy<|>Download<|▶ Preview</.test(html));
console.log(fails?fails+' FAIL':'ALL PASS');process.exit(fails?1:0);

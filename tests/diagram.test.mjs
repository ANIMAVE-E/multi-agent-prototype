import {readFileSync} from 'fs';
const html=readFileSync(new URL('../index.html',import.meta.url),'utf8');
let fails=0;const ok=(n,c)=>{console.log((c?'PASS':'FAIL')+': '+n);if(!c)fails++;};
for(const s of [
 '.board-view{height:360px!important',
 '@media(min-width:1024px){.board-view{height:420px!important',
 'clampK(k){return Math.max(0.1,Math.min(10,k));}',
 'SHARP ZOOM: resize SVG geometry','d2-diag-bar','flow order inside a band',
 'window is only a viewpoint','Same diagram in plain text',
 'rich-table','chart-card','data-rich="copy"','data-rich="dl"','data-rich="preview"',
 'draw_diagram','draw_chart','hydrateDiagrams','parseMermaid',
 'DIAGRAM_THEME_SHARP','prefers-color-scheme:light','EMPLOYEE_DIAGRAM_ACCESS','show_output','EMPLOYEE_TOOLS.push(SHOW_OUTPUT)','MAIN_TOOLS.push(SHOW_OUTPUT)','arrowChainSpec','dia gram','Employees have work-related access','DIAGRAM_TIGHT_FIT'])
  ok('wired: '+s,html.includes(s));
ok('no CSS scale zoom on pan',!/\.board-pan\{[^}]*scale\(/.test(html));
console.log(fails?fails+' FAIL':'ALL PASS');process.exit(fails?1:0);

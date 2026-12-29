window.global=window;
import React from 'react';
import {createRoot} from 'react-dom/client';
import App from './App';
const q=new URLSearchParams(location.search);
const demo={view:q.get('view')||'chat',drawer:q.get('drawer')==='1',picker:q.get('picker')==='1',agentPicker:q.get('agentPicker')==='1',drop:q.get('drop'),nokey:q.get('nokey')==='1',ctxPicker:q.get('ctx')==='1',upd:q.get('upd')};
createRoot(document.getElementById('root')).render(<App demo={demo}/>);
if(demo.drop){window.__anchor={x:14,y:300,w:174};window.__dropCur=demo.drop==='provider'?'OpenRouter':demo.drop==='effort'?'Low':'Working';}

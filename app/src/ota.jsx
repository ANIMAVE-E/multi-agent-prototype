import React, {useEffect, useState} from 'react';
import {createRoot} from 'react-dom/client';
import {createPortal} from 'react-dom';

const MANIFEST = 'https://multi-agent-prototype.vercel.app/app-update/version.json';
const cur = window.__APP_VERSION__ || {code: 1, name: '1.0.0'};

function plugin() { return window.Capacitor && window.Capacitor.Plugins && window.Capacitor.Plugins.Update; }

async function checkUpdate() {
  const r = await fetch(MANIFEST + '?t=' + Date.now(), {cache: 'no-store'});
  if (!r.ok) throw new Error('Update check failed (' + r.status + ')');
  const m = await r.json();
  return (m.versionCode > cur.code) ? m : null;
}

function Ota() {
  const [upd, setUpd] = useState(null);
  const [state, setState] = useState('');
  const [drawer, setDrawer] = useState(null);

  useEffect(() => {
    if (!plugin()) return;
    checkUpdate().then(m => { if (m) setUpd(m); }).catch(() => {});
    const t = setInterval(() => {
      const d = document.getElementById('drawer');
      if (d && d !== drawer) setDrawer(d);
    }, 800);
    return () => clearInterval(t);
  }, []);

  if (!plugin()) return null;

  const manual = async () => {
    setState('Checking…');
    try {
      const m = await checkUpdate();
      if (m) { setUpd(m); setState(''); }
      else setState('You are on the latest version (v' + cur.name + ')');
    } catch (e) { setState('Could not check for updates. Try again later.'); }
    setTimeout(() => setState(''), 4000);
  };

  const install = async () => {
    setState('Downloading update…');
    try {
      await plugin().downloadAndInstall({url: upd.apkUrl});
      setState('Downloaded. Tap Install in the system prompt.');
    } catch (e) {
      setState((e && e.message) || 'Update failed.');
    }
  };

  const btn = {display:'inline-flex',alignItems:'center',gap:7,width:'fit-content',alignSelf:'flex-start',margin:'8px 0 2px',padding:'7px 12px',minHeight:34,borderRadius:999,border:'1px solid rgba(255,255,255,.14)',background:'rgba(255,255,255,.05)',color:'#fff',fontSize:12.5,fontWeight:600,fontFamily:'inherit',cursor:'pointer',textAlign:'left'};

  return (<>
    {drawer && createPortal(
      <button style={btn} onClick={manual} aria-label="Check for updates">
        <span style={{fontSize:13,lineHeight:1}}>⬇</span>
        <span>Check for updates <span style={{fontSize:11,opacity:.55,fontWeight:500}}>v{cur.name}</span></span>
      </button>, drawer)}
    {state && <div style={{position:'fixed',left:16,right:16,bottom:170,zIndex:9999,background:'rgba(20,20,22,.94)',color:'#fff',border:'1px solid rgba(255,255,255,.16)',borderRadius:16,padding:'12px 16px',fontSize:14,backdropFilter:'blur(14px)'}}>{state}</div>}
    {upd && <div style={{position:'fixed',left:16,right:16,bottom:170,zIndex:9999,background:'rgba(20,20,22,.96)',color:'#fff',border:'1px solid rgba(255,255,255,.18)',borderRadius:20,padding:18,backdropFilter:'blur(16px)',boxShadow:'0 18px 50px rgba(0,0,0,.6)'}}>
      <div style={{fontWeight:700,fontSize:16}}>Update available — v{upd.versionName}</div>
      {upd.notes && <div style={{fontSize:13,opacity:.7,marginTop:6}}>{upd.notes}</div>}
      <div style={{display:'flex',gap:10,marginTop:14}}>
        <button onClick={install} style={{flex:1,padding:'12px',borderRadius:14,border:0,background:'#fff',color:'#000',fontWeight:700,fontSize:14,cursor:'pointer'}}>Update now</button>
        <button onClick={() => setUpd(null)} style={{padding:'12px 18px',borderRadius:14,border:'1px solid rgba(255,255,255,.2)',background:'transparent',color:'#fff',fontSize:14,cursor:'pointer'}}>Later</button>
      </div>
    </div>}
  </>);
}

const el = document.getElementById('ota-root');
if (el) createRoot(el).render(<Ota />);

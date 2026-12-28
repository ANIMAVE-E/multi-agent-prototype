import React, {useEffect, useRef, useState} from 'react';
import {createRoot} from 'react-dom/client';
import {createPortal} from 'react-dom';

const MANIFEST = 'https://multi-agent-prototype.vercel.app/app-update/version.json';
const cur = window.__APP_VERSION__ || {code: 1, name: '1.0.0'};

function plugin() { return window.Capacitor && window.Capacitor.Plugins && window.Capacitor.Plugins.Update; }

/* Fast, never-stuck check: hard 8s timeout, no-store, single flight. */
let inflight = null;
function checkUpdate() {
  if (inflight) return inflight;
  inflight = (async () => {
    const ctl = new AbortController();
    const t = setTimeout(() => ctl.abort(), 8000);
    try {
      const r = await fetch(MANIFEST + '?t=' + Date.now(), {cache: 'no-store', signal: ctl.signal});
      if (!r.ok) throw new Error('check failed');
      const m = await r.json();
      return (m.versionCode > cur.code) ? m : null;
    } finally { clearTimeout(t); inflight = null; }
  })();
  return inflight;
}

const Tick = () => (
  <span aria-hidden="true" style={{display:'inline-grid',placeItems:'center',width:18,height:18,borderRadius:'50%',background:'#fff',color:'#16A34A',flex:'none'}}>
    <svg width="11" height="11" viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="3.2" strokeLinecap="round" strokeLinejoin="round"><path d="m4.5 12.5 5 5 10-11"/></svg>
  </span>
);

function Ota() {
  /* One field only (drawer pill). No separate card/banner ever.
     state: idle | checking | uptodate | available | downloading | error */
  const [state, setState] = useState('idle');
  const [upd, setUpd] = useState(null);
  const [drawer, setDrawer] = useState(null);
  const busy = useRef(false);

  useEffect(() => {
    if (!plugin()) return;
    const d = document.getElementById('drawer');
    if (d) setDrawer(d);
    else {
      const mo = new MutationObserver(() => {
        const el = document.getElementById('drawer');
        if (el) { setDrawer(el); mo.disconnect(); }
      });
      mo.observe(document.body, {childList: true, subtree: true});
      setTimeout(() => mo.disconnect(), 10000);
    }
    checkUpdate().then(m => {
      if (m) { setUpd(m); setState('available'); }
      else setState('uptodate');
    }).catch(() => {});
  }, []);

  if (!plugin() || !drawer) return null;

  const run = async () => {
    if (busy.current) return;
    if (state === 'available' && upd) {
      busy.current = true; setState('downloading');
      try {
        await plugin().downloadAndInstall({url: upd.apkUrl});
        setState('available');
      } catch (e) { setState('error'); }
      busy.current = false;
      return;
    }
    busy.current = true; setState('checking');
    try {
      const m = await checkUpdate();
      if (m) { setUpd(m); setState('available'); }
      else setState('uptodate');
    } catch (e) { setState('error'); }
    busy.current = false;
  };

  const green = state === 'uptodate';
  const btn = {
    display:'inline-flex', alignItems:'center', gap:7, width:'fit-content', alignSelf:'flex-start',
    margin:'8px 0 2px', padding:'7px 12px', minHeight:34, borderRadius:999,
    border:'1px solid ' + (green ? '#22C55E' : 'rgba(255,255,255,.14)'),
    background: green ? '#22C55E' : 'rgba(255,255,255,.05)',
    color: green ? '#052e12' : '#fff',
    fontSize:12.5, fontWeight:700, fontFamily:'inherit', cursor:'pointer', textAlign:'left',
    transition:'background .25s ease,border-color .25s ease,color .25s ease',
    WebkitTapHighlightColor:'transparent'
  };

  const label =
    state === 'checking' ? 'Checking…' :
    state === 'uptodate' ? 'Up to date' :
    state === 'available' ? 'Update available' :
    state === 'downloading' ? 'Downloading…' :
    state === 'error' ? 'Tap to retry' :
    'Check for updates';

  return createPortal(
    <button style={btn} onClick={run} aria-label={label} aria-live="polite">
      {green ? <Tick/> : <span aria-hidden="true" style={{fontSize:13,lineHeight:1}}>⬇</span>}
      <span>{label}{state === 'idle' && <span style={{fontSize:11,opacity:.55,fontWeight:500}}> v{cur.name}</span>}</span>
    </button>, drawer);
}

const el = document.getElementById('ota-root');
if (el) createRoot(el).render(<Ota />);

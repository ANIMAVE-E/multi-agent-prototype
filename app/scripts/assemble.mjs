import fs from 'node:fs';
import path from 'node:path';
const root = path.resolve(import.meta.dirname, '..');
const repoIndex = process.env.SITE_INDEX || path.resolve(root, '../multi-agent-android-repo/index.html');
let html = fs.readFileSync(repoIndex, 'utf8');
// Offline standalone: bundle React UMD locally instead of CDN (app only, website untouched)
const react = fs.readFileSync(path.join(root,'src/vendor/react.min.js'),'utf8').replace(/<\/script>/g,'<\\/script>');
const reactDom = fs.readFileSync(path.join(root,'src/vendor/react-dom.min.js'),'utf8').replace(/<\/script>/g,'<\\/script>');
html = html.replace('<script src="https://cdnjs.cloudflare.com/ajax/libs/react/18.3.1/umd/react.production.min.js"></script>', ()=>'<script>'+react+'</script>');
html = html.replace('<script src="https://cdnjs.cloudflare.com/ajax/libs/react-dom/18.3.1/umd/react-dom.production.min.js"></script>', ()=>'<script>'+reactDom+'</script>');
if (html.includes('src="https://cdnjs')) throw new Error('CDN script still present');
const bridge = fs.readFileSync(path.join(root, 'src/bridge.js'), 'utf8');
const ota = fs.readFileSync(path.join(root, 'dist-ota/ota.js'), 'utf8');
const version = JSON.parse(fs.readFileSync(path.join(root, 'app-version.json'), 'utf8'));
const inject = `<script>window.__APP_VERSION__=${JSON.stringify({code: version.versionCode, name: version.versionName})};</script>`
  + `<script>${bridge}</script><div id="ota-root"></div><script>${ota.replace(/<\/script>/g, '<\\/script>')}</script>`;
if (!html.includes('</body>')) throw new Error('no </body> in site index');
html = html.replace('</body>', () => inject + '</body>');
fs.mkdirSync(path.join(root, 'dist'), {recursive: true});
fs.writeFileSync(path.join(root, 'dist/index.html'), html);
console.log('assembled dist/index.html', html.length, 'bytes, version', version.versionName, version.versionCode);

# Construye la PWA instalable en app/ a partir de index.html
import re, pathlib
from PIL import Image, ImageDraw
src = pathlib.Path('index.html').read_text()
src = src.replace('<meta name="claude:viewport-fit-sides" content="cover">\n', '')
title_end = src.index('</title>') + len('</title>')
style_start = src.index('<style>'); body_start = src.index('</style>') + len('</style>')
head = src[title_end:body_start]
# fonts travel with the app (they work offline and inside the APK)
import re as _re, shutil
head, nf = _re.subn(r'<link rel="preconnect" href="https://fonts.googleapis.com">\n<link href="https://fonts.googleapis.com/css2[^"]*" rel="stylesheet">', '<link rel="stylesheet" href="fonts/fonts.css">', head)
assert nf == 1, 'no encontré el enlace de Google Fonts'
body = src[body_start:]
page = f'''<!doctype html>
<html lang="es">
<head>
<meta charset="utf-8">
<meta name="viewport" content="width=device-width,initial-scale=1,viewport-fit=cover">
<title>Rizo</title>
<meta name="description" content="Reproductor de música">
<meta name="theme-color" content="#0b0b0f">
<meta name="color-scheme" content="dark">
<meta name="darkreader-lock">
<meta name="apple-mobile-web-app-capable" content="yes">
<meta name="mobile-web-app-capable" content="yes">
<meta name="apple-mobile-web-app-status-bar-style" content="black-translucent">
<meta name="apple-mobile-web-app-title" content="Rizo">
<link rel="manifest" href="manifest.webmanifest">
<link rel="icon" href="icons/favicon-64.png">
<link rel="apple-touch-icon" href="icons/apple-touch-icon.png">
{head}
<style>
html{{-webkit-text-size-adjust:100%}}
body{{-webkit-tap-highlight-color:transparent;overscroll-behavior:none}}
button,.chip,.row,.q,.nav{{-webkit-user-select:none;user-select:none;touch-action:manipulation}}
.app{{padding-top:max(8px,env(safe-area-inset-top,0px))}}
</style>
</head>
<body>
{body}
<script>
if('serviceWorker' in navigator)addEventListener('load',()=>navigator.serviceWorker.register('sw.js').catch(()=>{{}}));
</script>
</body>
</html>
'''
out = pathlib.Path('docs'); (out/'icons').mkdir(parents=True, exist_ok=True)
if (out/'fonts').exists(): shutil.rmtree(out/'fonts')
shutil.copytree('fonts-src', out/'fonts')
FONTS = ["fonts/fonts.css"] + ["fonts/" + f.name for f in sorted(pathlib.Path('fonts-src').glob('*.woff2'))]
(out/'index.html').write_text(page)
(out/'manifest.webmanifest').write_text('''{
  "name": "Rizo — Reproductor de música",
  "short_name": "Rizo",
  "description": "Reproductor de música con ondas, letras y portadas en HD",
  "lang": "es",
  "id": "./",
  "start_url": "./",
  "categories": ["music", "entertainment"],
  "scope": "./",
  "display": "fullscreen",
  "display_override": ["fullscreen", "standalone"],
  "orientation": "any",
  "background_color": "#0b0b0f",
  "theme_color": "#0b0b0f",
  "share_target": {
    "action": "./compartir",
    "method": "POST",
    "enctype": "multipart/form-data",
    "params": {"title": "title", "text": "text", "files": [{"name": "audio", "accept": ["audio/*", ".mp3", ".m4a", ".flac", ".ogg", ".opus", ".wav", ".aac"]}]}
  },
  "file_handlers": [
    {"action": "./", "accept": {"audio/mpeg": [".mp3"], "audio/mp4": [".m4a"], "audio/flac": [".flac"], "audio/ogg": [".ogg", ".opus"], "audio/wav": [".wav"], "audio/aac": [".aac"]}}
  ],
  "icons": [
    {"src": "icons/icon-192.png", "sizes": "192x192", "type": "image/png"},
    {"src": "icons/icon-512.png", "sizes": "512x512", "type": "image/png"},
    {"src": "icons/icon-maskable-512.png", "sizes": "512x512", "type": "image/png", "purpose": "maskable"}
  ]
}
''')
(out/'sw.js').write_text('''const CACHE='rizo-v9';
const SHELL=['./','index.html','manifest.webmanifest','icons/icon-192.png','icons/icon-512.png','icons/apple-touch-icon.png','icons/favicon-64.png','''+','.join(repr(f) for f in FONTS)+'''];
self.addEventListener('install',e=>{e.waitUntil(caches.open(CACHE).then(c=>c.addAll(SHELL)));self.skipWaiting()});
self.addEventListener('activate',e=>{e.waitUntil(caches.keys().then(ks=>Promise.all(ks.filter(k=>k!==CACHE).map(k=>caches.delete(k)))));self.clients.claim()});
// songs shared from other apps ("Compartir → Rizo") arrive here as a POST
function openDB(){return new Promise((res,rej)=>{const r=indexedDB.open('onda',3);r.onupgradeneeded=()=>{const d=r.result;for(const [n,k] of [['songs','k'],['lyrics','id'],['handles','id'],['inbox','id']])if(!d.objectStoreNames.contains(n))d.createObjectStore(n,{keyPath:k})};r.onsuccess=()=>res(r.result);r.onerror=()=>rej(r.error)})}
async function receiveShare(req){
  let n=0;
  try{
    const fd=await req.formData(),files=fd.getAll('audio').filter(f=>f&&typeof f!=='string');
    const db=await openDB();
    await new Promise((res,rej)=>{const tx=db.transaction('inbox','readwrite');for(const f of files){tx.objectStore('inbox').put({id:Date.now()+'-'+Math.random(),name:f.name,type:f.type,blob:f});n++}tx.oncomplete=res;tx.onerror=()=>rej(tx.error)});
  }catch(e){}
  return Response.redirect(new URL('./?compartido='+n,self.registration.scope).href,303);
}
self.addEventListener('fetch',e=>{
  const u=new URL(e.request.url);
  if(e.request.method==='POST'&&u.origin===location.origin&&u.pathname.endsWith('/compartir')){e.respondWith(receiveShare(e.request));return}
  if(e.request.method!=='GET'||u.protocol==='blob:'||u.protocol==='data:')return;
  if(u.origin===location.origin){
    // red primero para ver siempre la última versión; caché si no hay conexión
    e.respondWith(fetch(e.request).then(r=>{const c=r.clone();caches.open(CACHE).then(x=>x.put(e.request,c));return r}).catch(()=>caches.match(e.request).then(r=>r||caches.match('index.html'))));
  }else if(/fonts\\.(googleapis|gstatic)\\.com$|mzstatic\\.com$/.test(u.host)){
    e.respondWith(caches.match(e.request).then(r=>r||fetch(e.request).then(n=>{const c=n.clone();caches.open(CACHE).then(x=>x.put(e.request,c));return n})));
  }
});
''')
import shutil
src = pathlib.Path('icons-src')
if not src.exists():
    raise SystemExit('Faltan los iconos: ejecuta primero  node render-icons.js')
for f in src.glob('*.png'):
    shutil.copy(f, out/'icons'/f.name)
# página de descarga: docs/descargar/ (GitHub Pages → /descargar/)
land = pathlib.Path('landing')
if land.exists():
    dst = out/'descargar'
    if dst.exists(): shutil.rmtree(dst)
    shutil.copytree(land, dst)
    ver = re.search(r'versionName "([^"]+)"', pathlib.Path('native/android/app/build.gradle').read_text()).group(1)
    apk = next((p for p in (pathlib.Path('Rizo.apk'), pathlib.Path('docs/Rizo.apk')) if p.exists()), pathlib.Path('Rizo.apk'))
    size = f"{apk.stat().st_size/1048576:.1f} MB" if apk.exists() else "APK"
    (dst/'index.html').write_text((dst/'index.html').read_text().replace('{{VERSION}}', ver).replace(' · APK · {{SIZE}}', ' · ' + size if apk.exists() else '').replace('{{SIZE}}', size))
# política de privacidad: docs/privacidad/ (la piden las tiendas de apps)
priv = pathlib.Path('privacidad')
if priv.exists():
    dst = out/'privacidad'
    if dst.exists(): shutil.rmtree(dst)
    shutil.copytree(priv, dst)
print('ok')

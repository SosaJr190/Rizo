const CACHE='rizo-v4';
const SHELL=['./','index.html','manifest.webmanifest','icons/icon-192.png','icons/icon-512.png','icons/apple-touch-icon.png','icons/favicon-64.png','fonts/fonts.css','fonts/Archivo-normal-800.woff2','fonts/BricolageGrotesque-normal-400-700.woff2','fonts/DMMono-normal-400.woff2','fonts/DMMono-normal-500.woff2','fonts/Fraunces-italic-400-700.woff2','fonts/Fraunces-normal-400-700.woff2'];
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
  }else if(/fonts\.(googleapis|gstatic)\.com$|mzstatic\.com$/.test(u.host)){
    e.respondWith(caches.match(e.request).then(r=>r||fetch(e.request).then(n=>{const c=n.clone();caches.open(CACHE).then(x=>x.put(e.request,c));return n})));
  }
});

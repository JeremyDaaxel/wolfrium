'use strict';
const el = id => document.getElementById(id);
const canvas = el('canvas'), panel = el('panel'), statusLine = el('status'), start = el('start');
let meta, session, failed = false, active = false;
const held = new Map();
function problem(err) {
  if (failed) return;
  failed = true;
  console.error(String(err).slice(0,500));
  panel.hidden = false;
  el('title').textContent = 'No se pudo ejecutar el juego';
  statusLine.textContent = String(err?.message || err).slice(0,360) + ' · Vuelve a Wolfrium para elegir otro motor.';
  start.disabled = false;
  start.textContent = 'Reintentar';
  start.onclick = () => location.reload();
}
window.addEventListener('error', e => problem(e.error || e.message));
window.addEventListener('unhandledrejection', e => problem(e.reason));
function full() {
  if (!document.fullscreenElement) document.documentElement.requestFullscreen?.().then(()=>screen.orientation?.lock?.('landscape')).catch(()=>{});
  else document.exitFullscreen().catch(()=>{});
}
el('full').onclick = full;
el('name').onclick = () => { if(confirm('¿Reiniciar la prueba web? Se perderá el avance temporal.')) location.reload(); };
function send(n,down){
  if (!active) return;
  {
    const code=['ArrowUp','ArrowDown','ArrowLeft','ArrowRight','KeyA','KeyX','KeyZ','KeyS','KeyD','KeyC','KeyQ','KeyW','ShiftLeft'][n];
    window.dispatchEvent(new KeyboardEvent(down?'keydown':'keyup',{code,key:code.startsWith('Key')?code[3].toLowerCase():code,bubbles:true,cancelable:true}));
  }
}
function release(id){
  const b=held.get(id);
  if(b){held.delete(id);if(![...held.values()].includes(b)){b.classList.remove('pressed');send(+b.dataset.key,false);}}
}
for (const [n,label,x,y] of [[0,'▲',2,1],[1,'▼',2,3],[2,'◀',1,2],[3,'▶',3,2],[5,'X',2,3],[6,'Z',3,2],[12,'⇧',1,2],[9,'C',2,1]]) {
  const b=document.createElement('button');
  b.textContent=label;b.dataset.key=n;b.style.cssText='--x:'+x+';--y:'+y;
  b.addEventListener('pointerdown',e=>{
    e.preventDefault();b.setPointerCapture(e.pointerId);held.set(e.pointerId,b);b.classList.add('pressed');send(n,true);
  });
  b.onlostpointercapture=b.onpointerup=b.onpointercancel=e=>release(e.pointerId);
  el(n<4?'pad':'keys').append(b);
}
window.onblur=()=>{for(const id of held.keys())release(id);};
function resize(){
  if(canvas.height>0)canvas.style.setProperty('--ar',canvas.width/canvas.height);
}
new MutationObserver(resize).observe(canvas,{attributes:true,attributeFilter:['width','height']});
async function get(path,opts){
  let r=await fetch(path,opts);
  if(!r.ok)throw Error(path+' · HTTP '+r.status);
  return r;
}
const asset=name=>new URL(name,location.href).href;
async function retrom(){
  const mod=await import(asset('wolf.mjs'));
  const index = new Map(meta.files.map((file,i)=>[file.path,i]));
  const readFile=async (path,offset,length)=>{
    if(!length)return new Uint8Array();
    const id=index.get(path);
    if(id===undefined)throw Error('No se encontró '+path);
    const r=await get('file/'+id,{headers:{Range:'bytes='+offset+'-'+(offset+length-1)}});
    return new Uint8Array(await r.arrayBuffer());
  };
  session=await mod.create({canvas,files:meta.files,readFile,workerURL:asset('wolf-worker.mjs'),
    wasmURL:asset('wolf_bg.wasm'),fontURL:asset('font.ttf'),audioWorkletURL:asset('audio-worklet.mjs'),
    loadSoundfont:async()=>new Uint8Array(await (await get('soundfont.sf2')).arrayBuffer()),
    executionMode:'compat',renderer:'software2d',identity:'wolfrium-local',onFailure:problem,
    onExit:()=>problem('El motor terminó la sesión.'),onSize:(w,h)=>canvas.style.setProperty('--ar',w/h)});
}
function script(name){
  return new Promise((resolve,reject)=>{
    const s=document.createElement('script');s.src=name;s.onload=resolve;s.onerror=()=>reject(Error(name));document.body.appendChild(s);
  });
}
async function launch(){
  start.disabled=true;statusLine.textContent='Cargando archivos locales…';
  if(!document.fullscreenElement)full();
  await retrom();
  if(!failed){active=true;panel.hidden=true;canvas.focus();resize();}
}
(async()=>{
  meta=await (await get('manifest')).json();
  el('name').textContent='Retrom';
  el('engine').textContent='WOLFRIUM  /  '+el('name').textContent.toUpperCase();
  el('title').textContent=meta.title;
  statusLine.textContent='Prueba local en el navegador. Usa Z para aceptar y X para volver. El avance web se pierde al cerrar o recargar. Las partidas nativas quedan separadas.';
  start.disabled=false;start.onclick=()=>launch().catch(problem);
})().catch(problem);

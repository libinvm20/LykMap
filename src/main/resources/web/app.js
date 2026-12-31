'use strict';
(() => {
  const $ = id => document.getElementById(id);
  const el = (type, cls, text) => {
    const n = document.createElement(type);
    if (cls) n.className = cls;
    if (text != null) n.textContent = text;
    return n;
  };
  const icon = id => {
    const svg = document.createElementNS('http://www.w3.org/2000/svg', 'svg');
    const use = document.createElementNS(svg.namespaceURI, 'use');
    use.setAttribute('href', '#' + id); svg.append(use);
    return svg;
  };
  function button(parent, cls, label, fn) {
    const b = el('button', cls);
    b.setAttribute('aria-label', label); b.title = label;
    b.onclick = fn; parent.append(b); return b;
  }
  const demo = window.lykPreview;
  const worlds = {overworld:'Overworld', nether:'Nether', end:'The End'};
  const canvas = $('terrain'), ctx = canvas.getContext('2d');
  const mobile = matchMedia('(max-width:715px)');
  const clamp = (n,min,max) => Math.max(min,Math.min(max,n));
  let state = {markers:[], players:[]}, world = 'overworld', tab = 'players';
  let w,h,dpr,minZoom,cx=0,cz=0,zoom=2,anim,following,revision,online=false,ready=false;
  let pointer,frame,rowsKey='',emptySince=0,lastEmptyCheck,detailVersion;
  const maxZoom=64;
  const tileSize = 256, tiles = new Map(), pins = new Map(), views = new Map();
  const pointers = new Map();
  let loading=0, visible=new Set(), todo=[];
  const screenX = x => (x-cx)*zoom+w/2, screenZ = z => (z-cz)*zoom+h/2;
  const fromScreen = (x,z) => [cx+(x-w/2)/zoom,cz+(z-h/2)/zoom];
  const spawn = () => state.markers.find(m => m.spawn);
  const player = name => state.players.find(p => p.name === name);
  const schedule = () => { if (!frame) frame = requestAnimationFrame(draw); };
  const setCoords = () => {
    const [x,z] = pointer ? fromScreen(...pointer) : [cx,cz];
    $('x').textContent=Math.floor(x); $('z').textContent=Math.floor(z);
  };
  function resize() {
    w=innerWidth; h=innerHeight; dpr=Math.min(2,devicePixelRatio || 1);
    canvas.width=Math.round(w*dpr); canvas.height=Math.round(h*dpr);
    minZoom=Math.max(.5,Math.max(w,h)/4096);
    zoom=Math.max(minZoom,zoom);
    ctx.imageSmoothingEnabled=false;
    schedule();
  }
  function forget(key) {
    const item=tiles.get(key);
    item?.img?.close?.();
    tiles.delete(key);
  }
  async function loadTile(key, entry) {
    loading++;
    try {
      let image;
      if (demo) image=demo.tile(key);
      else {
        const response=await fetch('/tiles/'+key+'.png',{cache:'no-cache',signal:AbortSignal.timeout(12000)});
        if(response.status===202) {
          // Keep the last complete image while the worker is busy or TPS protection is active.
          entry.done=true;
          const retry=state.status==='live'?1000:5000;
          setTimeout(()=>{if(tiles.get(key)===entry){entry.stale=true;schedule();}},retry);
          return;
        }
        if(response.status===200) {
          const blob=await response.blob();
          if (window.createImageBitmap) image=await createImageBitmap(blob);
          else {
            const url=URL.createObjectURL(blob);
            try { image=new Image(); image.src=url; await image.decode(); }
            finally { URL.revokeObjectURL(url); }
          }
        } else if(response.status!==204) throw Error(response.status);
      }
      if (tiles.get(key)===entry) { entry.img?.close?.(); entry.img=image; entry.done=true; }
      else image?.close?.();
    } catch {
      if (tiles.get(key)===entry) {
        entry.done=true;
        setTimeout(()=>{if(tiles.get(key)===entry){forget(key); schedule();}},4000);
      }
    } finally { loading--; schedule(); }
  }
  // Each level uses 256px images. Start with the overview, then paint finished
  // server PNGs over it. No block data, texture unpacking or model work on the client.
  function detailLevel() {
    const options=state.rendering;
    if(demo || !$('detail').checked || !options || options.max<=1 || zoom<1.5)return 1;
    let level=options.max;
    const budget=Math.min(96,Math.max(16,Math.ceil(w*h/20000)));
    while(level>1) {
      const edge=tileSize*zoom/level;
      if(level<=zoom*Math.min(2,dpr)*1.6 && (Math.ceil(w/edge)+1)*(Math.ceil(h/edge)+1)<=budget)break;
      level/=2;
    }
    return !options.levels && level!==options.max ? 1 : level;
  }

  function terrain() {
    const level=detailLevel();
    let pending=false, any=false;
    visible=new Set();todo=[];
    ctx.setTransform(1,0,0,1,0,0);ctx.clearRect(0,0,canvas.width,canvas.height);
    function layer(q) {
      const span=tileSize/q,size=span*zoom;
      const x0=Math.floor((cx-w/(2*zoom))/span), x1=Math.floor((cx+w/(2*zoom))/span);
      const z0=Math.floor((cz-h/(2*zoom))/span), z1=Math.floor((cz+h/(2*zoom))/span);
      for(let x=x0;x<=x1;x++)for(let z=z0;z<=z1;z++) {
        const key=world+'/'+(q===1?'':q+'/')+x+'/'+z;
        visible.add(key);
        const left=screenX(x*span),top=screenZ(z*span),item=tiles.get(key);
        if(!item || item.stale) {
          if(q===1 || !anim)todo.push({key,q,x,z,dist:(left+size/2-w/2)**2+(top+size/2-h/2)**2});
          if(q===1)pending=true;
          if(!item)continue;
        }
        item.last=performance.now();
        if(!item.done && q===1)pending=true;
        if(!item.img)continue;
        any=true;
        const l=Math.round(left*dpr),t=Math.round(top*dpr);
        ctx.drawImage(item.img,l,t,Math.round((left+size)*dpr)-l,Math.round((top+size)*dpr)-t);
      }
    }
    layer(1);
    if(level>1)layer(level);
    todo.sort((a,b)=>a.q-b.q || a.dist-b.dist);
    const batch=Math.min((demo?3:6)-loading,todo.length);
    for(let i=0;i<batch;i++) {
      const {key,q,x,z}=todo[i];
      const entry={last:performance.now(),img:tiles.get(key)?.img,world,q,x,z};
      tiles.set(key,entry);
      loadTile(key,entry);
    }
    if(tiles.size>192) {
      const spare=[...tiles].filter(([k])=>!visible.has(k)).sort((a,b)=>a[1].last-b[1].last);
      for(const [k] of spare){if(tiles.size<=192)break;forget(k);}
    }
    ctx.setTransform(dpr,0,0,dpr,0,0);
    if ($('grid').checked) {
      const step=zoom*16;
      ctx.beginPath();
      for(let x=screenX(0)%step;x<w;x+=step) {ctx.moveTo(x,0);ctx.lineTo(x,h);}
      for(let z=screenZ(0)%step;z<h;z+=step) {ctx.moveTo(0,z);ctx.lineTo(w,z);}
      ctx.strokeStyle='#10243355';ctx.lineWidth=1;ctx.stroke();
    }
    if ($('border').checked && state.borders?.[world]) drawBorder(state.borders[world]);
    if(!any&&!pending&&online&&!anim) {
      if (!emptySince) { emptySince=Date.now();lastEmptyCheck=setTimeout(schedule,900); }
      if (Date.now()-emptySince>800) message('No mapped terrain here yet. Chunks appear as players explore.');
    } else {
      if (online) message('');
      clearTimeout(lastEmptyCheck);emptySince=0;
    }
  }
  function drawBorder(b) {
    // Keep paths small even when the vanilla border spans nearly 60 million blocks.
    const x0=clamp(screenX(b.minX),-8,w+8), x1=clamp(screenX(b.maxX),-8,w+8);
    const z0=clamp(screenZ(b.minZ),-8,h+8), z1=clamp(screenZ(b.maxZ),-8,h+8);
    if(x0<0 && x1>w && z0<0 && z1>h) return;
    ctx.save();
    ctx.beginPath();ctx.rect(0,0,w,h);ctx.rect(x0,z0,x1-x0,z1-z0);
    ctx.fillStyle='#081b36a0';ctx.fill('evenodd');
    ctx.beginPath();ctx.rect(x0,z0,x1-x0,z1-z0);
    ctx.lineWidth=4;ctx.strokeStyle='#103f5ce6';ctx.stroke();
    ctx.setLineDash([10,6]);ctx.lineWidth=2.5;ctx.strokeStyle='#73efff';ctx.stroke();
    ctx.restore();
  }
  function message(text) {
    $('message').hidden=!text;$('message').textContent=text;
  }
  function draw(now) {
    frame=0;
    if (anim) {
      const f=clamp((now-anim.at)/anim.duration,0,1),t=1-(1-f)**3;
      zoom=anim.startZoom+(anim.toZoom-anim.startZoom)*t;
      if(anim.anchor) {
        cx=anim.x-(anim.anchor[0]-w/2)/zoom;
        cz=anim.z-(anim.anchor[1]-h/2)/zoom;
      } else {
        cx=anim.fromX+(anim.x-anim.fromX)*t;cz=anim.fromZ+(anim.z-anim.fromZ)*t;
      }
      if(f===1) anim=null; else schedule();
    }
    cx=clamp(cx,-30000000,30000000);cz=clamp(cz,-30000000,30000000);
    terrain();setCoords();
    for(const {node,point} of pins.values()) {
      const x=screenX(point.x+.5), z=screenZ(point.z+.5);
      node.hidden=x < -80 || x>w+80 || z < -60 || z>h+60;
      if(!node.hidden) node.style.transform='translate3d('+Math.round(x)+'px,'+Math.round(z)+'px,0) translate(-50%,-17px)';
    }
    const blocks=[1,2,5,10,20,25,50,100,200,500].filter(n=>n*zoom<=120).pop()||1;
    $('scale').firstElementChild.textContent=blocks+(blocks===1?' block':' blocks');
    $('scale').lastElementChild.style.width=blocks*zoom+'px';
    $('out').disabled=zoom<=minZoom+.001; $('in').disabled=zoom>=maxZoom-.001;
  }
  function fly(x,z,s=zoom,duration=280,anchor=null) {
    if (!anchor && Math.hypot(cx-x,cz-z)*zoom>Math.max(w,h)*2) {cx=x;cz=z;}
    anim={at:performance.now(),duration:matchMedia('(prefers-reduced-motion: reduce)').matches?1:duration,
      fromX:cx,fromZ:cz,startZoom:zoom,x,z,toZoom:clamp(s,minZoom,maxZoom),anchor};
    schedule();
  }
  function zoomAt(factor, x=w/2, z=h/2) {
    if(following) {x=w/2;z=h/2;}
    const [a,b]=fromScreen(x,z);
    fly(a,b,(anim?.toZoom??zoom)*factor,170,[x,z]);
  }
  function changeWorld(next,center) {
    if (!Object.hasOwn(worlds,next)) return;
    $('worldList').hidden=true;$('worldButton').setAttribute('aria-expanded','false');
    if(next!==world) {
      views.set(world,[cx,cz,zoom]); world=next; anim=null;
      const ref=center || state.players.find(p=>p.dimension===next) || state.markers.find(m=>m.dimension===next);
      [cx,cz,zoom]=views.get(world) || [ref?.x??0,ref?.z??0,2];
    }
    $('dimension').textContent=worlds[world];
    $('worldButton').firstElementChild.className='cube '+world;
    for (const b of $('worldList').children) b.setAttribute('aria-pressed', b.dataset.world===world);
    syncPins(); rows();schedule();
  }
  function openLocation() {
    const query=new URLSearchParams(location.hash.slice(1)), next=query.get('world');
    if(!Object.hasOwn(worlds,next)||!['x','z','zoom'].every(k=>query.get(k)?.trim())) return false;
    const [x,z,s]=['x','z','zoom'].map(k=>Number(query.get(k)));
    if(![x,z,s].every(Number.isFinite)||Math.abs(x)>30000000||Math.abs(z)>30000000||s<=0) return false;
    follow(null);changeWorld(next);
    anim=pointer=null;cx=x;cz=z;zoom=clamp(s,minZoom,maxZoom);
    schedule();return true;
  }
  window.addEventListener('hashchange',()=>{if(ready)openLocation();});
  let noticeTimer;
  async function copyText(value,label) {
    const notice=$('notice'), input=notice.querySelector('input');
    let copied=false;
    try { await navigator.clipboard.writeText(value);copied=true; } catch {
      // Plain HTTP and some embedded browsers require a selectable fallback.
      input.value=value;notice.hidden=input.hidden=false;input.focus();input.select();
      try { copied=document.execCommand('copy'); } catch {}
    }
    clearTimeout(noticeTimer);
    notice.hidden=false;input.hidden=copied;
    notice.querySelector('span').textContent=copied?label:'Select and copy';
    if(copied) noticeTimer=setTimeout(()=>notice.hidden=true,2200);
  }
  function copyCoords(x,z) {
    const pos='X '+Math.floor(x)+'  Z '+Math.floor(z);
    copyText(pos,'Copied '+pos);
  }
  $('coords').onclick=()=>copyCoords(cx,cz);
  canvas.oncontextmenu=e=>{
    e.preventDefault();copyCoords(...fromScreen(e.clientX,e.clientY));
  };
  $('share').onclick=()=>{
    const hash=new URLSearchParams({world,x:Math.floor(cx),z:Math.floor(cz),zoom:+zoom.toFixed(4)});
    const url=new URL(state.publicUrl || location.href);
    url.search='';url.username=url.password='';url.hash=hash.toString();
    const offline=url.protocol==='file:';
    copyText(offline?url.hash:url.href,offline?'Location fragment copied':'Map link copied');
  };
  function locate(p,track=false) {
    if(!p) return;
    pointer=null;
    follow(track?p.name:null);
    changeWorld(p.dimension,p);
    fly(p.x,p.z,Math.max(zoom,2));
    if(mobile.matches) collapse(true);
  }
  function follow(name) {
    if(name===following) return;
    following=name;
    $('follow').hidden=!name; $('follow').querySelector('span').textContent=name?'Following '+name:'';
    rows();syncPins();
  }
  function face(p) {
    const f=el('span','face'), c=el('canvas');
    c.width=c.height=8;f.append(c);
    const paint=c.getContext('2d');
    const n=[...p.name].reduce((a,k)=>(a*31+k.charCodeAt(0))>>>0,0);
    const palette=[['#5d3623','#ba7650','#f0b583','#56aece'],['#222e40','#ad6651','#db9670','#69ccb0'],
      ['#bd5630','#e6936b','#ffcd96','#419762'],['#8059af','#b88062','#ffcfaa','#7648db'],['#dbc584','#c27b57','#ffc493','#3d82ae']][n%5];
    ['00000000','00000000','02200220','12222221','23322332','22211222','22111122','12222221'].forEach((row,y)=>{
      [...row].forEach((v,x)=>{paint.fillStyle=palette[v];paint.fillRect(x,y,1,1);});
    });
    if(!demo&&/^[a-f0-9]{32,64}$/i.test(p.skin||'')) {
      const base=new Image(),hat=new Image();base.alt=hat.alt='';hat.className='hat';
      const src='https://textures.minecraft.net/texture/'+p.skin;
      base.onload=()=>{if(base.naturalWidth>=64)f.replaceChildren(base,hat);};
      base.src=hat.src=src;
    }
    return f;
  }
  function marker(p) {
    const m=el('span',p.spawn?'mark spawn':'mark');
    m.append(icon(p.spawn?'home':'pin'));return m;
  }
  function playerDetails(row,p) {
    const stats=row.querySelector('.stats');
    const hp=p.health==null?'':(+p.health.toFixed(1))+'/'+(+p.maxHealth.toFixed(1));
    const details=[hp && hp+' HP',p.armor!=null && p.armor+' armor',p.heldItem].filter(Boolean).join(' · ');
    if(stats.dataset.values===details) return;
    stats.dataset.values=details;stats.replaceChildren();stats.hidden=!details;
    row.classList.toggle('detailed',!!details);
    if(hp) stats.append(icon('heart'),el('span','',hp));
    if(p.armor!=null) stats.append(icon('shield'),el('span','',p.armor));
    if(p.heldItem) stats.append(el('span','item',p.heldItem));
    const go=row.querySelector('.go');
    go.title='Center on '+p.name+(details?' · '+details:'');
    go.setAttribute('aria-label',go.title);
  }
  function syncPins() {
    const wanted=new Set();
    for (const isPlayer of [false,true]) {
      if(!$(isPlayer?'showPlayers':'showMarkers').checked) continue;
      for(const p of isPlayer?state.players:state.markers) {
        if(p.dimension!==world)continue;
        const key=isPlayer?'p'+p.name+p.skin:'m'+JSON.stringify(p);
        wanted.add(key);
        if(!pins.has(key)) {
          const b=button($('pins'),'',isPlayer?'Follow '+p.name:p.name,()=>locate(isPlayer?player(p.name):p,isPlayer));
          b.append(isPlayer?face(p):marker(p),el('span','name',p.name));
          pins.set(key,{node:b});
        }
        const entry=pins.get(key);entry.point=p;
        entry.node.classList.toggle('active',isPlayer&&p.name===following);
      }
    }
    for(const [key,entry] of pins) if(!wanted.has(key)) {entry.node.remove();pins.delete(key);}
    schedule();
  }
  function rows() {
    const q=$('filter').value.toLowerCase().trim(), people=tab==='players';
    const filtered=state[tab].filter(p=>p.name.toLowerCase().includes(q));
    const key=JSON.stringify([q,tab,world,following,filtered.map(p=>[p.name,p.dimension,p.skin,p.spawn])]);
    const list=$('rows');
    if(key!==rowsKey) {
      rowsKey=key;const scroll=list.scrollTop;
      list.replaceChildren();
      if(!filtered.length) list.append(el('p','empty',q?'No matches':people?'No visible players':'No markers'));
      filtered.forEach((p,index)=>{
        const row=el('div','row'+(people&&p.name===following?' active':''));
        const get=()=>people?player(p.name):state.markers.filter(m=>m.name.toLowerCase().includes(q))[index];
        const go=button(row,'go','Center on '+p.name,()=>locate(get()));
        const text=el('span');text.append(el('strong','',p.name),el('small'));
        if(people) text.append(el('span','stats'));
        go.append(people?face(p):marker(p),text);
        if(p.dimension!==world) {
          const cube=el('span','cube '+p.dimension); cube.title=worlds[p.dimension];go.append(cube);
        }
        if(people) {
          const tracking=following===p.name;
          const t=button(row,'track',tracking?'Stop following '+p.name:'Follow '+p.name,()=>tracking?follow(null):locate(get(),true));
          t.setAttribute('aria-pressed',tracking);t.append(icon('target'));
        }
        list.append(row);
      });
      list.scrollTop=scroll;
    }
    filtered.forEach((p,i)=>{
      const small=list.children[i].querySelector('small');
      const label='X '+p.x+(people?'   Y '+p.y:'')+'   Z '+p.z;
      if(small.textContent!==label) small.textContent=label;
      if(people) playerDetails(list.children[i],p);
    });
  }
  function collapse(value) {
    $('directory').classList.toggle('collapsed',value);$('contents').hidden=value;
    $('collapse').setAttribute('aria-expanded',!value);
    $('collapse').title=value?'Expand list':'Collapse list';$('collapse').setAttribute('aria-label',$('collapse').title);
  }
  function select(next) {
    collapse(false);tab=next;
    for(const k of ['players','markers']) $(k+'Tab').setAttribute('aria-pressed',next===k);
    $('filter').value='';$('filter').placeholder='Search '+next;$('filter').setAttribute('aria-label','Search '+next);
    rows();
  }
  function conditions(data) {
    const minutes=Math.floor(((data.dayTime+6000)%24000)*1440/24000);
    const time=[Math.floor(minutes/60),minutes%60].map(v=>String(v).padStart(2,'0')).join(':');
    const sky=data.weather==='clear'?(minutes<360||minutes>=1080?'moon':'sun'):data.weather;
    const weather={clear:'Clear',rain:'Rain',thunder:'Thunder'}[data.weather];
    $('clock').textContent=time;$('weather').textContent=weather;
    $('conditions').hidden=false;$('conditions').dataset.sky=sky;
    $('conditions').querySelector('use').setAttribute('href','#'+sky);
    $('conditions').setAttribute('aria-label','Overworld, '+time+', '+weather);
  }
  function update(data) {
    if(!demo && state.branding!==data.branding) {
      $('serverLogo').src='/logo?v='+data.branding;
      $('favicon').href='/favicon?v='+data.branding;
    }
    const renderer=data.rendering;
    // While the pack reloads, keep cached detail until the new pixel style is known.
    if(renderer?.status!=='loading' && detailVersion!==renderer?.version) {
      for(const [key,tile] of tiles)if(tile.q>1)forget(key);
      detailVersion=renderer?.version;
    }
    $('quality').textContent=demo?'Demo':renderer?.max>1?renderer.max+'×':
      ({loading:'Loading',unavailable:'Unavailable',off:'Off'}[renderer?.status]||'Overview');
    state=data; online=true;document.body.classList.add('connected');
    conditions(data);
    const title=data.title || 'LykMap';
    if ($('server').textContent!==title) $('server').textContent=title;
    document.title='LykMap • '+title;
    $('count').textContent=data.players.length;
    $('status').textContent=demo?'Demo map':({live:'Live',paused:'Render paused',throttled:'TPS protection'}[data.status] || 'Starting');
    $('light').title=$('status').textContent;
    if(!ready) {
      const home=spawn() || data.players[0];
      if(home){world=home.dimension;cx=home.x;cz=home.z;}
      if(demo){cx=-40;cz=59;zoom=mobile.matches?10:13;}
      else zoom=mobile.matches?3:4;
      if(!openLocation())changeWorld(world);
      ready=true;
    }
    const changes=data.changes;
    if (revision!==changes.revision) {
      if (revision==null || changes.revision!==revision+1 || !changes.tiles.length || changes.tiles.includes('*')) {
        for (const key of tiles.keys()) forget(key);
      } else for(const key of changes.tiles) {
        const [dim,sx,sz]=key.split('/'),x=Number(sx),z=Number(sz);
        for(const tile of tiles.values()) {
          if(tile.world!==dim)continue;
          // The edge of an adjacent image may depend on this tile's lighting.
          const pad=tile.q===1?0:1;
          if(tile.x>=x*tile.q-pad && tile.x<(x+1)*tile.q+pad &&
             tile.z>=z*tile.q-pad && tile.z<(z+1)*tile.q+pad)tile.stale=true;
        }
      }
      revision=changes.revision;
    }
    if(following) {
      const p=player(following);
      if(!p)follow(null);
      else if(world!==p.dimension || cx!==p.x || cz!==p.z) {
        changeWorld(p.dimension,p);fly(p.x,p.z,anim?.toZoom??zoom,500);
      }
    }
    $('spawn').disabled=!spawn();
    syncPins();rows();schedule();
  }
  function menu(name,control,show) {
    $(name).hidden=!show; $(control).setAttribute('aria-expanded',show);
  }
  for(const [id,label] of Object.entries(worlds)) {
    const b=button($('worldList'),'',label,()=>{follow(null);changeWorld(id);});
    b.dataset.world=id;b.append(el('span','cube '+id),el('span','',label));
  }
  $('worldButton').onclick=()=>menu('worldList','worldButton',$('worldList').hidden);
  $('layerButton').onclick=()=>menu('layersMenu','layerButton',$('layersMenu').hidden);
  document.addEventListener('pointerdown',e=>{
    if(!e.target.closest('#notice'))$('notice').hidden=true;
    if(!e.target.closest('#world'))menu('worldList','worldButton',false);
    if(!e.target.closest('#controls'))menu('layersMenu','layerButton',false);
  });
  $('collapse').onclick=()=>collapse(!$('contents').hidden);
  $('filter').oninput=rows;
  $('playersTab').onclick=()=>select('players');$('markersTab').onclick=()=>select('markers');
  $('showPlayers').onchange=$('showMarkers').onchange=syncPins;$('grid').onchange=$('border').onchange=schedule;
  try { $('detail').checked=localStorage.getItem('lykmap-detail')!=='off'; } catch {}
  $('detail').onchange=()=>{
    try {localStorage.setItem('lykmap-detail',$('detail').checked?'on':'off');} catch {}
    schedule();
  };
  $('in').onclick=()=>zoomAt(2);$('out').onclick=()=>zoomAt(.5);
  $('spawn').onclick=()=>locate(spawn());
  $('unfollow').onclick=()=>follow(null);
  $('fullscreen').hidden=!document.fullscreenEnabled;
  $('fullscreen').onclick=()=>document.fullscreenElement?document.exitFullscreen():document.documentElement.requestFullscreen();
  canvas.onwheel=e=>{e.preventDefault();zoomAt(Math.exp(-clamp(e.deltaY*(e.deltaMode?16:1),-300,300)*.0025),e.clientX,e.clientY);};
  canvas.ondblclick=e=>zoomAt(2,e.clientX,e.clientY);
  canvas.onpointerdown=e=>{
    if(e.button!==0)return;
    canvas.setPointerCapture(e.pointerId);pointers.set(e.pointerId,[e.clientX,e.clientY]);anim=null;
  };
  function gesture() {
    const [a,b]=pointers.values();
    return !b?[...a,1]:[(a[0]+b[0])/2,(a[1]+b[1])/2,Math.max(1,Math.hypot(a[0]-b[0],a[1]-b[1]))];
  }
  canvas.onpointermove=e=>{
    pointer=e.pointerType==='mouse'?[e.clientX,e.clientY]:null;
    if(!pointers.has(e.pointerId)){ setCoords();return; }
    follow(null);anim=null;
    const [x,y,dist]=gesture(), [a,b]=fromScreen(x,y);
    pointers.set(e.pointerId,[e.clientX,e.clientY]);
    const [xx,yy,d]=gesture();
    zoom=clamp(zoom*d/dist,minZoom,maxZoom);cx=a-(xx-w/2)/zoom;cz=b-(yy-h/2)/zoom;
    schedule();
  };
  canvas.onpointerleave=()=>{pointer=null;setCoords();};
  canvas.onlostpointercapture=canvas.onpointerup=canvas.onpointercancel=e=>pointers.delete(e.pointerId);
  document.onkeydown=e=>{
    if(e.key==='Escape'){$('notice').hidden=true;follow(null);menu('worldList','worldButton',false);menu('layersMenu','layerButton',false);return;}
    if(e.target.tagName==='INPUT'||e.ctrlKey||e.metaKey||e.altKey)return;
    if(['+','='].includes(e.key))zoomAt(2);else if(e.key==='-')zoomAt(.5);
    const delta={ArrowLeft:[-1,0],ArrowRight:[1,0],ArrowDown:[0,1],ArrowUp:[0,-1]}[e.key];
    if(delta){e.preventDefault();follow(null);fly(cx+delta[0]*128/zoom,cz+delta[1]*128/zoom,zoom,140);}
  };
  window.addEventListener('resize',resize);
  mobile.addEventListener('change',()=>collapse(mobile.matches));
  collapse(mobile.matches);resize();
  if(demo) demo.start(update);
  else {
    const events=new EventSource('/events');
    events.onmessage=e=>update(JSON.parse(e.data));
    events.onerror=()=>{
      revision=null;online=false;document.body.classList.remove('connected');$('status').textContent='Reconnecting';
      message('Connection lost. Reconnecting to LykMap…');
    };
  }
})();

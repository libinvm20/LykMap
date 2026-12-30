'use strict';
// Verified server default or a local browser override. Selected files never leave this browser.
const LykPack=(()=>{
  const MB=1024*1024,N=256*256,decoder=new TextDecoder();
  const palettes=new WeakMap();
  let active=null;
  const crcTable=Uint32Array.from({length:256},(_,i)=>{
    for(let j=0;j<8;j++)i=(i>>>1)^((i&1)?0xedb88320:0);
    return i;
  });
  function crc32(bytes){
    let crc=-1;
    for(const b of bytes)crc=(crc>>>8)^crcTable[(crc^b)&255];
    return (~crc)>>>0;
  }

  async function inflate(input,format,max){
    const reader=new Blob([input]).stream().pipeThrough(new DecompressionStream(format)).getReader();
    const out=new Uint8Array(max);
    let pos=0;
    try {
      while(true){
        const {value,done}=await reader.read();
        if(done)return out.subarray(0,pos);
        if(pos+value.length>max)throw Error('Too much data');
        out.set(value,pos);pos+=value.length;
      }
    } finally {await reader.cancel().catch(()=>{});}
  }

  // Index just the resources used for block faces. Read and verify individual entries on demand.
  function archive(buffer){
    const bytes=new Uint8Array(buffer),view=new DataView(buffer);
    const u16=i=>view.getUint16(i,true),u32=i=>view.getUint32(i,true);
    const files=new Map(),png=[];
    let end=bytes.length-22;
    while(end>=0 && end>=bytes.length-65557){
      if(u32(end)===0x06054b50 && end+22+u16(end+20)===bytes.length)break;
      end--;
    }
    if(end<0 || end<bytes.length-65557 || u32(end+4)!==0)throw Error('Invalid ZIP');
    const count=u16(end+10),directory=u32(end+16);
    if(count>40000 || count!==u16(end+8) || directory+u32(end+12)!==end)throw Error('Unsupported ZIP');
    let p=directory,total=0;
    for(let i=0;i<count;i++){
      if(p+46>end || u32(p)!==0x02014b50)throw Error('Invalid directory');
      const len=u16(p+28),next=p+46+len+u16(p+30)+u16(p+32);
      if(next>end)throw Error('Truncated entry');
      const path=len<=512 ? decoder.decode(bytes.subarray(p+46,p+46+len)) : '';
      const key=path.match(/^(?:[^/\\]+\/)?(assets\/[a-z0-9_.-]+\/(?:textures\/block\/[a-z0-9_./-]+\.png|(?:blockstates|models\/block)\/[a-z0-9_./-]+\.json))$/)?.[1];
      if(key && !key.includes('..')){
        const method=u16(p+10),size=u32(p+24),packed=u32(p+20),offset=u32(p+42),crc=u32(p+16);
        const image=key.endsWith('.png');
        total+=size;
        if(files.has(key) || total>96*MB || size>(image?2*MB:128*1024) || u16(p+8)&1 ||
           ![0,8].includes(method) || offset+30>directory || u32(offset)!==0x04034b50 ||
           u16(offset+8)!==method || (method===0 && size!==packed))throw Error('Unsupported entry');
        const start=offset+30+u16(offset+26)+u16(offset+28);
        if(start+packed>directory)throw Error('Invalid offset');
        files.set(key,{start,packed,size,method,crc});
        if(image)png.push(key);
      }
      p=next;
    }
    if(!png.length || p!==end)throw Error('Missing block textures');
    async function read(key){
      const {start,packed,size,method,crc}=files.get(key);
      const input=bytes.subarray(start,start+packed);
      const result=method===0?input:await inflate(input,'deflate-raw',size);
      if(result.length!==size || crc32(result)!==crc)throw Error('Corrupt resource');
      return result;
    }
    return {files,png,read};
  }

  function resource(type,id){
    if(typeof id!=='string'||id.length>256)return '';
    const [ns,path]=id.includes(':')?id.split(':'):['minecraft',id];
    return 'assets/'+ns+'/'+type+'/'+path+(type==='textures'?'.png':'.json');
  }
  // Bound concurrent decoders even when several tiles come into view at once.
  function limiter(){
    const waiting=[];
    let free=6;
    return async job=>{
      if(free)free--;else await new Promise(resolve=>waiting.push(resolve));
      try {return await job();}
      finally {if(waiting.length)waiting.shift()();else free++;}
    };
  }
  async function decodePNG(data){
    const view=new DataView(data.buffer,data.byteOffset,data.length);
    const w=view.getUint32(16),h=view.getUint32(20);
    if(view.getUint32(0)!==0x89504e47 || view.getUint32(4)!==0x0d0a1a0a || view.getUint32(12)!==0x49484452 ||
       !w || w>512 || h<w || h>8192 || w*h>2*MB)throw Error('Unsupported PNG');
    const bitmap=await createImageBitmap(new Blob([data],{type:'image/png'}));
    const size=Math.min(w,64),canvas=document.createElement('canvas');
    canvas.width=canvas.height=size;
    try {
      // Vertical animation strips use their first square frame.
      const c=canvas.getContext('2d',{willReadFrequently:true});
      c.drawImage(bitmap,0,0,w,w,0,0,size,size);
      const pixels=c.getImageData(0,0,size,size).data;
      return {width:w,size,pixels};
    } finally {bitmap.close();canvas.width=0;}
  }
  const turn=degrees=>Number.isInteger(degrees/90)?((degrees/90)%4+4)%4:0;

  function makePack(zip){
    const run=limiter(),assets=new Map(),states=new Map(),scaled=new Map();
    let decoded=0,scaledBytes=0,maxSize=16;
    function load(key){
      if(!zip.files.has(key))return null;
      if(!assets.has(key))assets.set(key,run(async()=>{
        const data=await zip.read(key);
        if(key.endsWith('.json'))return JSON.parse(decoder.decode(data));
        const image=await decodePNG(data);
        if(decoded+image.pixels.byteLength>24*MB)return null;
        decoded+=image.pixels.byteLength;
        maxSize=Math.max(maxSize,image.size);
        return image;
      }).catch(()=>null));
      return assets.get(key);
    }
    async function model(id){
      const textures=Object.create(null);
      let elements;
      // Child texture variables override parent declarations, even on inherited faces.
      for(let n=0;id && n<12;n++){
        const item=await load(resource('models',id));
        if(!item)break;
        if(!elements && Array.isArray(item.elements))elements=item.elements;
        for(const [key,val] of Object.entries(item.textures||{}))if(!(key in textures))textures[key]=val;
        id=item.parent;
      }
      return {textures,elements};
    }
    async function face(variant,id,props){
      const {textures,elements}=await model(variant.model);
      const pitch=turn(variant.x||0),side=['up','north','down','south'][pitch];
      let best,score=-Infinity;
      for(const part of elements||[]){
        const face=part.faces?.[side];
        if(!face)continue;
        const a=part.from,b=part.to;
        const height=[b[1],16-a[2],16-a[1],b[2]][pitch];
        const dim=pitch%2?1:2;
        const rank=height*512+(b[0]-a[0])*(b[dim]-a[dim]);
        if(rank>score){score=rank;best=face;}
      }
      let ref=best?.texture||textures.up||textures.top||textures.end||textures.all||
              textures.cross||textures.crop||textures.particle||textures.side;
      for(let n=0;n<12 && typeof ref==='string' && ref.startsWith('#');n++)ref=textures[ref.slice(1)];
      const water=id==='minecraft:water'||id==='minecraft:bubble_column';
      const liquid=water||id==='minecraft:lava',horizontal=['x','z'].includes(props.axis);
      const base=id.replace(':',':block/');
      const fallback=liquid?[water?'block/water_still':'block/lava_still']:horizontal?[base]:[base+'_top',base];
      const key=[ref,...fallback].map(r=>resource('textures',r)).find(k=>zip.files.has(k));
      const image=await load(key);
      if(!image)return null;
      // Some newer trees use colored artwork even though the shared model has a tint index.
      const painted=/\/(?:cherry|pale_oak|red_poplar|orange_poplar|yellow_poplar|azalea|flowering_azalea)_leaves\.png$/.test(key);
      const maskedPlant=!best && elements?.some(e=>e.faces?.north?.tintindex>=0);
      const tint=!painted && (water||best?.tintindex>=0||maskedPlant||
          /(?:grass_block_top|_leaves|short_grass)\.png$/.test(key));
      const yaw=variant.uvlock?0:turn(variant.y??(props.axis==='x'?90:0));
      const rotation=(turn(best?.rotation||0)+yaw+(pitch===1?2:0))%4;
      const weight=Number.isSafeInteger(variant.weight)&&variant.weight>0?Math.min(variant.weight,65535):1;
      return {image,key,tint,rotation,weight,pixels:image.pixels};
    }
    async function resolve(state){
      const [id,...pairs]=state.split(','),props=Object.fromEntries(pairs.map(pair=>pair.split('=')));
      const block=await load(resource('blockstates',id));
      const variants=Object.entries(block?.variants||{});
      let choice=variants.find(([key])=>!key||key.split(',').every(pair=>pairs.includes(pair)))?.[1];
      // Multipart blocks such as fences have a central part plus optional connections.
      if(!choice && Array.isArray(block?.multipart))
        choice=block.multipart.find(part=>!part.when||Object.entries(part.when).every(([k,v])=>
          String(v).split('|').includes(props[k])))?.apply;
      const specs=Array.isArray(choice)?choice.slice(0,16):[choice||{model:id.replace(':',':block/')}];
      const faces=(await Promise.all(specs.map(v=>face(v,id,props)))).filter(Boolean);
      if(!faces.length)return null;
      return {faces,total:faces.reduce((n,f)=>n+f.weight,0)};
    }
    function lookup(state){
      if(!states.has(state)){
        if(states.size>=8192)states.delete(states.keys().next().value);
        states.set(state,resolve(state).catch(()=>null));
      }
      return states.get(state);
    }
    function sample(options,seed,q){
      let n=seed%options.total;
      const face=options.faces.find(f=>(n-=f.weight)<0);
      const {image,rotation,tint}=face;
      if(!rotation && q===image.size)return face;
      const key=face.key+':'+rotation+':'+q+':'+tint;
      if(scaled.has(key))return scaled.get(key);
      const pixels=new Uint8ClampedArray(q*q*4),s=image.size;
      // Box filter small views in premultiplied alpha. Keep hard pixel edges at close zoom.
      for(let v=0;v<q;v++)for(let u=0;u<q;u++){
        let x=u,y=v;
        for(let t=0;t<rotation;t++)[x,y]=[y,q-1-x];
        const i=4*(v*q+u);
        let r=0,g=0,b=0,a=0,count=0;
        const x1=Math.max(Math.floor(x*s/q)+1,Math.floor((x+1)*s/q));
        const y1=Math.max(Math.floor(y*s/q)+1,Math.floor((y+1)*s/q));
        for(let j=Math.floor(y*s/q);j<y1;j++)for(let k=Math.floor(x*s/q);k<x1;k++){
          const at=4*(j*s+k),alpha=image.pixels[at+3];
          r+=image.pixels[at]*alpha;g+=image.pixels[at+1]*alpha;b+=image.pixels[at+2]*alpha;
          a+=alpha;count++;
        }
        if(a){pixels[i]=r/a;pixels[i+1]=g/a;pixels[i+2]=b/a;pixels[i+3]=a/count;}
      }
      const entry={pixels,tint};
      scaled.set(key,entry);scaledBytes+=pixels.byteLength;
      while(scaledBytes>8*MB){
        const oldest=scaled.keys().next().value;
        scaledBytes-=scaled.get(oldest).pixels.byteLength;scaled.delete(oldest);
      }
      return entry;
    }
    return {lookup,sample,load,get resolution(){return maxSize;}};
  }

  async function attach(img,blob,start){
    if(blob.size<start+13)return;
    const head=new DataView(await blob.slice(start,start+9).arrayBuffer());
    const size=head.getUint32(0);
    if(head.getUint32(4)!==0x6c794253 || head.getUint8(8)!==1 || size<2 ||
       size>400000 || start+size+12>blob.size)return;
    palettes.set(img,blob.slice(start+9,start+8+size));
  }

  // Estimate broad material groups only where no block IDs exist yet. Exact IDs always win.
  const estimates=['grass_block,snowy=false','oak_leaves','water','sand','dirt','oak_planks',
    'stone','cobblestone','bricks','oak_log,axis=y','snow_block','lava','wheat,age=7',
    'farmland,moisture=7','netherrack','ice','white_wool','terracotta','iron_block','poppy'];

  // Only decompress block IDs for visible detail tiles while a pack is in use.
  async function prepare(img,s,done){
    const pack=active;
    if(!pack)return;
    try{
      let ids,names;
      if(img.blockPalette)names=img.blockPalette;
      else {
        const blob=palettes.get(img);
        if(!blob)return;
        const raw=await inflate(await blob.arrayBuffer(),'deflate',400000);
        if(raw.length<=2*N)return;
        names=decoder.decode(raw.subarray(2*N)).split('\n');
        if(names.length>2047 || names.some(k=>k.length>128))return;
        ids=raw.slice(0,2*N);
      }
      const faces=[null];
      for(let i=0;i<names.length;i+=32){
        if(active!==pack)return;
        faces.push(...await Promise.all(names.slice(i,i+32).map(pack.lookup)));
      }
      if(active!==pack)return;
      s.ids=ids;s.faces=faces;done();
    } catch {} // A missing or damaged optional palette leaves the base renderer in place.
  }
  function face(s,i,kind,seed,q){
    if(!active)return null;
    const index=s.ids?(s.ids[i]|s.ids[i+N]<<8):s.faces?kind:0;
    const options=index?s.faces[index]:active.estimates[kind-1];
    return options?active.sample(options,seed,q):null;
  }

  // Persist the original unmodified Blob only if requested. File URLs and private tabs may refuse storage.
  function storage(action,file){
    return new Promise((resolve,reject)=>{
      const opening=indexedDB.open('lykmap-packs',1);
      opening.onupgradeneeded=()=>opening.result.createObjectStore('packs');
      opening.onerror=opening.onblocked=()=>reject(Error('Storage unavailable'));
      opening.onsuccess=()=>{
        const db=opening.result;
        try{
          const tx=db.transaction('packs',action==='get'?'readonly':'readwrite');
          const store=tx.objectStore('packs');
          const req=action==='put'?store.put(file,'selected'):store[action]('selected');
          tx.oncomplete=()=>resolve(req.result);
          tx.onabort=tx.onerror=()=>reject(tx.error);
        }catch(err){reject(err);}
        finally{db.close();}
      };
    });
  }

  function init(refresh){
    const el=id=>document.getElementById(id);
    const status=el('packStatus'),input=el('packInput'),remove=el('packRemove');
    const remember=el('packRemember'),choose=el('packChoose'),badge=el('packBadge');
    let selected=null,automatic=false,generation=0;
    const retry=el('packRetry');
    function busy(flag){
      input.disabled=choose.disabled=remember.disabled=remove.disabled=flag;
    }
    function display(message=''){
      remove.hidden=!selected;
      retry.hidden=!!active||!!window.lykPreview;
      el('packName').textContent=automatic?'Server default · 26.4.1':selected?.name||'';
      el('packName').hidden=!active;
      badge.textContent=automatic?'Auto':active?'On':'Off';
      badge.classList.toggle('on',!!active);
      status.textContent=message||(active?active.label:'Built-in terrain textures');
    }
    async function save(){
      busy(true);
      try {
        if(selected&&remember.checked)await storage('put',selected);
        else await storage('delete');
        display();
      } catch {
        remember.checked=false;
        display(active?'Active for this visit. Browser storage unavailable.':'Reset for this visit. Could not clear browser storage.');
      } finally {busy(false);}
    }
    async function apply(file,restore=false,server=false){
      const id=++generation;
      busy(true);
      display('Reading block textures…');
      try{
        if(!window.DecompressionStream||!window.createImageBitmap)throw Error('browser');
        if(file.size>64*MB)throw Error('size');
        const zip=archive(await file.arrayBuffer());
        const pack=makePack(zip);
        const probe=await pack.load(zip.files.has('assets/minecraft/textures/block/stone.png')?
          'assets/minecraft/textures/block/stone.png':zip.png[0]);
        if(!probe)throw Error('Invalid PNG');
        pack.label=zip.png.length.toLocaleString('en-US')+' block texture'+(zip.png.length===1?'':'s');
        if(zip.files.has('assets/minecraft/textures/block/stone.png'))pack.label+=' · '+probe.width+'×'+probe.width+' stone';
        pack.estimates=await Promise.all(estimates.map(name=>pack.lookup('minecraft:'+name)));
        if(id!==generation)return;
        active=pack;automatic=server;selected=server?null:file;
        display();
        refresh(!restore);
        if(!restore)await save();
      }catch(err){
        display(err.message==='size'?'Choose a ZIP under 64 MB.':err.message==='browser'?
          'This browser lacks ZIP or image decoding.':'Could not read this pack. Choose a Java resource ZIP with block PNGs.');
        if(restore&&!server)await storage('delete').catch(()=>{});
      }finally{busy(false);input.value='';}
    }
    async function serverDefault(){
      if(window.lykPreview||selected)return;
      const id=++generation;
      display('Loading server textures…');
      retry.hidden=true;
      try{
        const response=await fetch('/textures/26.4.1.zip',{signal:AbortSignal.timeout(20000)});
        if(id!==generation)return;
        if(response.status===202){
          display('Preparing server textures…');
          retry.hidden=true;
          setTimeout(()=>{if(id===generation)serverDefault();},2500);
          return;
        }
        if(response.status===204){display('Server pack disabled. Choose a local ZIP.');return;}
        if(!response.ok)throw Error();
        const file=await response.blob();
        if(id===generation)await apply(file,true,true);
      }catch{
        if(id===generation)display('Server pack unavailable. Retry or choose a local ZIP.');
      }
    }
    retry.onclick=serverDefault;
    choose.onclick=()=>input.click();
    input.onchange=()=>{if(input.files.length)apply(input.files[0]);};
    remember.onchange=()=>{if(selected)save();};
    remove.onclick=async()=>{
      generation++;selected=active=null;automatic=false;display();refresh(false);
      await save();serverDefault();
    };
    display();
    busy(true);
    storage('get').catch(()=>{remember.checked=false;}).then(async file=>{
      if(file)await apply(file,true);
      busy(false);
      if(!active)serverDefault();
    });
  }

  return {init,attach,prepare,face,get resolution(){return active?.resolution||16;}};
})();

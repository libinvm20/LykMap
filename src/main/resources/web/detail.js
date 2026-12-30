'use strict';
// Original top-down pixel patterns. All positions are in world blocks, never screen pixels.
const LykDetail=(()=>{
  const N=256*256, SIDE=32, LIMIT=28*1024*1024;
  const sources=new Map(), pages=new Map(), textures=new Map();
  const packs=new WeakMap();
  let serial=0, memory=0;
  const clamp=(x,a,b)=>Math.max(a,Math.min(b,x));
  const hash=(x,z,seed=0)=>{
    let n=Math.imul(x,0x632be59b)^Math.imul(z,0x85157af5)^Math.imul(seed,0x9e3779b1);
    n=Math.imul(n^(n>>>16),0x7feb352d);
    n=Math.imul(n^(n>>>15),0x846ca68b);
    return (n^(n>>>16))>>>0;
  };

  // The private chunk follows IHDR. Older tiles and PNGs optimized by proxies still work.
  async function attach(img,blob) {
    if(!window.DecompressionStream || blob.size<46)return;
    const head=new DataView(await blob.slice(33,42).arrayBuffer());
    const size=head.getUint32(0);
    if(head.getUint32(4)===0x6c794d44 && head.getUint8(8)===1 && size>1 && size<=3*N+1024 && size+45<=blob.size){
      packs.set(img,new Uint8Array(await blob.slice(42,41+size).arrayBuffer()));
      await LykPack.attach(img,blob,45+size);
    }
  }
  async function unpack(bytes) {
    const reader=new Blob([bytes]).stream().pipeThrough(new DecompressionStream('deflate')).getReader();
    const planes=new Uint8Array(3*N);
    let pos=0;
    try {
      while(true) {
        const {value,done}=await reader.read();
        if(done)break;
        if(pos+value.length>planes.length) return null;
        planes.set(value,pos);pos+=value.length;
      }
      return pos===planes.length?planes:null;
    } finally {await reader.cancel().catch(()=>{});}
  }
  function source(img,schedule) {
    if(!img)return null;
    let s=sources.get(img);
    if(s) {sources.delete(img);sources.set(img,s);return s;}
    const tmp=document.createElement('canvas');tmp.width=tmp.height=256;
    const c=tmp.getContext('2d',{willReadFrequently:true});
    c.drawImage(img,0,0);
    s={id:++serial,pixels:c.getImageData(0,0,256,256).data,data:img.surface||null};
    tmp.width=0;
    const bytes=packs.get(img);
    if(bytes) {
      s.loading=true;
      unpack(bytes).catch(()=>null).then(data=>{
        s.data=data;s.loading=false;s.id=++serial;schedule();
      });
    }
    sources.set(img,s);
    LykPack.prepare(img,s,()=>{
      if(sources.get(img)===s){s.id=++serial;schedule();}
    });
    if(sources.size>24)sources.delete(sources.keys().next().value);
    return s;
  }
  function clear() {
    sources.clear();
    for(const canvas of pages.values())canvas.width=0;
    pages.clear();memory=0;
  }

  // Material numbers match Terrain.material. Values are deviations from the biome tint.
  function pattern(kind,variant) {
    const p=new Int16Array(256);
    const rand=(a,b,k=0)=>hash(a,b,variant+kind*23+k*211)/4294967296;
    const dot=(x,y,v)=>{if(x>=0&&x<16&&y>=0&&y<16)p[y*16+x]=v;};
    for(let y=0;y<16;y++)for(let x=0;x<16;x++){
      const i=y*16+x, n=rand(x,y)-.5, f=rand(x>>1,y>>1,1)-.5, g=rand(x>>2,y>>2,2)-.5;
      let v=n*22+f*11;
      switch(kind) {
        case 1: v=36*n+17*f+15*g;break;                         // grass
        case 2: v=55*n+64*f+40*g-(n<-.38?38:0);break;           // crown
        case 3: v=n*6+f*6+g*7+14*(rand(x>>2,y,3)-.5);break;     // water
        case 4: v=18*n+f*10+(n<-.45?-15:0);break;               // sand
        case 5: v=35*n+f*24+g*18;break;                        // path
        case 6: {                                               // timber
          const row=y>>2, joint=[0,10,4,13][row];
          v=20*n+26*(rand(x>>2,y,4)-.5)+19*(rand(0,row,7)-.5);
          if(y%4===3||x===joint)v-=61;
          else if(y%4===0)v+=21;
          if(y%4===1&&(x===joint+1||x===joint-1))v-=38;
          break;
        }
        case 7: v=25*n+23*f+24*g;break;                        // cut stone
        case 8: {                                              // rounded cobbles
          let a=500,b=500,t=0;
          for(let j=-1;j<=1;j++)for(let k=-1;k<=1;k++){
            const h=(x>>2)+j,l=(y>>2)+k;
            const dx=x-4*h-3*rand(h&3,l&3,8),dy=y-4*l-3*rand(h&3,l&3,7);
            const d=dx*dx+dy*dy;
            if(d<a){b=a;a=d;t=(rand(h&3,l&3,5)-.5)*63-(dx+dy)*9;}
            else b=Math.min(b,d);
          }
          v=b-a<3?-66+16*n:t+n*25;break;
        }
        case 9: {                                              // masonry
          const j=x+((y>>2)%2)*4;
          v=24*n+26*(rand(j>>3,y>>2,6)-.5)+(y%4===3||j%8===7?-62:y%4===0?21:0);
          break;
        }
        case 10: {                                             // log end
          const r=Math.max(Math.abs(7.5-x),Math.abs(7.5-y));
          v=r>6?-84+43*n:(r%2<1?12:46)+f*15+n*10;break;
        }
        case 11: v=n*12+f*8+g*7;break;
        case 12: v=54*n+f*44+g*57+((x+y+variant)%9===0?18:0);break;
        case 13: v=f*50+n*50+(x%4===3?-76:12);break;
        case 14: v=43*n+(x%4===2?-54:12);break;
        case 15: v=69*n+56*f+39*g;break;
        case 16: v=(x===0||y===0?54:x===15||y===15?-34:0)+(x+y===7||x+y===10||x+y===23?50:0);break;
        case 17: v=29*n+18*f+((x^y)&1?5:-5);break;
        case 18: v=9*n+5*f;break;
        case 19: v=(x===0||y===0?25:x===15||y===15?-70:0)+12*n+(14-x-y)*1.2;break;
        case 20: v=32*n+22*f;break;
      }
      p[i]=v;
    }
    const count=({1:7,2:18,3:3,4:3,5:5,7:4,12:6,13:10,15:9})[kind]||0;
    for(let i=0;i<count;i++) {
      const x=hash(i,variant,kind)%15,y=hash(i,variant,kind+20)%15+1;
      if(kind===1) {dot(x,y,-28);dot(x+1,y-1,31);if(i%2)dot(x,y-1,14);}
      else if(kind===2) {
        dot(x,y,-48);dot(x+1,y,-18);dot(x,y-1,43);dot(x+1,y-1,23);
        if(i%3===0){dot(x-1,y,-26);dot(x+1,y-2,36);}
      } else if(kind===3) {
        if(hash(i,variant)%3===0)continue;
        for(let j=0;j<2+variant%3;j++)dot(x+j,y,j===1?29:17);
        dot(x+1,y+1,-9);
      } else if(kind===13) {dot(x,y,-38);dot(x,y-1,54);dot(x+1,y-2,32);}
      else {dot(x,y,kind===12?58:-30);dot(x+1,y,kind===12?42:-17);dot(x,y-1,19);}
    }
    return p;
  }
  function texture(kind,variant,q) {
    const id=q*1024+kind*16+variant;
    if(textures.has(id))return textures.get(id);
    let raw;
    if(q===16)raw=pattern(kind,variant);
    else {
      const high=texture(kind,variant,q*2);
      raw=new Int16Array(q*q);
      for(let y=0;y<q;y++)for(let x=0;x<q;x++){
        const i=y*q*4+x*2;
        raw[y*q+x]=(high[i]+high[i+1]+high[i+q*2]+high[i+q*2+1])*.32;
      }
    }
    textures.set(id,raw);return raw;
  }
  // Conservative color fallback for v0.2 PNGs, with no invented height information.
  function legacy(r,g,b) {
    if(b>r*1.45&&b>g*1.1)return 3;
    if(g>r*1.06&&g>b*1.14)return g<144?2:1;
    if(r>g*1.9&&r>180&&b<70)return 12;
    if(r>b*1.45&&g>b*1.22)return r>200?4:r<120?14:5;
    return r>220&&b>217?11:7;
  }

  const PAD=4, STRIDE=SIDE+2*PAD;
  const kinds=new Uint8Array(STRIDE*STRIDE), heights=new Int16Array(STRIDE*STRIDE);
  function paint(x0,z0,neighbors,q) {
    const out=document.createElement('canvas'), width=SIDE*q;
    out.width=out.height=width;
    const ctx=out.getContext('2d'),image=ctx.createImageData(width,width), pixels=image.data;
    // Halo samples cross chunk and tile edges. Transparent columns never cast shadows.
    for(let z=-PAD;z<SIDE+PAD;z++)for(let x=-PAD;x<SIDE+PAD;x++) {
      const u=(x0&255)+x,v=(z0&255)+z,i=(z+PAD)*STRIDE+x+PAD;
      const s=neighbors[4+(u>>8)+3*(v>>8)],idx=(v&255)*256+(u&255),k=idx*4;
      kinds[i]=0;heights[i]=-32768;
      if(!s||!s.pixels[k+3])continue;
      if(s.data?.[idx]){
        kinds[i]=s.data[idx];
        heights[i]=(s.data[N+idx]|s.data[2*N+idx]<<8)<<16>>16;
      } else kinds[i]=legacy(s.pixels[k],s.pixels[k+1],s.pixels[k+2]);
    }
    const src=neighbors[4].pixels;
    for(let z=0;z<SIDE;z++)for(let x=0;x<SIDE;x++){
      const i=(z+PAD)*STRIDE+x+PAD,kind=kinds[i];
      if(!kind)continue;
      const k=4*(((z0+z)&255)*256+((x0+x)&255));
      const seed=hash(x0+x,z0+z),face=LykPack.face(neighbors[4],k/4,kind,seed,q);
      const size=Math.min(q,16),pat=face?null:texture(kind,seed%12,size);
      const north=kinds[i-STRIDE],south=kinds[i+STRIDE],west=kinds[i-1],east=kinds[i+1];
      const h=heights[i];
      const foliage=kind===2, water=kind===3, bank=kind===4||kind===5;
      let ambient=0,shadow=0;
      let top=0,left=0,right=0,bottom=0;
      if(h!==-32768) {
        // Short northwest light ray, softened at the edge of the cast shadow.
        for(let step=1;step<=PAD;step++){
          const offset=i-step*STRIDE-Math.round(step*.7);
          const rise=heights[offset]-h;
          if(rise>=step)shadow=Math.max(shadow,(.31-step*.039)*(kinds[offset]===2 ? .84 : 1));
        }
        const slope=j=>heights[j]===-32768?0:clamp(h-heights[j],-2,2);
        const dn=slope(i-STRIDE),dw=slope(i-1),ds=slope(i+STRIDE),de=slope(i+1);
        top=dn*24;left=dw*19;bottom=-Math.abs(ds)*15;right=-Math.abs(de)*11;
        ambient=.023*(Math.min(0,dn)+Math.min(0,dw)+Math.min(0,ds)+Math.min(0,de));
      }
      if(foliage||bank||kind===6||kind===8||kind===9){
        if(north&&north!==kind)top+=26;
        if(west&&west!==kind)left+=20;
        if(south&&south!==kind)bottom-=33;
        if(east&&east!==kind)right-=27;
      }
      if(water){
        if(north&&north!==3)top=61;
        if(west&&west!==3)left=49;
        if(south&&south!==3)bottom=51;
        if(east&&east!==3)right=47;
      }
      const variety=((seed>>>16)/65535-.5)*(foliage ? .125 : water ? .016 : kind===1 ? .07 : .044);
      const light=1+ambient-shadow+variety;
      let r=src[k],g=src[k+1],b=src[k+2];
      if(water){r*=.71;g=g*1.07+15;b=b*.93+1;}
      else if(foliage){r*=.88;g*=.94;b=b*.96+6;}
      else if(kind===1){g*=1.02;b*=.9;}
      else if(kind===6){r=r*1.04+6;g*=.98;b*=.87;}
      // Very saturated biome overrides can clip the highlights on individual leaves.
      if((kind===1||foliage) && g-r>96) {
        const excess=g-r-96;
        r+=excess*.47;g-=excess*.22;b+=excess*.12;
      }
      const edge=q>>2;
      // Apply biome colors only to tint masks. Opaque, untinted faces keep their pack colors.
      const divisor=water?176:foliage?166:174;
      const tr=face?.tint?r/divisor:1,tg=face?.tint?g/divisor:1,tb=face?.tint?b/divisor:1;
      for(let v=0;v<q;v++) {
        let dest=4*((z*q+v)*width+x*q);
        const row=v<edge?top*(1-v/edge):v>=q-edge?bottom*(1-(q-1-v)/edge):0;
        for(let u=0;u<q;u++,dest+=4){
          const rim=row+(u<edge?left*(1-u/edge):u>=q-edge?right*(1-(q-1-u)/edge):0);
          if(face){
            const raw=face.pixels,at=(v*q+u)*4,alpha=raw[at+3]/255;
            const lit=(1+ambient-shadow+(face.tint?variety:0))*(1+rim*.004);
            const behind=(1-alpha)*(foliage ? .50 : 1);
            pixels[dest]=(raw[at]*tr*alpha+r*behind)*lit;
            pixels[dest+1]=(raw[at+1]*tg*alpha+g*behind)*lit;
            pixels[dest+2]=(raw[at+2]*tb*alpha+b*behind)*lit;
            pixels[dest+3]=255;
            continue;
          }
          const val=pat[Math.floor(v*size/q)*size+Math.floor(u*size/q)];
          const change=light*(val+rim)*.004;
          const tint=light+change;
          const gleam=water?Math.max(0,val*.92+rim*.98):Math.max(0,change)*15;
          pixels[dest]=r*tint+gleam;
          pixels[dest+1]=g*tint+gleam*.76;
          pixels[dest+2]=b*tint+shadow*18+gleam*.44;
          pixels[dest+3]=255;
        }
      }
    }
    ctx.putImageData(image,0,0);
    return out;
  }

  function draw(ctx,tiles,world,cx,cz,zoom,w,h,dpr,schedule) {
    const x0=Math.floor((cx-w/(zoom*2))/SIDE),x1=Math.floor((cx+w/(zoom*2))/SIDE);
    const z0=Math.floor((cz-h/(zoom*2))/SIDE),z1=Math.floor((cz+h/(zoom*2))/SIDE);
    // Very large displays can see more source tiles than will fit in the decoder cache.
    // Stay on the overview in that case so evicted tiles cannot trigger a decode loop.
    const span=(from,to)=>(((to+1)*SIDE+PAD-1)>>8)-((from*SIDE-PAD)>>8)+1;
    if(span(x0,x1)*span(z0,z1)>24)return;
    const max=LykPack.resolution;
    let q=max>32&&zoom*dpr>=48?64:max>16&&zoom*dpr>=24?32:zoom>=9.5?16:zoom>=5.6?8:4;
    const count=(x1-x0+1)*(z1-z0+1);
    while(count*(SIDE*q)**2*4>LIMIT&&q>2)q>>=1;
    if(count*(SIDE*q)**2*4>LIMIT)return;
    const available=new Map(),jobs=[];
    const resolve=(a,b)=>{
      const id=a+'/'+b;
      if(!available.has(id))available.set(id,source(tiles.get(world+'/'+id)?.img,schedule));
      return available.get(id);
    };
    const dx=x=>Math.round(((x-cx)*zoom+w/2)*dpr);
    const dz=z=>Math.round(((z-cz)*zoom+h/2)*dpr);
    function show(canvas,x,z) {
      const l=dx(x),t=dz(z);
      // Break exact half-texel ties consistently on odd zoom levels. A tiny common
      // offset avoids rows flickering between two adjacent samples while panning.
      ctx.drawImage(canvas,l+1/64,t+1/64,dx(x+SIDE)-l,dz(z+SIDE)-t);
    }
    for(let a=x0;a<=x1;a++)for(let b=z0;b<=z1;b++){
      const x=a*SIDE,z=b*SIDE;
      const main=resolve(x>>8,z>>8);
      if(!main||main.loading)continue;
      const neighbors=new Array(9);
      for(let j=(z-PAD)>>8;j<=(z+SIDE+PAD-1)>>8;j++)
        for(let i=(x-PAD)>>8;i<=(x+SIDE+PAD-1)>>8;i++)
          neighbors[4+i-(x>>8)+3*(j-(z>>8))]=resolve(i,j);
      const id=[x,z,q,...neighbors.map(s=>s?.id)].join(':');
      const hit=pages.get(id);
      if(hit) {pages.delete(id);pages.set(id,hit);show(hit,x,z);}
      else jobs.push({x,z,id,neighbors,distance:(x+SIDE/2-cx)**2+(z+SIDE/2-cz)**2});
    }
    jobs.sort((a,b)=>a.distance-b.distance);
    const end=performance.now()+5;
    for(const {x,z,id,neighbors} of jobs){
      const canvas=paint(x,z,neighbors,q);
      pages.set(id,canvas);memory+=canvas.width**2*4;
      show(canvas,x,z);
      while(memory>LIMIT) {
        const [k,old]=pages.entries().next().value;
        memory-=old.width**2*4;old.width=0;pages.delete(k);
      }
      if(performance.now()>=end){schedule();break;}
    }
  }
  return {attach,draw,clear};
})();

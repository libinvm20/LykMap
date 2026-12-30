// Standalone preview data. This file is excluded from the server JAR.
window.lykPreview=(()=>{
  const {sin,cos,floor,abs,max,min,hypot}=Math;
  const players=[
    {name:'LibinVM',maxHealth:20,health:20,armor:18,heldItem:'Iron Sword',x:-81,y:73,z:-47,dimension:'overworld'},
    {name:'EmberFox',maxHealth:20,health:16,armor:12,heldItem:'Oak Planks',x:73,y:65,z:50,dimension:'overworld'},
    {name:'Oakley',maxHealth:20,health:19,armor:7,heldItem:'Torch',x:-116,y:66,z:78,dimension:'overworld'},
    {name:'NovaSky',maxHealth:20,health:20,armor:0,heldItem:'Empty hand',x:61,y:92,z:-94,dimension:'overworld'}
  ];
  const markers=[
    {name:'World spawn',x:0,z:0,dimension:'overworld',spawn:true},
    {name:'Northwatch',x:-170,z:-87,dimension:'overworld'},
    {name:'East portal',x:156,z:100,dimension:'overworld'},
    {name:'Lava crossing',x:12,z:-18,dimension:'nether'},
    {name:'End gateway',x:5,z:-6,dimension:'end'}
  ];
  function random(x,y,k=0) {
    let n=Math.imul(x,916381)+Math.imul(y,198491317)+k*4893|0;
    n=Math.imul(n^(n>>>16),0x7feb352d);
    n=Math.imul(n^(n>>>15),0x846ca68b);
    return ((n^(n>>>16))>>>0)/4294967296;
  }
  function noise(x,y,s,k=1) {
    const a=floor(x/s),b=floor(y/s);
    let u=x/s-a,v=y/s-b;u*=u*(3-2*u);v*=v*(3-2*v);
    return (random(a,b,k)*(1-u)+random(a+1,b,k)*u)*(1-v)+(random(a,b+1,k)*(1-u)+random(a+1,b+1,k)*u)*v;
  }
  const river=(x,y)=>min(
    abs(y-68-20*sin(x/55)-10*sin(x/26)-.075*x)-14-7*cos(x/52),
    abs(x-113-33*sin(y/43)-17*sin(y/20))-13-7*cos(y/77),
    hypot((x+211)*.69,y-44)-51,
    hypot((x-65)*.8,y-89)-32,
    hypot(x+72,(y+175)*.65)-59);
  function water(x,y) {
    return river(x,y)+22*(noise(x,y,24,94)-.5)+6*(noise(x,y,6,31)-.5);
  }
  function tile(key) {
    const [world,a,b]=key.split('/'),x0=+a*256,y0=+b*256;
    const canvas=document.createElement('canvas');
    canvas.width=canvas.height=256;
    const g=canvas.getContext('2d'),image=g.createImageData(256,256);
    const data=image.data, heights=new Int16Array(65536);
    canvas.blockPalette=['grass_block,snowy=false','oak_leaves','water',world==='end'?'end_stone':'sand',
      'dirt_path','oak_planks','stone','cobblestone','bricks','oak_log,axis=y','snow_block','lava',
      'wheat,age=7','farmland,moisture=7','netherrack','ice','white_wool','terracotta','iron_block','poppy']
        .map(name=>'minecraft:'+name);
    const info=canvas.surface=new Uint8Array(3*65536);
    let i=0;
    for(let y=y0;y<y0+256;y++)for(let x=x0;x<x0+256;x++,i++) {
      const rough=noise(x,y,10,41),r=random(x,y),f=noise(x,y,53,2)*.66+noise(x,y,25,3)*.25+rough*.09;
      const shore=water(x,y)+r*1.6;
      let height=floor(f*22+noise(x,y,6)*.8+max(0,22-hypot(x+155,y+107)*.31));
      let c=0x83b659, tint=(r-.5)*.09;
      if(world==='end'){
        const d=115-hypot(x,y)+f*42;
        if(d<0&&f<.71){ c=0x1e1830;tint*=.4;height=0; }
        else { c=0xe0de9f;height=floor(f*35); }
      } else if(world==='nether') {
        c=f<.37?0xfb6518:f<.54?0x9d4032:f<.69?0x803837:0x683144;
        height=f<.37?0:floor(f*51);tint+=rough*.14;
      } else if(shore<0) {
        c=shore< -22?0x2961a0:shore< -12?0x2d70b0:shore< -5?0x3583bc:shore< -2?0x439cca:0x68bfc9;
        height=0;tint=r*.034+rough*.035;
      } else if(shore<3+noise(x,y,27,15)*5 && noise(x,y,64,13)>.27) {
        c=shore<2?0xeadd9d:0xdacf89;height=1;
      } else {
        c=f<.23?0x9abc59:f<.43?0x85b551:f<.57?0x79ae50:f<.71?0x6ba04b:0x638f4c;
        if (height>19)c=height<24?0x828675:height<29?0x9ea4a0:0xe4eeeb;
        if (r>.983&&height<19)c=0xc1d877;
        tint+=rough*.05;
      }
      info[i]=world==='end'&&c===0x1e1830?21:world==='nether'?(f<.37?12:15):world==='end'?4:shore<0?3:
        c===0xeadd9d||c===0xdacf89?4:height>=29?11:height>19?7:1;
      info[65536+i]=height;
      heights[i]=height;
      const dy=i<256?0:height-heights[i-256],dx=i%256?height-heights[i-1]:0;
      const light=1+tint+max(-.23,min(.18,dy*.11+dx*.05));
      data[4*i]=(c>>16)*light;data[4*i+1]=((c>>8)&255)*light;data[4*i+2]=(c&255)*light;data[4*i+3]=255;
    }
    g.putImageData(image,0,0);g.translate(-x0,-y0);
    const paintTypes={
      '#22583c':2,'#31663c':2,'#347044':2,'#498242':2,'#458446':2,'#649840':2,
      '#ccb16b':5,'#5a422c':6,'#bb9359':6,'#92693b':6,'#554233':6,
      '#934d31':9,'#d27c4c':9,'#e29962':9,'#90653d':6,'#c29962':6,'#e3bf79':6,
      '#66625b':8,'#adb0a4':7,'#80623c':14,'#5089a3':3,'#d2bb4f':13,'#a2a341':13,
      '#8e9185':9,'#b8bcb0':7,'#4b91af':3,'#43374f':7,'#221931':7,'#dc79de':19};
    const box=(x,y,w,h,color)=>{
      x=floor(x);y=floor(y);g.fillStyle=color;g.fillRect(x,y,w,h);
      const m=paintTypes[color];
      if(!m)return;
      for(let z=max(y0,y);z<min(y0+256,y+h);z++)for(let a=max(x0,x);a<min(x0+256,x+w);a++){
        const index=(z-y0)*256+a-x0;
        info[index]=m;
        info[65536+index]=m===2?heights[index]+5+(color==='#458446'||color==='#649840'?2:0):
          m===5?heights[index]:m===3?0:m===13||m===14?8:water(a,z)<3?2:14;
      }
    };
    if(world==='end') {
      for(let j=0;j<10;j++){
        const x=cos(j*.628)*65,y=sin(j*.628)*65;
        box(x-6,y-6,13,13,'#43374f');box(x-5,y-5,11,11,'#221931');box(x-1,y-1,3,3,'#dc79de');
      }
    }
    if(world!=='overworld')return canvas;
    for(let j=floor((y0-10)/4);j*4<y0+264;j++)for(let k=floor((x0-10)/4);k*4<x0+264;k++) {
      const x=k*4+floor(random(k,j,7)*4),y=j*4+floor(random(k,j,8)*4);
      if((abs(x)<60&&abs(y)<40)||water(x,y)<5||hypot(x+154,y+108)<45)continue;
      const cover=noise(x,y,49,5)*.72+noise(x,y,18,97)*.28;
      if(cover<.42 || random(k,j,61)>(cover-.42)*3.4)continue;
      const u=random(k,j,17),s=u>.87?1:0;
      const dark=u<.38?'#22583c':'#31663c',mid=u<.38?'#347044':'#498242',top=u<.38?'#458446':'#649840';
      box(x-2,y-2,6+s,6+s,'#213e2c78');box(x-2,y-3,5+s,6,dark);box(x-3,y-2,7+s,4,dark);
      box(x-3,y-2,6,3,mid);box(x-2,y-3,4,5,mid);box(x-2,y-3,3,3,top);box(x+1,y-1,1,2,top);
    }
    const path='#ccb16b';
    function road(x1,y1,x2,y2) {
      const steps=max(abs(x2-x1),abs(y2-y1));
      for(let t=0;t<=steps;t++) {
        const x=floor(x1+(x2-x1)*t/steps),y=floor(y1+(y2-y1)*t/steps);
        if(water(x,y)<2) {
          box(x-3,y-3,7,7,'#5a422c');
        }else box(x-1,y-1,3,3,path);
      }
      for(let t=0;t<=steps;t++) {
        const x=floor(x1+(x2-x1)*t/steps),y=floor(y1+(y2-y1)*t/steps);
        if(water(x,y)<2) box(x-2,y-2,5,5,t%4?'#bb9359':'#92693b');
      }
    }
    function house(x,y,w,h,red=false) {
      box(x+2,y+3,w,h,'#26312566');box(x-1,y-1,w+2,h+2,'#554233');
      box(x,y,w,h,red?'#934d31':'#90653d');box(x,y,w,floor(h/2),red?'#d27c4c':'#c29962');
      box(x,y+floor(h/2),w,1,red?'#e29962':'#e3bf79');
      box(x+2,y+2,3,3,'#66625b');box(x+2,y+2,2,1,'#adb0a4');
    }
    function farm(x,y,w,h) {
      box(x-1,y-1,w+2,h+2,'#80623c');
      for(let t=0;t<w;t++)box(x+t,y,1,h,t%7===3?'#5089a3':t%2?'#d2bb4f':'#a2a341');
    }
    road(-52,-2,46,-2);road(-8,-35,-8,33);road(30,-31,30,27);road(-37,-32,-37,20);
    road(-41,-22,36,-22);road(-38,18,40,18);road(-8,31,-45,66);road(-45,66,-82,84);
    house(-29,-18,14,11,true);house(-27,3,13,10);house(-52,3,10,12);house(9,-18,16,10);
    house(10,5,12,9,true);house(36,3,14,12);house(36,-17,10,10);house(-52,-17,10,10,true);
    farm(-31,-38,19,12);farm(8,-41,18,15);farm(10,23,16,11);
    house(-90,80,13,12,true);house(-107,69,11,10);farm(-106,85,13,15);
    box(-5,-6,12,13,'#8e9185');box(-4,-5,10,11,'#b8bcb0');box(-2,-2,5,5,'#4b91af');
    return canvas;
  }
  function start(update) {
    let n=0;
    const edge=r=>({minX:-r,minZ:-r,maxX:r,maxZ:r});
    const borders={overworld:230,nether:115,end:140};
    for(const id of Object.keys(borders))borders[id]=edge(borders[id]);
    function publish(){
      const list=players.map((p,i)=>({...p,x:p.x+Math.round(6*sin(n/6+i)),z:p.z+Math.round(5*cos(n/7+i))}));
      update({title:'Campfire SMP',borders,dayTime:(2550+n*20)%24000,weather:'clear',status:'live',players:list,markers,changes:{revision:0,tiles:[]}});
      n++;
    }
    publish();setInterval(publish,1000);
  }
  return {start,tile};
})();

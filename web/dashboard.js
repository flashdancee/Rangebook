"use strict";
const Playback=(()=>{
  async function analysis(id,active,tries=25){
    for(let i=0;i<tries&&active();i++){
      try{
        const response=await fetch(library.api('analysis/'+id),{signal:AbortSignal.timeout(4500)});
        if(!response.ok)return null;
        const data=await response.json();
        if(data.status==='ready')return data;
        if(!['queued','running'].includes(data.status))return null;
      }catch{return null;}
      await new Promise(resolve=>setTimeout(resolve,800));
    }
    return null;
  }
  function overlay(film,canvas,data,active){
    canvas.width=1;
    let frame=0;
    function draw(){
      cancelAnimationFrame(frame);
      if(!active()||!data?.summary?.usable)return;
      PoseUI.paintFrame(film,canvas,canvas.getContext('2d'),data,null,false);
      if(!film.paused&&!film.ended)frame=requestAnimationFrame(draw);
    }
    film.refreshPose=draw;
    film.poseData=data;
    film.dispatchEvent(new Event('reviewchange'));
    film.onplay=film.onseeked=film.onloadeddata=film.onpause=draw;
    draw();
  }
  function squareTail(s){
    if(!s?.monitor||!s.clip)return null;
    if(Number.isFinite(s.clip.squareTail))return s.clip.squareTail;
    // Legacy live clips were saved just after the launch notification.
    // Avoid applying the live buffer assumption to later file attachments.
    const delay=s.clip.added-s.monitor.time*1000;
    return delay>=0&&delay<10000?1.9:null;
  }
  return {analysis,overlay,squareTail};
})();

const Dashboard=(()=>{
  let generation=0, rows=[],thumb,selectedIndex=0;
  const film=$('homeFilm');
  const set=(id,v)=>$(id).textContent=v;
  const number=(v,d=1)=>Number.isFinite(v)?fmt(v,d):'—';
  let refreshing=false;
  async function storage(){
    if(refreshing||document.hidden)return;
    refreshing=true;
    try{
      const response=await fetch('/api/storage',{signal:AbortSignal.timeout(4500)});
      if(!response.ok)throw Error();
      const d=await response.json();
      const gib=n=>fmt(n/2**30)+' GiB';
      const free=(d.low?'Low space · ':'')+gib(d.free)+' free';
      const used=d.used??(d.total-d.free);
      set('diskText',free+' of '+gib(d.total)+(d.reserved?' · '+gib(d.reserved)+' reserved':''));
      const size=d.videoBytes<2**30?fmt(d.videoBytes/2**20,1)+' MiB':gib(d.videoBytes);
      set('diskClips',`${d.clips} clip${d.clips===1?'':'s'} across all golfers · ${size} video (${fmt(used?100*d.videoBytes/used:0)}% of used space) · ${gib(Math.max(0,used-d.videoBytes))} other data`);
      set('liveSpace',free+(d.low?' · Check storage before recording more video.':' on server'));
      $('diskBar').value=100*used/d.total;
      for(const id of ['diskStatus','liveSpace'])$(id).classList.toggle('lowSpace',d.low);
      show('diskBar',true);
    }catch{
      set('diskText','Storage check unavailable');set('liveSpace','Storage check unavailable');
      set('diskClips','');show('diskBar',false);
    }finally{
      show('diskStatus',true);show('liveSpace',true);refreshing=false;
    }
  }
  function stop(){
    generation++;
    for(const v of [film,thumb]){
      if(!v)continue;
      v.pause();v.onloadedmetadata=null;v.onseeked=null;v.removeAttribute('src');v.load();
    }
    $('homeBones').width=1;
  }
  function setup(){
    MonitorFeed.setup();
    setInterval(storage,60000);
    document.addEventListener('visibilitychange',storage);
    show('golferBtn',true);show('homeTab',true);
    set('golferBtn',library.golfer.name+' ▾');
    $('golferBtn').title='Switch or create a golfer';
    $('homeTab').onclick=()=>switchMode('home');
    $('homeLive').onclick=()=>$('liveBtn').click();
    $('homePick').onchange=()=>display(+$('homePick').value);
    $('golferBtn').onclick=()=>{
      show('profileForm',false);set('profileError','');
      const list=$('profileList');list.replaceChildren();
      for(const g of library.profiles){
        const b=document.createElement('button');
        b.innerHTML=`<span>${esc(g.name)}</span><small>${g.hand==='LH'?'Left':'Right'}-handed · ${g===library.golfer?'Current':'Switch →'}</small>`;
        b.disabled=g===library.golfer;b.onclick=()=>change(g.id);list.append(b);
      }
      $('profilesBox').showModal();
    };
    function form(edit){
      show('profileForm',true);set('profileError','');
      $('profileNameInput').value=edit?library.golfer.name:'';
      $('profileHand').value=edit?library.golfer.hand:'RH';
      $('profileForm').dataset.action=edit?'edit':'create';
      set('saveProfile',edit?'Save changes':'Create profile');
      $('profileNameInput').focus();
    }
    $('newProfile').onclick=()=>form(false);$('editProfile').onclick=()=>form(true);
    $('profileForm').onsubmit=async e=>{
      e.preventDefault();const action=e.target.dataset.action;
      const name=$('profileNameInput').value.trim();
      if(!name){set('profileError','Enter a golfer name.');return;}
      $('saveProfile').disabled=true;
      try{
        await library.whenSaved();
        if(library.unsaved)throw Error('Finish saving before switching profiles.');
        const resp=await fetch(library.api('profile'),{method:'POST',
          headers:{'Content-Type':'application/json','X-Rangebook':'local'},
          body:JSON.stringify({action,name,hand:$('profileHand').value})});
        if(!resp.ok)throw Error(resp.status===409?'That golfer name is taken.':'Could not save profile.');
        await change((await resp.json()).id);
      }catch(err){set('profileError',err.message);}
      finally{$('saveProfile').disabled=false;}
    };
    async function change(id){
      await library.whenSaved();
      if(library.unsaved){set('profileError','Finish saving before switching profiles.');return;}
      localStorage.setItem('rangebook-golfer',id);sessionStorage.setItem('rangebook-golfer',id);
      location.reload();
    }
  }
  function render(){
    storage();
    AIAccount.refresh();
    rows=[];
    for(const group of [...tests,rounds]){
      if(!group)continue;
      group.shots.forEach((s,i)=>{
        const club=clubName(s.club||group.club);
        const what=s.course?`${s.course} · Hole ${s.hole??'—'}`:group.source;
        const ord=s.order??(i+1);
        rows.push({s,group,club,what,ord,
          added:Math.max(s.clip?.added||0,(s.monitor?.time||0)*1000,+group.id||0),
          title:[club,what,s.savedAt||s.time?.slice(0,8)||group.date,'#'+ord].filter(Boolean).join(' · ')});
      });
    }
    rows.sort((a,b)=>b.added-a.added||(a.group===rounds&&b.group===rounds?0:b.ord-a.ord));
    const count=rows.length, clips=new Set(rows.map(r=>r.s.clip?.id).filter(Boolean)).size;
    set('homeInfo',`${library.golfer.name}  /  ${count} ${count===1?'shot':'shots'}  ·  ${clips} ${clips===1?'clip':'clips'}`);
    show('homePick',count>0);
    $('homePick').innerHTML=rows.map((r,i)=>option(i,(r.s.clip?'▷ ':'')+r.title)).join('');
    display(Lab.defaultReplay(rows));
  }
  function display(index){
    stop();selectedIndex=index;
    const cycle=generation,r=rows[index],s=r?.s,m=s?.monitor;
    $('homePick').value=index;
    const vla=m?.vla??s?.launch, spin=m?.spin??s?.spin, hla=m?.hla??s?.hla;
    const speed=m?m.speed/.44704:s?.speed;
    set('homeTitle',r?r.club:'On the tee');
    set('homeKicker',r?`${r.group===rounds?'Course':'Practice'}   /   Shot ${r.ord}`:'Your first session');
    const trace=Number.isFinite(hla)&&Number.isFinite(speed)&&speed>0&&m?.kind!=='putt'&&s?.carry!==0;
    show('illustration',trace);
    const bend=Math.min(210,Math.max(-210,Number.isFinite(s?.side)?s.side*3:(hla||0)*11));
    // Compress long carries for perspective. Short chips land near the tee.
    // With no measured carry, scale only the visual arc by ball speed.
    const span=Number.isFinite(s?.carry)?Math.sqrt(Math.max(0,s.carry)/150):speed/110;
    const reach=Math.max(.14,Math.min(1.16,span));
    const dx=Math.min(170,Math.max(-170,(hla||0)*12))*reach;
    const y=533-reach*Math.min(415,Math.max(220,310+6*(vla||0)));
    const tee=bend<0?655:345, endX=tee+(500-tee)*reach+bend, endY=533-199*reach;
    const path=`M${tee} 533 C${tee+dx} ${y} ${endX-bend*.3} ${y-25*reach} ${endX} ${endY}`;
    $('tracer').innerHTML=trace?`<path d="${path}" stroke="#214d37" opacity=".45" stroke-width="7"/>
      <path d="${path}" stroke="#fffbdc" stroke-width="4"/><circle cx="${tee}" cy="533" r="6" fill="#fffde5"/>
      <circle cx="${endX}" cy="${endY}" r="6" fill="#ca4b2e" stroke="white" stroke-width="2"/>`:'';
    const metrics=Number.isFinite(speed)||!s?
      [['Ball speed',number(speed),'mph'],['Launch',number(vla),'°'],['Spin',number(spin,0),'rpm']]:
      [['Carry',number(s.carry),'yd'],['Offline',lr(s.side),'yd'],['Tempo',number(s.timing?.ratio,2),'∶1']];
    $('homeNumbers').innerHTML=metrics.map(([k,v,u])=>`<div><small>${k}</small><b>${v}</b> ${u}</div>`).join('');
    show('miniStage',!!s?.clip);show('homeOpen',!!s);show('homeTempo',!!s?.clip);
    show('cardData',!s?.clip);show('homeActions',!s?.clip);
    $('homeOpen').onclick=()=>openSwing(s);
    set('homeAdd',s?'Attach video':'Add video');
    $('homeAdd').onclick=()=>{if(s){openSwing(s);$('pick').click();}else $('startVideo').click();};
    set('replayHeading',s?.clip?'Swing replay':s?'Shot card':'Make it yours');
    if(s?.clip){
      set('homeTempo','Loading swing…');
      film.poseData=null;film.swing=s;
      film.src=clipStore.get(s).url;film.playbackRate=.5;
      show('sequence',false);
      film.onloadedmetadata=()=>{
        const start=Lab.replayStart(film.duration,s.clip.marks,null,Playback.squareTail(s));
        if(start>0&&film.paused)film.currentTime=start;
        review(s,cycle,start);
      };
      film.onerror=()=>{if(generation===cycle&&film.getAttribute('src'))set('homeTempo','Try a browser-compatible clip.');};
    }else{
      $('cardData').innerHTML=s?`<div class="cardSource">${esc(r.what)}</div>`+
        (m?`<p>${esc(MonitorFeed.describe(m))}</p>`:
          [['Carry',number(s.carry)+' yd'],['Offline',lr(s.side,' yd')],['Start direction',lr(hla,'°')],['Spin axis',lr(s.axis,'°')]]
          .map(([key,val])=>`<div class="cardLine"><span>${key}</span><b>${val}</b></div>`).join(''))+
          '<p>Open Review to pair this shot with a swing video.</p>':
        '<div class="cardSource">Three ways to start</div><div class="guide"><b>01   ·   Live practice</b><p>Use your camera, Square or GSPro Companion.</p><b>02   ·   Swing review</b><p>Add a clip to check movement and tempo.</p><b>03   ·   Shot history</b><p>Find your latest swings and notes in the journal.</p></div>';
      history();
    }
  }
  function history(){
    show('sequence',!!rows.length);
    set('frameHeading','Shot history');set('frameNote','Select a shot to review');
    const start=Math.max(0,Math.min(rows.length-6,selectedIndex-2));
    $('frames').innerHTML=rows.slice(start,start+6).map(({s,club,ord},i)=>{
      const primary=Number.isFinite(s.carry)?fmt(s.carry,0)+' yd':s.monitor?fmt(s.monitor.speed/.44704)+' mph':s.clip?'Swing video':'Practice';
      return `<button data-history="${i+start}" aria-pressed="${selectedIndex===i+start}"><small>#${ord} · ${esc(club)}</small><b>${primary}</b>
        <span>${s.clip?'▷ Replay':Number.isFinite(s.side)?lr(s.side,' yd'):'Shot details'}</span></button>`;
    }).join('');
    $('frames').onclick=e=>{const b=e.target.closest('[data-history]');if(b)display(+b.dataset.history);};
  }
  async function review(s,cycle,initial){
    const valid=()=>generation===cycle;
    const marks=s.clip.marks;
    const data=await Playback.analysis(s.clip.id,valid);
    if(!valid())return;
    const est=data?.summary?.events?.times,confirmed=Lab.tempo(marks);
    const times=confirmed?marks:est?.slice(0,3),timing=Lab.tempo(times);
    Playback.overlay(film,$('homeBones'),data,valid);
    $('homeTempo').innerHTML=timing?`<div class="line"><span>${confirmed?'Tempo':'Estimated tempo'}</span><b>${fmt(timing.ratio,2)}∶1</b></div>
      <div class="tempoRail"><i style="width:${timing.back/(timing.back+timing.down)*100}%"></i></div>
      <div class="line"><small>Back ${fmt(timing.back,2)} s</small><small>Down ${fmt(timing.down,2)} s</small></div>`:'Open Review to mark takeaway, top and impact.';
    const duration=film.duration;
    if(!Number.isFinite(duration))return;
    const impact=Lab.impact(duration,marks[2],data,Playback.squareTail(s));
    let ts,labels;
    if(timing){
      const [a,b,c]=times;
      ts=[a,(a+b)/2,b,(b+c)/2,c,est?.[3]>c?est[3]:Math.min(duration-.01,c+.8)];
      labels=['Takeaway','Backswing','Top','Downswing','Impact','Finish'];
    }else if(impact){
      ts=[-1.45,-.77,-.32,-.12,0,.5].map(d=>Math.max(.001,Math.min(duration-.01,impact.time+d)));
      labels=ts.map((t,i)=>i===4?(impact.source==='Saved'?'Impact':'Est. impact'):fmt(t,2)+' s');
      set('homeTempo',impact.source+' impact at '+fmt(impact.time,2)+' s · Mark all three phases for tempo.');
    }else{
      ts=Array.from({length:6},(_,i)=>duration*(.05+.18*i));
      labels=ts.map(t=>fmt(t,2)+' s');
    }
    // Never jump to impact when analysis finishes or interrupt an ongoing review.
    if(film.paused&&!film.played.length&&Math.abs(film.currentTime-initial)<.05)
      film.currentTime=Lab.replayStart(duration,marks,data,Playback.squareTail(s));
    show('sequence',true);set('frameHeading','Swing sequence');
    set('frameNote',timing?'Approximate phases · Select to seek':impact?'Around impact · Select to seek':'Select a frame to seek');
    $('frames').innerHTML=labels.map((l,i)=>`<button data-seek="${i}"><canvas width="320" height="180"></canvas><span>${i+1}. ${l}</span></button>`).join('');
    $('frames').onclick=e=>{const b=e.target.closest('[data-seek]');if(b){film.pause();film.currentTime=ts[+b.dataset.seek];}};
    film.ontimeupdate=()=>{
      if(!valid())return;
      const nearest=ts.reduce((best,t,i)=>Math.abs(t-film.currentTime)<Math.abs(ts[best]-film.currentTime)?i:best,0);
      Array.from($('frames').children).forEach((b,i)=>b.setAttribute('aria-pressed',i===nearest));
    };
    film.ontimeupdate();
    const v=thumb=document.createElement('video');v.muted=true;v.playsInline=true;
    let i=0;
    v.onloadedmetadata=()=>{if(valid())v.currentTime=ts[0];};
    v.onseeked=()=>{
      if(!valid())return;
      const ctx=$('frames').children[i].querySelector('canvas').getContext('2d');
      const scale=Math.min(320/v.videoWidth,180/v.videoHeight);
      const w=v.videoWidth*scale,h=v.videoHeight*scale;
      ctx.drawImage(v,(320-w)/2,(180-h)/2,w,h);
      if(++i<ts.length)v.currentTime=ts[i];
    };
    v.src=film.src;
  }
  return {setup,stop,render,storage};
})();

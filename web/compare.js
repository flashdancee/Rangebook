"use strict";
// Two clocks, one origin. Shared scrubbing uses elapsed time relative to impact.
(()=>{
  const films=[$('filmA'),$('filmB')], box=$('duel'), scrub=$('syncTime');
  let marks=[null,null], choices=[], temporary, playing=false;
  const sources=['',''], pair=[null,null], revisions=[0,0];
  const letter=i=>i?'B':'A';
  function name(s){
    if(!s)return 'Local reference';
    if(s.course)return `${s.club} · ${s.course} #${s.hole} · ${s.time.slice(0,8)}`;
    const t=[...tests,sample].find(t=>t.shots.includes(s));
    return `${s.clip?.review?.reference?'★ Reference · ':''}${t.club} · ${t.date} · ${s.savedAt||s.group} #${t.shots.indexOf(s)+1}${t.phoneSession?(s.monitor?' · Square':' · Manual'):''}`;
  }
  function stop(){
    playing=false;
    for(const film of films)film.pause();
    $('playPair').textContent='Play both ¼×';
  }
  function go(offset){
    scrub.value=offset;
    const pos=Number(scrub.value);
    for(let i=0;i<2;i++)films[i].currentTime=marks[i]+pos/1000;
    $('offset').textContent=(pos>0?'+':'')+pos+' ms';
  }
  function ready(changed=-1){
    stop();
    const ok=marks.every(Number.isFinite)&&films.every(v=>Number.isFinite(v.duration));
    show('coachPair',library.coach&&pair.every(s=>s?.clip?.id));
    $('coachPair').disabled=!ok;
    for(const el of [scrub,$('playPair'),$('impact')])el.disabled=!ok;
    marks.forEach((t,i)=>{
      $('mark'+letter(i)).textContent=t==null?'Impact unset':sources[i]+' · '+fmt(t,3)+' s';
      $('sync'+letter(i)).textContent=(t==null?'Mark':'Set')+' impact '+letter(i);
    });
    const missing=marks.map((v,i)=>v==null?letter(i):'').filter(Boolean).join(' and ');
    const feedback=changed<0?'':letter(changed)+' marked at '+fmt(marks[changed],3)+' s. ';
    $('compareHelp').textContent=feedback+(ok?
      'Sync ready. Play both from the backswing or scrub from impact. Adjustments apply to this comparison only.':
      'Choose both videos, then pause and mark impact '+missing+' to unlock synced playback.');
    if(ok){
      scrub.min=Math.ceil(-1000*Math.min(...marks));
      scrub.max=Math.floor(1000*Math.min(...films.map((f,i)=>f.duration-marks[i])));
      go(0);
    }else $('offset').textContent='Waiting for both impacts';
  }
  function loadFilm(i,s,url){
    const c=clipStore.get(s), v=films[i], key=letter(i), revision=++revisions[i];
    stop();marks[i]=null;pair[i]=s;
    $('name'+key).textContent=key+' · '+(s||url?name(s):'Choose a clip');
    $('info'+key).textContent=s?.monitor?MonitorFeed.describe(s.monitor):
      s&&Lab.measured(s)?fmt(s.carry)+' yd carry · '+lr(s.side,' yd')+' offline':'';
    $('sync'+key).disabled=true;
    v.removeAttribute('src');v.load();
    const src=c?.url||url;
    v.onloadedmetadata=async()=>{
      v.playbackRate=.25;
      $('sync'+key).disabled=false;
      const active=()=>box.open&&revision===revisions[i]&&sources[i]!=='Marked'&&!playing;
      const set=result=>{
        if(!active()||!result)return;
        marks[i]=result.time;sources[i]=result.source;
        v.currentTime=result.time;
        ready();
      };
      const mark=c?.marks[2];
      const tail=Playback.squareTail(s);
      set(Lab.impact(v.duration,mark,null,tail));
      if(s?.clip?.id&&mark==null&&!library.local){
        const analysis=await Playback.analysis(s.clip.id,active,12);
        if(analysis&&v.paused&&(!marks[i]||Math.abs(v.currentTime-marks[i])<.06))
          set(Lab.impact(v.duration,mark,analysis,tail));
      }
    };
    sources[i]='';
    if(src)v.src=src;
    ready();
  }
  films.forEach((v,i)=>{
    v.onerror=()=>{if(box.open&&v.hasAttribute('src'))$('compareHelp').textContent='This clip cannot play. Choose a different file.';};
    $('sync'+(i?'B':'A')).onclick=()=>{marks[i]=v.currentTime;sources[i]='Marked';ready(i);};
    v.onended=()=>{if(playing)stop();};
    v.onpause=()=>{if(playing&&v.paused)stop();};
  });
  window.compareSwings=reference=>{
    video.pause();
    choices=[...clipStore.keys()].filter(s=>s!==selected&&(!s.clip||s.clip.id!==selected.clip?.id))
      .sort((a,b)=>Number(b===reference)-Number(a===reference)||
        Number(!!b.clip?.review?.reference)-Number(!!a.clip?.review?.reference)||
        (selected?.monitor?Number(!!b.monitor)-Number(!!a.monitor):0)||
        (b.clip?.added||0)-(a.clip?.added||0));
    $('other').innerHTML=choices.map((s,i)=>option(i,name(s))).join('')+option(-1,'Temporary reference');
    loadFilm(0,selected);
    loadFilm(1,choices[0]);
    box.showModal();
  };
  $('compare').onclick=()=>compareSwings();
  $('coachPair').onclick=()=>{stop();Coach.open(pair.slice(),marks.slice());};
  $('other').onchange=()=>loadFilm(1,choices[+$('other').value],$('other').value==='-1'?temporary:null);
  $('browseRef').onclick=()=>$('refFile').click();
  $('refFile').onchange=e=>{
    const f=e.target.files[0];e.target.value='';
    if(!f)return;
    if(temporary)URL.revokeObjectURL(temporary);
    temporary=URL.createObjectURL(f);
    $('other').value=-1;loadFilm(1,null,temporary);
  };
  box.onclose=()=>{
    stop();
    revisions[0]++;revisions[1]++;
    for(const v of films){v.removeAttribute('src');v.load();}
    if(temporary)URL.revokeObjectURL(temporary);
    temporary=null;
  };
  scrub.oninput=()=>{stop();go(+scrub.value);};
  $('impact').onclick=()=>{stop();go(0);};
  function tick(){
    if(!playing)return;
    const delta=films[0].currentTime-marks[0],ms=Math.round(1000*delta);
    if(ms>=Number(scrub.max)){stop();go(+scrub.max);return;}
    if(!films[1].seeking && Math.abs(films[1].currentTime-marks[1]-delta)>.045)films[1].currentTime=marks[1]+delta;
    scrub.value=ms;$('offset').textContent=ms+' ms';
    requestAnimationFrame(tick);
  }
  $('playPair').onclick=async()=>{
    if(playing){stop();return;}
    if(+scrub.value===0||+scrub.value>=+scrub.max-5)go(Math.max(+scrub.min,-1800));
    playing=true;
    try{
      await Promise.all(films.map(v=>{v.playbackRate=.25;return v.play();}));
      if(playing){$('playPair').textContent='Pause both';tick();}
    }catch{stop();}
  };
})();

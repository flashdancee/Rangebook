"use strict";
// Two clocks, one origin. Shared scrubbing uses elapsed time relative to impact.
(()=>{
  const films=[$('filmA'),$('filmB')], box=$('duel'), scrub=$('syncTime');
  let marks=[null,null], choices=[], temporary, playing=false;
  function name(s){
    if(!s)return 'Local reference';
    if(s.course)return `${s.club} · ${s.course} #${s.hole} · ${s.time.slice(0,8)}`;
    const t=[...tests,sample].find(t=>t.shots.includes(s));
    return `${t.club} · ${t.date} · ${s.group} #${t.shots.indexOf(s)+1}`;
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
  function ready(){
    stop();
    const ok=marks.every(Number.isFinite)&&films.every(v=>Number.isFinite(v.duration));
    show('syncTools',ok);
    $('compareHelp').textContent=ok?'The shared timeline is relative to impact. Adjust either video and mark impact again to refine alignment.':'Choose a second clip. Pause each at impact and mark it. Comparison adjustments last for this view.';
    if(ok){
      scrub.min=Math.ceil(-1000*Math.min(...marks));
      scrub.max=Math.floor(1000*Math.min(...films.map((f,i)=>f.duration-marks[i])));
      go(0);
    }
  }
  function loadFilm(i,s,url){
    const c=clipStore.get(s), v=films[i], letter=i?'B':'A';
    marks[i]=c?.marks[2]??null;
    $('name'+letter).textContent=letter+' · '+(s||url?name(s):'Choose a clip');
    $('info'+letter).textContent=s&&Lab.measured(s)?fmt(s.carry)+' yd carry · '+lr(s.side,' yd')+' offline':'';
    $('sync'+letter).disabled=true;
    v.removeAttribute('src');v.load();
    const src=c?.url||url;
    if(src)v.src=src;
    ready();
  }
  films.forEach((v,i)=>{
    v.onloadedmetadata=()=>{
      v.playbackRate=.25;$('sync'+(i?'B':'A')).disabled=false;
      if(marks[i]!==null)v.currentTime=marks[i];
      ready();
    };
    v.onerror=()=>{if(box.open&&v.hasAttribute('src'))$('compareHelp').textContent='This clip cannot play. Choose a different file.';};
    $('sync'+(i?'B':'A')).onclick=()=>{marks[i]=v.currentTime;ready();};
    v.onended=()=>{if(playing)stop();};
    v.onpause=()=>{if(playing&&v.paused)stop();};
  });
  $('compare').onclick=()=>{
    video.pause();
    choices=[...clipStore.keys()].filter(s=>s!==selected);
    $('other').innerHTML=choices.map((s,i)=>option(i,name(s))).join('')+option(-1,'Temporary reference');
    loadFilm(0,selected);
    loadFilm(1,choices[0]);
    box.showModal();
  };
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
    if(+scrub.value===0||+scrub.value>=+scrub.max-5)go(+scrub.min);
    playing=true;
    try{
      await Promise.all(films.map(v=>{v.playbackRate=.25;return v.play();}));
      if(playing){$('playPair').textContent='Pause both';tick();}
    }catch{stop();}
  };
})();

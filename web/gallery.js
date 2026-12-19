"use strict";
function localDate(){
  return new Date(Date.now()-new Date().getTimezoneOffset()*60000).toISOString().slice(0,10);
}
function videoSession(club,cue,date,source){
  return {club,cue,date,source,videoOnly:true,notes:'',shots:[],target:null,radius:20,id:String(Date.now())};
}
function offerSavedSwings(){
  const choices=[];
  for(const t of tests.filter(t=>t.videoOnly)){
    t.shots.forEach((shot,i)=>{
      if(shot!==selected&&clipStore.has(shot)){
        const label=[t.date,shot.savedAt,t.club,t.cue,'#'+(i+1)].filter(Boolean).join(' · ');
        choices.push({shot,label});
      }
    });
  }
  show('fromLibrary',choices.length>0);
  $('savedClips').innerHTML=choices.map((c,i)=>option(i,c.label)).join('');
  $('pairClip').onclick=()=>{
    const source=choices[+$('savedClips').value]?.shot, ref=clipStore.get(source);
    if(!ref||!selected||clipStore.has(selected))return;
    if(source.clip && !(mode==='test'&&current===sample)){
      selected.clip=structuredClone(source.clip);
      if(selected.clip.review)selected.clip.review.reference=false;
      selected.timing=Lab.tempo(selected.clip.marks);
      library.restore(selected);save();
    }else{
      clipStore.set(selected,{...ref,url:ref.url.startsWith('blob:')?URL.createObjectURL(ref.file):ref.url,marks:[...ref.marks],scanning:false});
    }
    renderLog();selectShot(selected,true);
  };
}
async function addVideo(session,file,recording=false){
  const s={group:'A',carry:null,side:null};
  if(recording)s.savedAt=new Date().toTimeString().slice(0,8);
  if(library.local){
    clipStore.set(s,{file,url:URL.createObjectURL(file),marks:[null,null,null],note:''});
  }else{
    s.clip=await library.upload(file,recording);
    library.restore(s);
  }
  session.shots.push(s);
  if(!tests.includes(session))tests.unshift(session);
  save();return s;
}
function openSwing(s){
  const group=tests.find(t=>t.shots.includes(s))??(sample.shots.includes(s)?sample:null);
  if(group)switchMode('test',group);
  else{
    $('course').value='';
    for(const opt of $('club').options)opt.disabled=false;
    $('club').value=s.club;switchMode('course');
  }
  selectShot(s,true);
  $('videoPanel').scrollIntoView({block:'center'});
}
function renderGallery(){
  const list=[...clipStore.keys()].reverse().sort((a,b)=>(b.clip?.added||0)-(a.clip?.added||0));
  $('gallery').innerHTML=list.length?list.map((s,i)=>{
    const t=tests.find(t=>t.shots.includes(s))??sample;
    const c=clipStore.get(s),time=Lab.tempo(c.marks);
    const name=s.course?`${s.club} · ${s.course} #${s.hole}`:`${t.club} · ${t.cue} #${t.shots.indexOf(s)+1}`;
    return `<button class="card" data-clip="${i}">
      <video preload="metadata" muted playsinline src="${esc(c.url)}#t=${c.marks[2]??s.clip?.triggerAt??0.1}"></video>
      <div>${t.phoneSession?`<small class="label">${s.monitor?'Square · Auto':'Manual'} · ${esc(s.savedAt)}</small>`:''}
        <small>${esc(s.course?s.time:t.date)} · ${time?fmt(time.ratio,2)+'∶1 tempo':'Review'}${s.clip?.fps?' · '+fmt(s.clip.fps,1)+' fps':''}${s.clip?.review?.reference?' · Reference':''}</small>
        <h3>${esc(name)}</h3>${Lab.measured(s)?'<p>'+fmt(s.carry)+' yd · '+lr(s.side,' yd')+'</p>':''}</div></button>`;
  }).join(''):'<div class="panel"><h2>Start with a single swing</h2><p>Choose Live for your laptop camera, add a saved video here, or select a shot on the course map to attach its clip.</p></div>';
  $('gallery').onclick=e=>{
    const choice=e.target.closest('[data-clip]');
    if(choice)openSwing(list[+choice.dataset.clip]);
  };
}
$('swingsTab').onclick=()=>switchMode('swings');
$('startVideo').onclick=()=>{
  $('videoForm').reset();$('vidDate').value=localDate();$('videoError').textContent='';
  $('videoHint').textContent=library.local?'Clips stay in this tab only. Use the Docker app for permanent storage.':'Up to 256 MB per clip. Videos are stored on your local server.';
  $('videoBox').showModal();
};
$('videoForm').onsubmit=async e=>{
  e.preventDefault();
  const files=Array.from($('multi').files);
  if(files.length>10){$('videoError').textContent='Select up to 10 videos.';return;}
  const t=videoSession($('vidClub').value.trim(),$('camera').value,$('vidDate').value,'Video');
  $('createVideos').disabled=true;
  try{
    for(const file of files){
      $('createVideos').textContent=`Saving ${t.shots.length+1} / ${files.length}`;
      await addVideo(t,file);
    }
    $('videoBox').close();
    if(files.length===1)openSwing(t.shots[0]);else switchMode('swings');
  }catch(err){$('videoError').textContent=err.message+' Saved '+t.shots.length+' clips.';renderGallery();}
  finally{$('createVideos').disabled=false;$('createVideos').textContent='Add to library';}
};
function renderTrends(){
  const groups=new Map();
  for(const t of tests){
    if(t.videoOnly||!t.shots.some(Lab.measured))continue;
    const k=JSON.stringify([t.club.trim().toLowerCase(),t.target,t.radius,t.cue.trim().toLowerCase(),t.source]);
    if(!groups.has(k))groups.set(k,[]);
    groups.get(k).push(t);
  }
  const series=[...groups.values()].filter(g=>g.length>1);
  show('trends',!!series.length);
  $('trends').innerHTML='<h2>Progress over time</h2>'+series.map(group=>{
    const t=group[0];
    return `<h3>${esc(t.club)} · ${targetLabel(t)} · ${esc(t.cue)}</h3><p>Hit rate · A stock, B change · ${esc(t.source)}</p>`+
      group.slice().sort((a,b)=>a.date.localeCompare(b.date)).map(row=>`<div class="trend"><span>${esc(row.date)}</span>
      <div>${['A','B'].map(id=>{const v=Lab.summarize(row,id);return `<div class="bars">${id}<div><i style="width:${v.n?ratio(v):'0'}"></i></div><span>${v.hits}/${v.n} · ${ratio(v)}</span></div>`;}).join('')}</div></div>`).join('');
  }).join('');
}

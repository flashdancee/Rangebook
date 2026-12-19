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
    if(recording&&library.golfer)s.clip.hand=library.golfer.hand;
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
function swingKey(s){
  const n=tests.findIndex(t=>t.shots.includes(s));
  const index=(n===-1?rounds:tests[n])?.shots.indexOf(s);
  const id=String(tests[n]?.id??'');
  const stable=/^[a-zA-Z0-9_-]{1,64}$/.test(id)&&tests.filter(t=>String(t.id)===id).length===1;
  return [library.golfer.id,stable?'g'+id:n,index,s.clip.id].join('.');
}
const SwingMenu=(()=>{
  const box=$('swingActions'),remove=$('removeBox'),choices=$('swingChoices');
  const button=(label,action,style='')=>{
    const b=document.createElement('button');
    b.textContent=label;b.className=style;
    b.onclick=()=>{box.close();action();};
    choices.append(b);
  };
  const group=s=>tests.find(t=>t.shots.includes(s))||rounds;
  const describe=s=>[s.club||group(s).club,group(s).date||s.round,s.savedAt||s.time,
    '#'+(group(s).shots.indexOf(s)+1)].filter(Boolean).join(' · ');
  const canDetach=s=>group(s)===rounds||!group(s).videoOnly||s.monitor||s.carry!=null||s.side!=null;
  function open(list,fromReview=false){
    const s=list[0],one=list.length===1;
    if(!s)return;
    $('swingHeading').textContent=one?'Swing actions':list.length+' swings selected';
    $('swingSummary').textContent=library.golfer.name+(one?'  ·  '+describe(s):'');
    choices.replaceChildren();
    if(one){
      if(!fromReview)button('Review swing',()=>openSwing(s),'primary');
      if(library.coach)button('Analyse swing with AI',()=>{openSwing(s);$('coachSingle').click();});
      if(library.coach)button('Coaching history',()=>Coach.history(s));
      button('Compare two swings',()=>{openSwing(s);compareSwings();});
    }else if(list.length===2&&s.clip.id!==list[1].clip.id){
      button('Compare selected swings',()=>{openSwing(s);compareSwings(list[1]);},'primary');
    }
    if(list.every(canDetach))button('Remove video only',()=>confirmRemoval(list,'detach'));
    if(list.every(r=>group(r)!==rounds))button(one?'Delete swing':'Delete swings',()=>confirmRemoval(list,'delete'),'danger');
    if(!choices.children.length)choices.textContent='Manage standalone practice videos separately from course shots.';
    box.showModal();
  }
  function reload(){
    sessionStorage.setItem('open-phone-swings','1');
    location.reload();
  }
  async function confirmRemoval(list,action){
    video.pause();
    await library.whenSaved();
    const rev=library.rev,keys=list.map(swingKey);
    const title=action==='detach'?'Remove video only':list.length===1?'Delete swing':'Delete swings';
    const status=$('removeStatus'),confirm=$('removeConfirm'),cancel=remove.querySelector('.closeRemoval');
    $('removeHeading').textContent=title+'?';
    $('removeEffect').textContent=library.golfer.name+' · '+(action==='detach'?
      'Keep shots, readings and course scores. Remove video links and timing.':
      'Remove the selected practice shots and their readings from the log and statistics. Session notes stay.')+
      ' Removing the last link permanently clears that video, tracking and saved coaching, including comparisons. Original files on your device stay intact.';
    $('removeList').innerHTML=list.map(s=>{
      const shared=[...clipStore.keys()].filter(r=>!list.includes(r)&&r.clip?.id===s.clip.id).length;
      const hit=s.clip.marks[2];
      return `<div>${esc(describe(s))}<small>${hit==null?'Impact unmarked':'Impact '+fmt(hit,3)+' s'} · ${
        shared?shared+' other link(s) keep this video':'Last link to video'}</small></div>`;
    }).join('');
    const unsafe=()=>library.unsaved||!$('sessionBar').hidden||library.rev!==rev;
    status.textContent=unsafe()?'End live capture and save any changes before removing swings.':'';
    confirm.textContent=title;confirm.disabled=unsafe();cancel.disabled=false;
    cancel.onclick=()=>remove.close();
    remove.oncancel=e=>{if(cancel.disabled)e.preventDefault();};
    confirm.onclick=async()=>{
      if(unsafe()){status.textContent='Library changed. Close and select again.';return;}
      confirm.disabled=cancel.disabled=true;status.textContent='Updating swings…';
      try{
        const res=await fetch(library.api('swings'),{method:'POST',redirect:'error',
          headers:{'Content-Type':'application/json','X-Rangebook':'local'},
          body:JSON.stringify({rev,keys,action}),signal:AbortSignal.timeout(20000)});
        if(res.status===409){
          sessionStorage.setItem('swing-notice','Library changed. Nothing was removed by this request. Please select again.');
        }else if(!res.ok)throw Error();
        else sessionStorage.setItem('swing-notice',action==='delete'?'Practice selection deleted.':'Videos removed. Shot data kept.');
        reload();
      }catch{
        status.textContent='Could not verify this change. Refresh the library before trying again.';
        cancel.disabled=false;confirm.textContent='Refresh library';confirm.disabled=false;confirm.onclick=reload;
      }
    };
    remove.showModal();cancel.focus();
  }
  $('shotOptions').onclick=()=>open([selected],true);
  return {open,describe,canDetach,confirmRemoval};
})();
function renderGallery(){
  const list=[...clipStore.keys()].reverse().sort((a,b)=>(b.clip?.added||0)-(a.clip?.added||0));
  const managed=s=>!library.local&&s.clip?.id&&!sample.shots.includes(s);
  const chosen=new Set();
  let choosing=false;
  show('galleryTools',!library.local&&(library.coach||list.some(managed)));
  show('historyBtn',library.coach);show('selectSwings',list.some(managed));
  $('historyBtn').onclick=()=>Coach.history();
  const notice=!library.local&&sessionStorage.getItem('swing-notice');
  if(notice){warn(notice);sessionStorage.removeItem('swing-notice');}
  $('gallery').innerHTML=list.length?list.map((s,i)=>{
    const t=tests.find(t=>t.shots.includes(s))??sample;
    const c=clipStore.get(s),time=Lab.tempo(c.marks);
    const name=s.course?`${s.club} · ${s.course} #${s.hole}`:`${t.club} · ${t.cue} #${t.shots.indexOf(s)+1}`;
    return `<article class="swingCard">
      <button class="card" data-clip="${i}">
      <video preload="metadata" muted playsinline src="${esc(c.url)}#t=${c.marks[2]??s.clip?.triggerAt??0.1}"></video>
      <div>${t.phoneSession?`<small class="label">${s.monitor?'Square · Auto':'Manual'} · ${esc(s.savedAt)}</small>`:''}
        <small>${esc(s.course?s.time:t.date)} · ${time?fmt(time.ratio,2)+'∶1 tempo':'Review'}${s.clip?.fps?' · '+fmt(s.clip.fps,1)+' fps':''}${s.clip?.review?.reference?' · Reference':''}</small>
        <h3>${esc(name)}</h3>${Lab.measured(s)?'<p>'+fmt(s.carry)+' yd · '+lr(s.side,' yd')+'</p>':''}</div></button>
      ${managed(s)?`<button class="more" aria-label="Manage ${esc(SwingMenu.describe(s))}" data-menu="${i}">•••</button>`:''}</article>`;
  }).join(''):'<div class="panel"><h2>Start with a single swing</h2><p>Choose Live for your laptop camera, add a saved video here, or select a shot on the course map to attach its clip.</p></div>';
  function update(){
    $('selectSwings').textContent=choosing?'Cancel selection':'Select swings';
    show('manageSwings',choosing);
    $('manageSwings').disabled=!chosen.size;
    $('manageSwings').textContent='Manage selected ('+chosen.size+')';
    $('gallery').classList.toggle('choosing',choosing);
    for(const b of $('gallery').querySelectorAll('[data-clip]')){
      const s=list[b.dataset.clip];
      b.disabled=choosing&&!managed(s);
      if(choosing)b.setAttribute('aria-pressed',chosen.has(s));
      else b.removeAttribute('aria-pressed');
    }
  }
  $('selectSwings').onclick=()=>{choosing=!choosing;chosen.clear();update();};
  $('manageSwings').onclick=()=>SwingMenu.open([...chosen]);
  $('gallery').onclick=e=>{
    const menu=e.target.closest('[data-menu]'),choice=e.target.closest('[data-clip]');
    if(menu)return SwingMenu.open([list[menu.dataset.menu]]);
    if(!choice)return;
    const s=list[choice.dataset.clip];
    if(!choosing)return openSwing(s);
    if(chosen.has(s))chosen.delete(s);else chosen.add(s);
    update();
  };
  update();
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

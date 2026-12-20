"use strict";
const PoseUI=(()=>{
  const canvas=$('skeleton'),ctx=canvas.getContext('2d');
  const segments=[[11,12],[11,23],[12,24],[23,24],[11,13],[13,15],[12,14],[14,16],
    [23,25],[25,27],[24,26],[26,28],[27,31],[28,32]];
  const labels=['Torso','Shoulders','Hips','L elbow','R elbow','L knee','R knee'];
  const phases=['Takeaway','Top','Impact','Finish'];
  const views=['Face on','Down the line'];
  const unit=(n,s,d=1)=>Number.isFinite(n)?fmt(n,d)+s:'—';
  const status=message=>$('poseStatus').textContent=message;
  const engine=$('engineBox');
  let shot=null,data=null,serial=0,timer,animation;
  const club=()=>clubName(shot.club||current.club);
  const marks=()=>shot.clip.marks;
  const events=()=>data?.summary.events;
  const times=()=>Lab.tempo(marks())?marks():events()?.times.slice(0,3);
  const measured=()=>Insights.measure(data,times());
  const matchMarks=r=>r&&r.marks.every((v,i)=>v===marks()[i]);
  const profileVisible=yes=>{show('personal',yes);show('jumpProfile',yes);};

  // Draw in the video's content rectangle, including pillarboxes and letterboxes.
  function paintFrame(video,canvas,ctx,data,t,full){
    if(!data?.summary.usable||!video.clientWidth||!video.videoWidth)return;
    const w=video.clientWidth,h=video.clientHeight,dpr=window.devicePixelRatio||1;
    if(canvas.width!==Math.round(w*dpr)||canvas.height!==Math.round(h*dpr)){
      canvas.width=Math.round(w*dpr);canvas.height=Math.round(h*dpr);
    }
    ctx.setTransform(dpr,0,0,dpr,0,0);
    ctx.clearRect(0,0,w,h);
    const scale=Math.min(w/video.videoWidth,h/video.videoHeight);
    const dx=video.videoWidth*scale,dy=video.videoHeight*scale;
    const pos=p=>Insights.point(p)?[(w-dx)/2+p[0]*dx,(h-dy)/2+p[1]*dy]:null;
    const index=Insights.near(data,video.currentTime);
    const [,pose,a]=data.frames[index];
    if(full){
      const outputs=$('angles').querySelectorAll('b');
      labels.forEach((_,i)=>{outputs[i].textContent=unit(a?.[i],'°',0);});
    }
    if(full&&events())for(const [i,b] of Array.from($('phases').children).entries()){
      const ts=events().times;
      b.classList.toggle('at',video.currentTime>=ts[i]&&video.currentTime<(ts[i+1]??Infinity));
    }
    const dot=(p,r,color)=>{
      ctx.beginPath();ctx.arc(...p,r,0,Math.PI*2);
      ctx.fillStyle=color;ctx.fill();ctx.strokeStyle='#092e27';ctx.lineWidth=1;ctx.stroke();
    };
    const stroke=(color,width)=>{ctx.lineWidth=width;ctx.strokeStyle=color;ctx.stroke();};
    ctx.lineJoin='round';ctx.lineCap='round';
    if(pose&&$(full?'bones':'homeSkeleton').checked){
      const joints=pose.map(pos);
      ctx.beginPath();
      for(const [i,j] of segments){
        if(joints[i]&&joints[j]){ctx.moveTo(...joints[i]);ctx.lineTo(...joints[j]);}
      }
      stroke('#0a3027aa',5);stroke('#d8fd76',2.5);
      for(const i of new Set(segments.flat()))if(joints[i])dot(joints[i],3.4,'#f7ffea');
    }
    if($(full?'trace':'homePath').checked){
      let pen=false;
      ctx.beginPath();
      for(let i=t?Insights.near(data,t[0]):0;i<=index;i++){
        const p=pos(data.frames[i][1]?.[0]);
        if(p){if(pen)ctx.lineTo(...p);else ctx.moveTo(...p);}
        pen=!!p;
      }
      stroke('#133653aa',4);stroke('#70e4ff',2);
      const head=pos(pose?.[0]);if(head)dot(head,4.5,'#70e4ff');
    }
  }
  function paint(){if(data)paintFrame(video,canvas,ctx,data,times(),true);}
  function animate(){
    cancelAnimationFrame(animation);paint();
    if(data&&!video.paused&&!video.ended)animation=requestAnimationFrame(animate);
  }
  video.addEventListener('play',animate);
  for(const event of ['loadeddata','seeked','pause','timeupdate'])video.addEventListener(event,paint);
  new ResizeObserver(paint).observe(video);
  $('bones').onchange=$('trace').onchange=paint;
  $('angles').innerHTML=labels.map(name=>`<div>${name}<b>—</b></div>`).join('');
  $('phases').onclick=e=>{
    const b=e.target.closest('[data-phase]');
    if(b&&events())seek(events().times[+b.dataset.phase]);
  };
  $('applyPhases').onclick=()=>{
    if(!events()||shot!==selected)return;
    if(marks().some(Number.isFinite)&&!confirm('Replace the three timing markers and clear this shot’s saved review?'))return;
    marks().splice(0,3,...events().times.slice(0,3));
    delete shot.clip.review;
    shot.timing=Lab.tempo(marks());save();showMarkers();renderLog();selectShot(shot);
    seek(marks()[2]);
  };
  $('jumpProfile').onclick=()=>$('personal').scrollIntoView({block:'center'});
  function linkResults(groups){
    if(!groups.length)return '<p>Save reviews for eight shots with the same club and view. Live shots use speed and launch. Imported shots use carry and offline distance.</p>';
    const name={ratio:'Tempo',head:'Head travel',carry:'carry',offline:'absolute miss',speed:'ball speed',launch:'launch angle'};
    return groups.map(g=>`<p><strong>${esc(g.label)} · ${g.count} paired</strong></p>`+
      (g.count<8?`<p>Add ${8-g.count} more paired reviews to show correlations.</p>`:
       g.correlations.map(c=>`<div class="line correlation"><span>${name[c.x]} vs. ${name[c.y]} · n = ${c.n}</span>
       <b>${c.r===null?'—':'r = '+fmt(c.r,2)}</b></div>`).join(''))).join('')+
      '<small>Pearson r ranges from −1 to +1. A positive value means the two tend to rise together. Dashes indicate insufficient data or variation. Associations can be noisy and do not establish cause.</small>';
  }
  function personal(){
    if(!data?.summary.usable)return;
    const v=measured(),view=$('reviewView').value;
    const hist=Insights.history([...tests,rounds],club(),view,shot.clip.id);
    hist.references=Training.references(shot.clip,view)??hist.references;
    const {baseline,score,losses}=Insights.compare(v||{},hist.references);
    const n=hist.references.length,ready=!!Lab.tempo(marks());
    const knownClub=!!Insights.canonical(club())&&Insights.canonical(club())!=='unspecified';
    const valid=!!view&&!!v&&ready&&knownClub;
    $('profileName').textContent=club()+' · '+(view||'Select your view');
    $('consistency').innerHTML=`<b>${score??'—'}</b><span> / 100</span><small>Similarity</small>`;
    const fields=[['ratio','Tempo','∶1',2],['head','Head travel','%',1],['lean','Torso lean','°',1]];
    $('baselineMetrics').innerHTML=`<table><thead><tr><th>Metric</th><th>${ready?'This swing':'Estimate'}</th><th>Median (${n})</th></tr></thead>
      <tbody>${fields.map(([k,title,u,d])=>`<tr><td>${title}</td><td>${unit(v?.[k],u,d)}</td><td>${unit(baseline[k],u,d)}</td></tr>`).join('')}</tbody></table>
      <small>Head travel is the farthest the nose moves from takeaway through impact, as a percentage of frame height. Lean is measured from vertical at takeaway.</small>`;
    const key=Object.keys(losses).sort((a,b)=>losses[b]-losses[a])[0];
    let advice='Choose three or more other solid strikes with this club, view and framing as references. The score measures similarity to your own swings.';
    if(!knownClub)advice='Add this swing with a specific club to build a personal baseline.';
    else if(!ready)advice='Check the estimated timing or set three markers manually before saving a review.';
    else if(!view)advice='Choose the camera view used for this clip to compare similar swings.';
    else if(!v)advice='Check the timing markers. The interval is too short or falls outside the analyzed frames.';
    else if(n>=3&&score==null)advice='Only one measure is available for comparison. Check that your head, shoulders and hips stay in view.';
    else if(score!=null){
      const cue={
        ratio:'Compare the transition at the top with a reference. Try three swings matching its rhythm and check dispersion.',
        head:'Check the camera framing first. Compare the blue nose paths through impact and see whether the difference repeats across three swings.',
        lean:'Pause both swings at takeaway. Check camera height, then repeat your reference setup and compare the next three shots.'
      };
      advice=score>=90?'This looks close to your reference pattern. Keep the setup fixed and check whether the next three shots also group together.':
        fields.find(f=>f[0]===key)[1]+' differs most from your baseline. '+cue[key];
    }
    $('personalCue').innerHTML='<div class="label">Practice cue</div><p>'+advice+'</p>';
    $('links').innerHTML=linkResults(hist.groups);
    $('saveReview').disabled=!valid;
    const r=shot.clip.review;
    $('reviewStatus').textContent=matchMarks(r)&&r.view===view&&r.reference===$('reference').checked?
      'Review saved'+(r.reference?' · Reference':''):valid?'Verify markers before saving.':'Choose view and confirm timing first.';
  }
  $('reviewView').onchange=$('reference').onchange=personal;
  $('saveReview').onclick=()=>{
    const v=measured();
    if(!v||!Lab.tempo(marks())||!$('reviewView').value||shot!==selected)return;
    // A paired copy keeps its own timing. Only the latest chosen reference counts.
    if($('reference').checked){
      for(const s of clipStore.keys()){
        if(s.clip?.id===shot.clip.id&&s.clip?.review)s.clip.review.reference=false;
      }
    }
    shot.clip.review={...v,view:$('reviewView').value,club:club(),reference:$('reference').checked,marks:[...marks()]};
    save();renderLog();selectShot(shot);
  };

  function present(){
    video.dispatchEvent(new Event('reviewchange'));
    const s=data.summary,e=events();
    status(`${s.tracked} / ${s.frames} frames tracked · ${s.fps} fps sampling · ${fmt(s.seconds,2)} s processed`);
    if(!s.usable){
      status('No golfer tracked consistently. Try a steady, well-lit clip with one person visible from head to feet. Manual timing is still available.');
      return;
    }
    show('layers',true);show('applyPhases',!!e);
    const names=e?e.times.map((time,i)=>`<button data-phase="${i}">${phases[i]}<b>${fmt(time,2)}s</b></button>`):[];
    $('phases').innerHTML=names.join('');
    const hit=Lab.impact(video.duration,null,data,Playback.squareTail(shot));
    if(!e&&hit){
      const jump=document.createElement('button');
      jump.textContent=hit.source+' · '+fmt(hit.time,2)+' s';
      jump.onclick=()=>seek(hit.time);
      $('phases').append(jump);
    }
    $('phaseHelp').textContent=e?
      `Estimated tempo ${fmt(e.ratio,2)}∶1. Tap a phase to check it. Impact is estimated from hand movement. Adjust the markers below as needed.`:
      hit?'Approximate impact only. Compare can sync from this estimate. Mark all three phases for tempo.':
      'No clear full swing detected. Set the three markers below manually.';
    const r=shot.clip.review;
    const group=tests.find(t=>t.videoOnly&&t.shots.some(s=>s.clip?.id===shot.clip.id));
    $('reviewView').value=r?.view||(views.includes(group?.cue)?group.cue:'');
    $('reference').checked=Training.pick(shot.clip);
    profileVisible(true);personal();animate();
  }
  function dashboard(d){
    show('benchSection',d.enabled);
    if(!d.enabled){
      $('health').innerHTML='<p>Local analysis is off. Start Docker with the compose.ai.yaml override to analyze saved swings.</p>';
      $('perf').replaceChildren();return;
    }
    const stats=d.stats,jobs=Object.values(d.jobs);
    const count=state=>jobs.filter(j=>j.status===state).length;
    $('health').innerHTML=`<p><strong class="${d.online?'connected':'error'}">${d.online?'● Online':'Worker offline or starting'}</strong>
      · ${count('running')} active · ${count('queued')} queued · ${count('ready')} done · ${count('failed')} failed</p>`;
    const recent=jobs.find(j=>j.summary)?.summary;
    const metric=(name,value)=>`<div class="metric"><small>${name}</small><b>${value}</b></div>`;
    $('perf').innerHTML=`<p>${esc(stats.cpu||'Waiting for hardware details')}</p><div class="metrics">
      ${metric('Worker memory',d.online?unit(stats.rssMiB,' MiB',0):'—')}
      ${metric('CPU cores in use',d.online?fmt(stats.cores,2):'—')}
      ${metric('Last clip',unit(recent?.seconds,' s',2))}
      ${metric('Processing rate',unit(recent?.throughput,' fps'))}</div>
      <small>MediaPipe ${esc(stats.mediaPipe)} · OpenVINO ${esc(stats.openvino)} · Offline worker</small>`;
    $('benchmark').disabled=!!d.benchmarkPending||!d.online;
    $('benchmark').textContent=d.benchmarkPending?'Benchmark queued or running…':'Run benchmark';
    $('benchResults').innerHTML=Object.entries(stats.devices||{}).map(([dev,name])=>{
      const b=d.benchmark[dev];
      return `<div class="bench"><b>${esc(dev)}</b> ${esc(name)}
        <div>${!b?'No result yet':b.error?esc(b.error):`${fmt(b.medianMs,2)} ms median · ${fmt(b.p95Ms,2)} ms p95`}</div></div>`;
    }).join('')+(Object.keys(stats.devices||{}).some(k=>k.startsWith('GPU'))?'':'<small>No OpenVINO GPU detected. CPU analysis works without one.</small>');
  }
  async function api(path,post=false){
    const res=await fetch(library.api(path),post?{method:'POST',headers:{'X-Rangebook':'local'}}:{});
    if(!res.ok)throw Error('Local analysis request failed. Check the Docker services.');
    return res.json();
  }
  async function refresh(){
    const mine=++serial;
    clearTimeout(timer);
    const cid=shot?.clip?.id;
    if(!engine.open&&(!cid||data))return;
    let retry=false;
    try{
      // The library transaction creates the clip's job. Avoid racing a new upload.
      if(cid&&!data)await library.whenSaved();
      if(mine!==serial)return;
      const d=await api('engine');
      if(mine!==serial)return;
      if(engine.open){dashboard(d);$('engineError').textContent='';}
      if(!cid||data)return;
      const job=d.jobs[cid];
      show('analysisBox',d.enabled||job?.status==='ready');
      show('analyze',false);
      if(job?.status==='ready'){
        const result=await api('analysis/'+cid);
        if(mine!==serial)return;
        if(result.status!=='ready'){retry=true;return;}
        data=result;present();
      }else if(!d.enabled)return;
      else if(!d.online){status('Waiting for the local worker. Check Engine for details.');retry=true;}
      else if(!job||job.status==='failed'){
        status(job?.error||'Analyze a saved clip up to 24 seconds long.');
        show('analyze',true);
        $('analyze').textContent=job?'Retry analysis':'Analyze swing';
      }else{
        retry=true;
        status(job.status==='running'?`Tracking movement · ${job.progress}%`:'Queued for local analysis…');
      }
    }catch(e){
      if(mine!==serial)return;
      if(engine.open)$('engineError').textContent=e.message;
      if(!data&&cid){show('analysisBox',true);status('Waiting for the analysis service…');retry=true;}
      console.error(e);
    }finally{
      if(mine===serial&&(engine.open||retry))timer=setTimeout(refresh,retry?1200:2400);
    }
  }
  function select(s){
    if(library.local)return;
    const next=s?.clip?s:null;
    if(next&&next===shot&&data){
      if(data.summary.usable){personal();paint();}
      return;
    }
    shot=next;data=null;cancelAnimationFrame(animation);
    canvas.width=1;
    show('analysisBox',false);show('layers',false);profileVisible(false);
    refresh();
  }
  $('analyze').onclick=async()=>{
    const before=shot;
    try{
      show('analyze',false);status('Requesting analysis…');
      await api('analysis/'+shot.clip.id,true);
      refresh();
    }catch(e){if(shot===before){status(e.message);show('analyze',true);}}
  };
  $('benchmark').onclick=async()=>{
    $('benchmark').disabled=true;
    try{await api('benchmark',true);refresh();}
    catch(e){$('engineError').textContent=e.message;$('benchmark').disabled=false;}
  };
  for(const id of ['engineBtn','engineLink','engineFoot']){
    show(id,!library.local);
    $(id).onclick=()=>{engine.showModal();refresh();};
  }
  return {select,paintFrame,get data(){return data;}};
})();

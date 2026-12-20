"use strict";
const Training=(()=>{
  const root=$('training'),body=$('trainBody'),box=$('trainingBox'),form=$('trainingForm');
  const tabs=['Today','Drills & games','Dispersion','Bag & wedges','Consistency','Results'];
  const days=['','Mon','Tue','Wed','Thu','Fri','Sat','Sun'];
  let data,tab=0,timer,writing=false,generation=0,filter='',selectedPoint='',zoom=false,historyId='',limit=30;
  const lb=s=>`<div class="label">${esc(s)}</div>`;
  const btn=(act,name,value='',css='')=>`<button type="button" class="${css}" data-do="${act}" data-id="${esc(value)}">${esc(name)}</button>`;
  const hdr=(label,action='')=>`<div class="line"><h2>${esc(label)}</h2>${action}</div>`;
  const empty=label=>`<p class="trainEmpty">${esc(label)}</p>`;
  const date=at=>at?new Date(at*1000).toLocaleDateString(undefined,{month:'short',day:'numeric'}):'';
  const score=n=>n==null?'—':n+'/100';
  const drill=id=>data.drills.find(d=>d.id===id);
  const start=(id,label)=>data.active?btn('tab','Resume session',0):btn('start',label||'Start',id,'primary');
  const clipButton=p=>p?.clip?btn('clip','Replay ↗',p.clip,'link'):'';
  const select=(name,label,options,v)=>`<label>${esc(label)}<select name="${name}">${options.map(o=>{
    const [id,text]=Array.isArray(o)?o:[o,o];
    return `<option value="${esc(id)}" ${String(v)===String(id)?'selected':''}>${esc(text)}</option>`;
  }).join('')}</select></label>`;
  const clubs=()=>data.clubs.map(c=>[c.code,c.name]);
  const wedgeClubs=()=>clubs().filter(c=>['PW','GW','SW','LW'].includes(c[0]));
  const input=(name,label,v,min,max,optional=false)=>`<label>${label}<input name="${name}" type="number" min="${min}" max="${max}" step="${['targetYd','days','minutes'].includes(name)?1:'any'}" value="${esc(v)}" ${optional?'':'required'}></label>`;
  const textField=(name,label,v,n=100)=>`<label>${label}<input name="${name}" maxlength="${n}" value="${esc(v)}"></label>`;
  const error=message=>$('trainMessage').textContent=message;
  async function api(action=null,path='training'){
    const r=await fetch(library.api(path),{redirect:'error',signal:AbortSignal.timeout(15000),
      ...(action?{method:'POST',headers:{'X-Rangebook':'local','Content-Type':'application/json'},body:JSON.stringify(action)}:{})});
    const response=await r.json();
    if(!r.ok)throw Error(response.error||'Training unavailable.');
    return response;
  }
  function publish(next){
    const previous=data?.active;
    data=next;
    if(previous&&!data.active&&data.history.some(r=>r.id===previous.id)){
      tab=5;historyId=previous.id;
    }
    const s=data.active;
    show('trainingLive',!!s&&mode!=='train');
    $('trainingLive').textContent=s?[s.name,s.count+' / '+s.total,s.step.mode==='gap'?s.step.club:s.step.target+' yd',s.step.title,'Resume →'].join('   ·   '):'';
    error('');Station.update(data);
    if(mode==='train')render();
  }
  async function refresh(force=false){
    if(library.local||writing)return;
    const run=++generation;
    clearTimeout(timer);
    try{
      if(!force&&data){
        const change=await api(null,'training/pulse');
        if(run!==generation||change.seq===data.seq)return;
      }
      const next=await api();
      if(run===generation)publish(next);
    }catch(e){if(run===generation)error('Training disconnected. Retrying… '+e.message);}
    finally{
      if(run===generation)timer=setTimeout(()=>refresh(),document.hidden?15000:$('station').open?1200:mode==='train'||data?.active?2200:9500);
    }
  }
  async function write(action){
    if(writing)return;
    writing=true;generation++;clearTimeout(timer);
    $('trainingSave').disabled=true;
    try{
      const result=await api(action);
      if(box.open)box.close();
      if(action.op==='start')tab=0;
      publish(result);
    }catch(e){
      const msg=e.message+' Check the current session before retrying.';
      if(box.open)$('trainingError').textContent=msg;else error(msg);
    }finally{
      writing=false;$('trainingSave').disabled=false;
      timer=setTimeout(()=>refresh(true),1600);
    }
  }
  function dialog(title,html,save,build){
    $('trainingTitle').textContent=title;
    $('trainingFields').innerHTML=html;
    $('trainingError').textContent='';
    $('trainingSave').textContent=save;
    form.onsubmit=e=>{e.preventDefault();write(build(Object.fromEntries(new FormData(form))));};
    box.showModal();
  }
  function profile(){
    const p=data.profile;
    dialog('Training profile',select('goal','Main goal',data.goals,p.goal)+
      textField('focus','What are you working on?',p.focus)+textField('cue','One swing thought',p.cue)+
      `<div class="pair">${input('days','Days per week',p.days,1,7)}${input('minutes','Minutes per day',p.minutes,10,90)}
      ${input('handicap','Handicap (optional)',p.handicap,-10,54,true)}${input('target','Goal handicap',p.target,-10,54,true)}</div>
      <p>Shared across your devices. Choose whether to include this profile in each AI preview.</p>`,'Save profile',
      v=>({op:'profile',profile:{...v,days:+v.days,minutes:+v.minutes,handicap:v.handicap===''?null:+v.handicap,target:v.target===''?null:+v.target}}));
  }
  function configure(id,club='',length='Full'){
    const d=drill(id),w=id==='wedge';
    const fields=d.custom?select('club','Club',w?wedgeClubs():clubs(),club||d.club)+
      (w?select('length','Swing length',data.lengths,length):'')+
      (id==='gapping'?'':input('targetYd',id==='driver'?'Minimum carry (yd)':'Target carry (yd)',d.target,1,400)):'';
    dialog(d.name,`<p>${esc(d.description)} · ${d.count} shots</p>${fields}
      <p>New full launch monitor shots for ${esc(library.golfer.name)} count automatically. ${
        w||id==='gapping'?'Use the same club on your monitor. ':''}${id==='nine'?'This game needs spin and launch readings.':'Without a monitor, enter carry and offline distance.'}</p>`,
      'Start session',v=>({op:'start',drill:id,...(d.custom?{club:v.club,target:v.targetYd?+v.targetYd:undefined,length:v.length}:{} )}));
  }
  function enter(){
    const s=data.active,t=s.step;
    const bytes=crypto.getRandomValues(new Uint8Array(16));
    const token=Array.from(bytes,b=>b.toString(16).padStart(2,'0')).join('');
    dialog('Enter shot '+(s.count+1),`<p>${esc(t.title)} · ${t.mode==='gap'?esc(t.club):t.target+' yd target'}</p>`+
      select('club','Actual club',clubs(),t.club||s.points.at(-1)?.club||'7I')+
      `<div class="pair">${input('carry','Carry (yd)','',0,450)}${input('side','Offline (yd)',0,-250,250)}</div>
      <p>Left is negative. Right is positive. Skip manual entry for shots that will sync from Square.</p>`,
      'Score shot',v=>({op:'manual',token,session:s.id,index:s.count,club:v.club,carry:+v.carry,side:+v.side}));
  }
  function equipment(key){
    const c=data.bag.find(r=>r.code===key);
    const available=clubs().filter(([id])=>c?key===id:!data.bag.some(r=>r.code===id));
    dialog(c?'Edit club':'Add a club',select('club','Club slot',available,key)+textField('label','Equipment name',c?.label||'',60)+
      input('loft','Loft (degrees)',c?.loft,0,75,true)+'<p>Readings follow the club slot. Removing a club keeps your shots.</p>'+
      (c?btn('remove','Remove from bag',key,'link'):''),
      'Save club',v=>({op:'bag',club:v.club,label:v.label,loft:v.loft===''?null:+v.loft}));
  }
  function weekly(){
    return `<article class="panel week">${hdr('This week',btn('profile','Edit plan','','link'))}
    ${data.plan.map(d=>`<div class="planRow"><span>${days[d.day]}</span><div><h3>${d.done?'✓ ':''}${esc(d.title)} · ${d.minutes} min</h3>
      <p>${esc(d.why)}</p></div>${start(d.drill,d.done?'Repeat':'Start')}</div>`).join('')}</article>`;
  }
  function recent(s){
    return `<div class="planRow"><span>${date(s.created)}</span><div><h3>${esc(s.name)} · ${score(s.score)}</h3>
       <small>${s.status==='ended'?'Ended early · ':''}${s.count} shots · ${esc(s.summary)}</small></div>${btn('detail','View',s.id)}</div>`;
  }
  function blocks(s){
    return s.blocks.map(b=>`<div class="blockRow"><span>${esc(b.title)}</span><progress max="${b.total}" value="${b.count}"></progress>
      <small>${b.count}/${b.total} · ${score(b.score)}</small></div>`).join('');
  }
  function point(p){
    return `<div class="trainShot"><div>${lb(p.club+' · '+(p.estimated?'Estimated':'Entered'))}
      <b>${ShotRange.yd(p.carry)}</b> · ${lr(p.side,' yd')}<p>${esc(p.shape)}${p.speed!=null?' · '+fmt(p.speed)+' mph':''}${p.axis!=null?' · '+lr(p.axis,'°')+' axis':''}
      ${p.score!=null?' · '+score(p.score):''}</p></div>${clipButton(p)}</div>`;
  }
  function today(){
    const s=data.active,p=data.profile;
    if(s){
      const last=s.points.at(-1),step=s.step;
      return `<div class="trainGrid"><div class="trainStack"><article class="trainHero">
        ${lb(s.name+' · Shot '+(s.count+1)+' of '+s.total)}
        <h2>${step.mode==='gap'?'Stock carry':step.target+' yd'} · ${esc(step.club||'Any club')}</h2>
        <h3>${esc(step.title)}</h3><p>${esc(step.tip)}</p>
        <progress value="${s.count}" max="${s.total}"></progress>
        <p>${esc(s.summary)} · ${score(s.score)}</p>
        <div class="actions">${btn('live',$('sessionBar').hidden?'Connect live':'Live setup','','primary')}
        ${s.drill==='nine'?'':btn('manual','Enter shot')}${btn('end','End session',s.id,'link')}</div></article>
        <article class="panel">${hdr('Last shot',btn('station','▷ Open station','','link'))}
        ${last?point(last):empty('Use Square on the phone or connect a monitor on this laptop.')}${blocks(s)}
        <p>${esc(p.cue)}</p></article></div>
        <article class="panel">${hdr('Landing pattern',btn('zoom',zoom?'Full range':'Zoom target','','link'))}
        ${ShotRange.chart(s.points,step,selectedPoint,zoom)}${ShotRange.stats(s.points)}
        <small>Yards · Selected shot in yellow · Launch-based positions are estimates</small></article></div>`;
    }
    const next=data.plan.find(d=>!d.done)||data.plan[0];
    return `<div class="trainGrid"><div class="trainStack"><article class="trainHero scenic">
      ${lb('Your next session · '+next.minutes+' min')}<h2>${esc(next.title)}</h2>
      <p>${esc(drill(next.drill).description)}</p><div class="actions">${start(next.drill,'Set up session →') }
      ${btn('tab','All drills & games',1,'link')}</div></article>
      <article class="panel">${hdr('Training goal',btn('profile','Edit','','link'))}
      <h3>${esc(p.goal)}</h3><p>${esc(p.focus||'Set a focus for your next session.')}</p>
      ${p.cue?`<p class="swingCue">${esc(p.cue)}</p>`:''}
      <small>${p.days} days per week · ${p.minutes} minutes each</small></article></div>
      <div class="trainStack">${weekly()}<article class="panel">${hdr('Recent results',btn('tab','See all',5,'link'))}
      ${data.history.slice(0,2).map(recent).join('')||empty('Start the 30-shot Combine for a benchmark across your bag.') }
      ${!data.history.length?start('combine','Rangebook Combine'):''}</article></div></div>`;
  }
  function catalog(){
    return ['Practice','Game','Assessment'].map((type,i)=>`<section class="trainShelf">
      <h2>${['Guided practice','Training games','Skills assessment'][i]}</h2>
      <div class="drillGrid">${data.drills.filter(d=>d.type===type).map(d=>`<article class="panel">
        ${lb(d.count+' shots'+(d.club?' · '+d.club:''))}<h3>${esc(d.name)}</h3><p>${esc(d.description)}</p>
        ${start(d.id,d.custom?'Set up':'Play →')}</article>`).join('')}</div></section>`).join('');
  }
  function table(headers,rows){
    return `<div class="trainingTable"><table><thead><tr>${headers.map(h=>'<th>'+esc(h)+'</th>').join('')}</tr></thead>
      <tbody>${rows.map(row=>'<tr>'+row.map(c=>'<td>'+c+'</td>').join('')+'</tr>').join('')}</tbody></table></div>`;
  }
  function bag(){
    const setup=(code,l)=>btn('matrix',data.matrix.find(r=>r.club===code&&r.length===l)?.carry+' yd',code+'|'+l);
    return `<div class="trainGrid"><article class="panel">
      ${hdr('My bag',data.bag.length<data.clubs.length?btn('add','+ Add club'):'')}
      <p>Median carry from up to 30 recent stock shots per club. Gap to the next longer club after five readings.</p>
      ${table(['Club','Carry','Gap','Shots','Check'],data.bag.slice().sort((a,b)=>(b.carry??-1)-(a.carry??-1)).map(c=>[
        btn('club',c.code+' · '+c.label,c.code,'link')+(c.loft!=null?' '+c.loft+'°':''),
        c.n?`<strong>${c.estimated?'≈ ':''}${c.carry} yd</strong><small>${c.low}–${c.high} yd</small>`:'—',
        c.gap!=null?c.gap+' yd':'—',c.n,btn('gap',c.flag||'Retest',c.code)]))}
        <small>≈ includes estimated distances. A gap below 7 yd or over 20 yd suggests a retest.</small>
      </article><div class="trainStack"><article class="panel">${hdr('Wedge matrix')}
        <p>Choose a cell to calibrate that shot. Use five balls and a repeatable backswing length.</p>
        ${table(['Length',...wedgeClubs().map(([c])=>c)],data.lengths.map(l=>[esc(l),...wedgeClubs().map(([c])=>{
          const item=data.matrix.find(m=>m.club===c&&m.length===l);
          return item?setup(c,l)+'<small>'+item.n+' shots</small>':btn('matrix','+',c+'|'+l);
        })]))}<small>Median carry in yards · Includes monitor estimates. Only wedge matrix sessions count.</small></article>
        <article class="panel">${hdr('Distance check')}<p>Hit five normal shots with one club. A tighter group gives you a higher consistency score for carry.</p>
        ${start('gapping','Calibrate a club')}</article></div></div>`;
  }
  function dispersion(){
    const rows=data.points.filter(p=>!filter||p.club===filter).slice(0,limit);
    const pick=rows.find(p=>p.id===selectedPoint)||rows[0];
    const counts=new Map();
    for(const p of rows)counts.set(p.shape,(counts.get(p.shape)||0)+1);
    return `<div class="trainGrid"><article class="panel">${hdr('Shot dispersion',btn('zoom',zoom?'Full range':'Zoom group','','link'))}
      <div class="actions">${select('clubFilter','Club',[['','All clubs'],...clubs()],filter)}
      ${select('pointLimit','Shots',[10,30,60,100,300],limit)}</div>
      ${ShotRange.chart(rows,pick?.target?pick:null,selectedPoint,zoom)}${ShotRange.stats(rows)}
      <small>Yards from aim · Dashed ellipse shows one standard deviation. The yellow line illustrates the selected shot. Monitor landing positions are estimates.</small>
      </article><article class="panel">${hdr('Shot breakdown')}
      ${pick?point(pick):empty('Complete a drill or connect Square to see landing positions.')}
      <div class="shapeRow">${[...counts].map(([k,n])=>`<span>${esc(k)} · ${Math.round(n*100/rows.length)}%</span>`).join('')}</div>
      ${table(['Shot','Carry','Offline','Shape'],rows.map((p,i)=>[btn('point',(p===pick?'● ':'')+'#'+(rows.length-i)+' '+p.club,p.id,'link'),
        (p.estimated?'≈ ':'')+p.carry,lr(p.side,' yd'),esc(p.shape)]))}</article></div>`;
  }
  function consistency(){
    return `<div class="panel">${hdr('Swing consistency')}
      <p>Choose three or more solid reference swings with the same club, hand, camera view and framing. Each replay is compared with the other references. Scores measure repeatability. A consistent motion can still need work.</p>
      <p>We need at least two usable measurements. If timing is missing, open the replay to mark takeaway, top and impact.</p></div>
      <div class="drillGrid">${data.scores.map(s=>`<article class="panel">
        ${lb([date(s.added/1000),s.club,s.view,s.hand].filter(Boolean).join(' · '))}
        <h2>${score(s.score)} <small>${s.n} other references</small></h2>
        ${s.metrics.length?table(['Metric','Swing','Median'],s.metrics.map(m=>[esc(m.name),m.value+m.unit,m.baseline??'—'])):empty('Waiting for reliable tracking and timing.')}
        <div class="actions">${clipButton(s)}${s.metrics.length>=2||s.reference?btn('reference',s.reference?'★ Reference':'☆ Set reference',s.clip,s.reference?'primary':''):''}</div>
      </article>`).join('')||empty('Save a face-on or down-the-line swing with a known club to begin.')}</div>`;
  }
  function results(){
    const s=data.history.find(r=>r.id===historyId)||data.history[0];
    return `<div class="trainGrid"><div class="trainStack"><article class="panel">
      ${hdr('Session history')}${data.history.map(recent).join('')||empty('Complete a session to see your results here.')}</article>
      <article class="panel">${hdr('Household bests')}
      ${data.leaderboard.length?table(['Challenge','Golfer','Best'],data.leaderboard.map(r=>[esc(drill(r.drill).name),esc(r.golfer),score(r.score)])):empty('Complete a game or Combine to post a score.')}</article></div>
      <article class="panel">${s?`${lb(date(s.created)+' · '+(s.status==='ended'?'Ended early':'Completed'))}
        ${hdr(s.name,start(s.drill,'Repeat'))}<h2>${score(s.score)}</h2><p>${esc(s.summary)}</p>${blocks(s)}
        ${ShotRange.chart(s.points,null,selectedPoint,zoom)}${ShotRange.stats(s.points)}
        <div class="trainingTable">${s.points.map(p=>point(p)).join('')}</div>`:
        `${hdr('Rangebook Combine')}<p>Thirty shots from short pitches through full drives. Repeat the same test to compare scores.</p>${start('combine','Begin Combine')}`}</article></div>`;
  }
  function render(){
    $('trainingName').textContent=library.golfer.name+' · '+data.profile.goal;
    $('trainTabs').innerHTML=tabs.map((label,i)=>`<button data-do="tab" data-id="${i}" aria-pressed="${tab===i}">${label}</button>`).join('');
    const scroll=body.querySelector('.trainingTable')?.scrollTop;
    body.innerHTML=[today,catalog,dispersion,bag,consistency,results][tab]();
    if(scroll&&body.querySelector('.trainingTable'))body.querySelector('.trainingTable').scrollTop=scroll;
  }
  async function replay(id){
    const s=[...clipStore.keys()].find(t=>t.clip?.id===id);
    if(s){openSwing(s);return;}
    await library.whenSaved();
    if(library.unsaved||!$('sessionBar').hidden){
      Station.open(data);Station.play(id);return;
    }
    sessionStorage.setItem('replay-training',id);location.reload();
  }
  function action(e){
    const link=e.target.closest('[data-shot],[data-do]');
    if(!link||!data)return;
    const {do:act,id,shot}=link.dataset;
    if(shot!=null||act==='point'){selectedPoint=shot??id;render();return;}
    switch(act){
      case 'tab':tab=+id;selectedPoint='';render();break;
      case 'start':configure(id);break;
      case 'profile':profile();break;
      case 'live':$('liveBtn').click();break;
      case 'manual':enter();break;
      case 'zoom':zoom=!zoom;render();break;
      case 'club':case 'add':equipment(id);break;
      case 'remove':write({op:'removeClub',club:id});break;
      case 'gap':if(data.active){tab=0;render();}else configure('gapping',id);break;
      case 'matrix':if(data.active){tab=0;render();}else configure('wedge',...id.split('|'));break;
      case 'reference':write({op:'reference',clip:id,enabled:!data.scores.find(s=>s.clip===id).reference});break;
      case 'station':Station.open(data);refresh(true);break;
      case 'clip':replay(id);break;
      case 'detail':historyId=id;tab=5;render();break;
      case 'end':dialog('End this session?','<p>Keep the shots you have scored. An unfinished session stays off the leaderboard.</p>','End session',()=>({op:'end',session:id}));break;
    }
  }
  function setup(){
    show('trainTab',true);
    root.addEventListener('click',action);box.addEventListener('click',action);
    $('trainingCancel').onclick=()=>box.close();
    $('trainTab').onclick=()=>switchMode('train');
    $('trainingLive').onclick=()=>{tab=0;switchMode('train');};
    root.onchange=e=>{
      if(e.target.name==='clubFilter'){filter=e.target.value;selectedPoint='';render();}
      if(e.target.name==='pointLimit'){limit=+e.target.value;render();}
    };
    document.addEventListener('visibilitychange',()=>{if(!document.hidden)refresh();});
    refresh(true);
  }
  function resume(){
    const id=sessionStorage.getItem('replay-training');
    sessionStorage.removeItem('replay-training');
    if(id){
      const s=[...clipStore.keys()].find(t=>t.clip?.id===id);
      if(s)openSwing(s);
    }
  }
  function open(){
    if(data)render();else body.innerHTML=empty('Loading your sessions…');
    refresh(true);
  }
  function pick(clip){
    if(!clip)return false;
    return data?.scores.find(s=>s.clip===clip.id)?.reference??!!clip.review?.reference;
  }
  function references(clip,view){
    const current=data?.scores.find(s=>s.clip===clip.id);
    if(!current||current.view!==view)return null;
    return data.scores.filter(s=>s.reference&&s.clip!==clip.id&&s.club===current.club&&
      s.hand===current.hand&&s.view===view&&s.metrics.length>=2)
      .map(s=>Object.fromEntries(s.metrics.map(m=>[m.key,m.value])));
  }
  return {setup,open,resume,pick,references,modeChanged(){
    show('trainingLive',!!data?.active&&mode!=='train');
  }};
})();

"use strict";
const $ = id => document.getElementById(id);
const show = (id,yes) => $(id).toggleAttribute('hidden',!yes);
const esc = x => String(x??'').replace(/[&<>"']/g,c=>({'&':'&amp;','<':'&lt;','>':'&gt;','"':'&quot;',"'":'&#39;'}[c]));
const fmt = (n,d=1) => Number.isFinite(n)?n.toFixed(d):'—';
const lr = (n,u='') => Number.isFinite(n)?fmt(Math.abs(n))+u+(n<0?' L':n>0?' R':''):'—';
const ratio = a => a.n?Math.round(100*a.hits/a.n)+'%':'—';
const option=(v,t)=>`<option value="${esc(v)}">${esc(t)}</option>`;
const values=(arr,f)=>Array.from(new Set(arr.map(f)));
const clubName = c=>({DR:'Driver',W3:'3 wood',H3:'3 hybrid',LW:'Lob wedge',SW:'Sand wedge',GW:'Gap wedge',PW:'Pitching wedge'}[c] || (/^I\d$/.test(c)?c[1]+' iron':c));
const clipStore=new Map();
let rounds=JSON.parse($('seed').textContent), tests=[], current, shots=[], selected, mode, editing, activeClip;
const targetLabel=t=>t.videoOnly?t.cue:t.target==null?'±'+t.radius+' yd fairway':t.target+' yd target';
const saveLabel=library.local?'Saved in this browser. Clips are temporary.':'Practice saved locally · SQLite';

const sample={id:'sample',club:'7 iron',date:'Sample',target:150,radius:10,cue:'Shorter backswing',source:'Synthetic shots',notes:'',
  shots:[[150,13],[146,3],[139,-7],[157,2],[156,2],[154,-5],[143,16],[151,-8],[145,-4],[141,9],[163,6],[148,6],[148,8],[156,-3],[154,-11],[144,0],[160,12],[153,1],[144,2],[159,8]].map(([carry,side],i)=>({carry,side,group:i%2?'B':'A'}))};
function warn(text=''){$('warning').textContent=text;show('warning',!!text);}
function save(){
  library.save(tests,rounds);
  $('saver').textContent=saveLabel;
}
async function boot(){
  document.body.inert=true;
  try{
    const data=await library.open();
    tests=data.tests;
    if(data.rounds)rounds=data.rounds;
    for(const group of [...tests,rounds])group?.shots.forEach(library.restore);
    $('location').textContent=library.local?'Portable report · No cloud':library.coach?'Local library · Optional AI review':'Local library · No cloud';
  }catch(e){
    warn(library.local?'Browser history unavailable. Export tests before closing.':e.message);
    if(!library.local)return;
  }
  document.body.inert=false;
  show('roundTab',!!rounds);
  if(rounds)showRounds();
  if(library.local){if(!rounds)switchMode('test');}
  else {
    Dashboard.setup();
    Training.setup();
    switchMode(sessionStorage.getItem('open-phone-swings')?'swings':'home');
    sessionStorage.removeItem('open-phone-swings');
    Training.resume();
  }
}
function showRounds(){
  const courses=values(rounds.shots,Rounds.roundId);
  $('course').innerHTML=option('','All sessions · '+courses.length)+courses.map(c=>option(c,c)).join('');
  const clubs=values(rounds.shots,s=>s.club);
  $('club').innerHTML=option('','All clubs')+clubs.map(c=>option(c,clubName(c))).join('');
  $('club').value=clubs.includes('DR')?'DR':'';
  switchMode('course');
}
function switchMode(next,session){
  if(next==='course'&&!rounds)return;
  mode=next;
  show('home',mode==='home');
  show('training',mode==='train');
  Training.modeChanged();
  $('trainTab').setAttribute('aria-pressed',mode==='train');
  $('homeTab').setAttribute('aria-pressed',mode==='home');
  Dashboard.stop();
  const course=mode==='course', test=mode==='test';
  for(const [id,flag] of Object.entries({roundTab:course,testTab:test,logTab:mode==='log',swingsTab:mode==='swings'})) $(id).setAttribute('aria-pressed',flag);
  for(const id of ['course','club','tolerance'])show(id,course);
  for(const id of ['session','addBtn','journalNote'])show(id,test);
  show('journal',mode==='log');show('work',course||test);show('swings',mode==='swings');
  if(mode==='swings'){$('clip').pause();renderGallery();return;}
  $('gallery').replaceChildren();
  if(mode==='home'){video.pause();Dashboard.render();return;}
  if(mode==='train'){video.pause();Training.open();return;}
  if(mode==='log'){renderTrends();renderJournal();$('clip').pause();return;}
  if(test){
    current=session??current??tests[0]??sample;
    const sessions=[...tests,sample];
    if(!sessions.includes(current))sessions.unshift(current);
    $('session').innerHTML=sessions.map(t=>option(t.id,t.date+' · '+t.club+' · '+t.cue+(t.phoneSession?' · '+t.source:''))).join('');
    $('session').value=current.id;
    $('notes').value=current.notes;
    $('saver').textContent=current===sample?'Sample changes last until reload.':saveLabel;
  }
  $('storageNote').textContent=(library.local||(test&&current===sample)?'Clips last until reload. ':'Clips and markers save to this local library. Limit 256 MB. ')+'Use real-time footage for timing.';
  selected=null;
  render();
}
function render(){
  const history=mode==='course';
  if(history){
    const course=$('course').value,club=$('club').value;
    shots=rounds.shots.filter(s=>(!course||course===Rounds.roundId(s))&&(!club||club===s.club));
    const all=Rounds.stats(rounds.shots);
    $('eyebrow').textContent=`GSPro  /  PlayerShots   ·   ${all.n} shots   ·   ${all.rounds} sessions   ·   ${all.clubs} clubs`;
    $('title').textContent=(club?clubName(club):'All clubs')+' review';
    $('subtitle').textContent=(course || (values(rounds.shots,s=>s.round.split(' (')[0]).length===1?rounds.shots[0].round.split(' (')[0]:'All dates'))+'  ·  '+shots.length+' shots selected';
    renderCourseStats(all);
    $('mapHeading').textContent='Carry vs. offline';
    $('legend').innerHTML='<span>Started right</span><span class="blue">Started left</span><span class="white">Straight or unknown</span>';
  }else{
    shots=current.shots;
    $('eyebrow').textContent=current===sample?'Practice lab  /  Interactive sample':'Practice lab  /  '+current.date+'  ·  '+current.source;
    $('title').textContent=current.club+' · '+targetLabel(current);
    $('subtitle').textContent='One change to test — '+current.cue;
    renderTestStats();
    $('mapHeading').textContent=current.target==null?'Fairway dispersion':'Target dispersion';
    $('legend').innerHTML=`<span>Stock swing</span><span class="blue">With change</span> · ${current.target==null?'±'+current.radius+' yd':current.radius+' yd radius'}`;
  }
  const filmOnly=!history&&current.videoOnly;
  $('logHeading').textContent=filmOnly?'Swing log':'Shot log';
  show('addBtn',!history&&!filmOnly);
  show('retest',history?!!$('club').value:!filmOnly);
  document.querySelector('.map').parentElement.hidden=!!filmOnly;
  show('quality',!filmOnly);
  if(filmOnly)$('subtitle').textContent=current.monitor?
    'Estimated carry assumes level ground and still air. Roll is excluded.':
    shots.length+' swings · Review clips and compare timing.';
  $('retest').textContent=history?'Start a fairway test →':'Repeat this setup →';
  $('mapUnits').textContent='Yards';
  $('n').textContent=shots.length;
  if(!shots.includes(selected))selected=filmOnly?shots.at(-1):shots[0];
  show('journalNote',!history&&(!filmOnly||!!shots.length));
  renderLog();draw();selectShot(selected);
}
function renderCourseStats(all){
  const limit=+$('band').value, a=Rounds.stats(shots,limit);
  const toLeft=a.rightLeft>=a.leftRight, crossed=Math.max(a.rightLeft,a.leftRight);
  const heading = toLeft?'Started right, finished left':'Started left, finished right';
  const inside=toLeft?a.rlInside:a.lrInside;
  $('results').innerHTML=`<h2>Start line &amp; result</h2>
    <div class="big">${crossed} <span>/ ${a.pairs} shots</span></div>
    <p>${a.pairs?heading+'. '+inside+' of these finished within ±'+limit+' yd.':'No paired launch and offline readings.'}</p>
    <div class="track" aria-hidden="true"><i style="width:${a.pairs?100*crossed/a.pairs:0}%"></i></div>
    <div class="metrics">
    <div class="metric"><small>Median launch</small><b>${lr(a.medianHla,'°')}</b></div>
    <div class="metric"><small>Median offline</small><b>${lr(a.medianSide,' yd')}</b></div>
    <div class="metric"><small>Wide left / right</small><b>${a.wideLeft} / ${a.wideRight}</b></div>
    <div class="metric"><small>Within ±${limit} yd</small><b>${a.within} of ${a.sides}</b></div></div>`;
  const strong=(toLeft?a.wideLeft:a.wideRight)>0 && a.pairs>=8 && crossed/a.pairs>=0.5 && $('club').value;
  $('tipTitle').textContent=strong?'Check the wide misses':'Set a controlled baseline';
  $('tip').textContent=strong?`${toLeft?a.wideLeftStart:a.wideRightStart} of ${toLeft?a.wideLeft:a.wideRight} shots beyond ${limit} yd ${toLeft?'left':'right'} also started that way. Hit 10 at one fixed target. Compare video of a wide miss with a shot inside your window.`:'Use one club and a fixed range target for 10 shots. Include mishits. Record your intended shape before judging the result.';
  const missing=rounds.missing;
  $('qualityTitle').textContent=`Import details  ·  ${missing.length} club fields unavailable or all zero  ·  ${all.zero} zero-carry rows retained  ·  ${rounds.duplicate} duplicates  ·  ${rounds.skipped} skipped`;
  $('qualityNote').textContent='Each dot plots the exported carry and offline values. Launch is horizontal launch angle. Left and right are relative to the aim line. Intent, wind, terrain and the actual club used are unverified. These shots do not count toward fixed-target tests. '+(missing.length?'No usable readings for '+missing.join(', ')+'.':'');
}
function renderTestStats(){
  const a=Lab.summarize(current,'A'),b=Lab.summarize(current,'B');
  $('results').innerHTML=`<h2>How did the change play?</h2><table>
   <thead><tr><th>Results</th><th>A · Stock</th><th>B · Change</th></tr></thead>
   <tbody><tr><th>Inside target</th><td>${a.hits} / ${a.n}</td><td>${b.hits} / ${b.n}</td></tr>
   <tr><th>Hit rate</th><td>${ratio(a)}</td><td>${ratio(b)}</td></tr>
   <tr><th>Median miss</th><td>${fmt(a.miss)} yd</td><td>${fmt(b.miss)} yd</td></tr>
   <tr><th>Median carry</th><td>${fmt(a.carry)} yd</td><td>${fmt(b.carry)} yd</td></tr></tbody></table>`;
  const [title,tip]=Lab.advice(current);
  $('tipTitle').textContent=title;$('tip').textContent=tip;
  $('qualityTitle').textContent='How it works  ·  '+(a.n+b.n)+' measured shots  ·  '+(shots.length-a.n-b.n)+' video-only entries';
  $('qualityNote').textContent=current.target==null?'Only left and right distance count. Shots on the boundary count as hits. Watch carry separately to check for a distance trade-off.':'Distance from target is approximated using carry difference and offline distance as perpendicular axes. Only use comparable range measurements. The radius includes the boundary. A single test cannot establish cause. Select Edit to tag a shot A or B.';
}
function draw(){
  const history=mode==='course', data=shots.filter(Lab.measured);
  const plot=$('plot');
  if(!data.length){plot.innerHTML='<text x="300" y="175" text-anchor="middle">No measured shots in this view</text>';return;}
  const cx=313, cy=157;
  const lane=history||current.target==null;
  const band=history?+$('band').value:current.radius;
  const rangeX=Math.max(5,lane?band:0,...data.map(s=>Math.abs(s.side)));
  const rangeY=Math.max(5,...data.map(s=>Math.abs(s.carry-(lane?0:current.target))));
  const nice=n=>{const factor=10**Math.floor(Math.log10(n));return [1,1.5,2,2.5,3,4,5,6,8,10].find(v=>v*factor>=n)*factor;};
  const half=lane?nice(rangeX*1.1):nice(1.15*Math.max(rangeY,current.radius,rangeX*0.55));
  const top=lane?nice(rangeY*1.08):current.target+half, bottom=lane?0:current.target-half;
  const sx=lane?249/half:135/half, sy=270/(top-bottom);
  const x=n=>cx+n*sx,y=n=>cy+135-(n-bottom)*sy;
  let svg=lane?`<rect x="${x(-band)}" y="16" width="${2*band*sx}" height="283" rx="3" fill="#d6f87912" stroke="#d6f87966" stroke-dasharray="4 6"/>`:'';
  for(let i=-2;i<=2;i++){
    const xi=cx+i*(lane?124.5:120), yi=cy+i*67.5;
    svg+=`<path d="M${xi} 16V299" stroke="${i?'#ffffff21':'#ffffff88'}" stroke-dasharray="${i?'3 5':'6 4'}"/>
      <path d="M55 ${yi}H571" stroke="#ffffff25" stroke-dasharray="3 5"/>
      <text x="${xi}" y="324" text-anchor="middle">${i?+(Math.abs(xi-cx)/sx).toFixed(1)+(i<0?' L':' R'):'Aim'}</text>
      <text x="44" y="${yi+5}" text-anchor="end">${+((top+bottom)/2-i*(top-bottom)/4).toFixed(1)}</text>`;
  }
  if(!lane)svg+=`<circle cx="${cx}" cy="${cy}" r="${current.radius*sx}" stroke="#dcff80" stroke-dasharray="5 5" fill="#c7fa7122"/><path d="M313 157V124l22 7-22 6" stroke="#f8ffda" stroke-width="1.5" fill="#f8ffda"/>`;
  shots.forEach((s,i)=>{
    if(!Lab.measured(s))return;
    const blue=history?s.hla<0:s.group==='B', color=blue?'#8dd4ff':history&&!s.hla?'#ffffff':'#d6f879';
    svg+=`<g class="pt" tabindex="0" role="button" data-i="${i}" transform="translate(${x(s.side)} ${y(s.carry)})" aria-label="Shot ${i+1}, carry ${fmt(s.carry)}, offline ${lr(s.side)}"><title>Shot ${i+1} · ${fmt(s.carry)} yd · ${lr(s.side)}</title><circle class="halo" r="11" fill="transparent"/>
     ${blue?`<rect width="11" height="11" x="-5.5" y="-5.5" transform="rotate(45)" fill="${color}" stroke="#123b32" stroke-width="1.5"/>`:`<circle r="6.3" fill="${color}" stroke="#123b32" stroke-width="1.5"/>`}</g>`;
  });
  plot.innerHTML=svg;
}

function renderLog(){
  const history=mode==='course';
  if(!history&&current.monitor){
    $('cols').innerHTML='<tr><th>Shot</th><th>Ball mph</th><th>Launch</th><th>Start</th><th>Spin rpm</th><th>Spin axis</th><th>Est. carry</th></tr>';
    $('rows').innerHTML=shots.map((s,i)=>{
      const m=s.monitor;
      const carry=Lab.carryYards(m);
      const axis=Number.isFinite(m.axis)?(m.axis>0?'+':'')+fmt(m.axis)+'°':'—';
      return `<tr data-i="${i}"><td><button class="link">#${i+1} ${esc(s.savedAt)} ${s.clip?'▷':''}</button></td>
        <td>${fmt(m.speed/.44704)}</td><td>${fmt(m.vla)}°</td><td>${lr(m.hla,'°')}</td><td>${fmt(m.spin,0)}</td><td>${axis}</td>
        <td><b>${carry===null?'—':carry+' yd'}</b></td></tr>`;
    }).reverse().join('');
    return;
  }
  if(!history&&current.videoOnly){
    $('cols').innerHTML='<tr><th>Swing</th><th>Tempo</th><th>Head travel</th><th>Review</th></tr>';
    $('rows').innerHTML=shots.map((s,i)=>{
      const r=s.clip?.review;
      return `<tr data-i="${i}"><td><button class="link">#${i+1} ${esc(s.savedAt)} ▷</button></td>
        <td>${s.timing?fmt(s.timing.ratio,2)+'∶1':'—'}</td>
        <td>${Number.isFinite(r?.head)?fmt(r.head)+'%':'—'}</td>
        <td>${r?.reference?'Reference':r?'Saved':'—'}</td></tr>`;
    }).reverse().join('');
    return;
  }
  $('cols').innerHTML='<tr>'+(history?['Shot time','Hole','Club','Carry','Offline','Start']:['Shot','Group','Carry','Offline','Miss','Tag']).map(t=>'<th>'+t+'</th>').join('')+'</tr>';
  $('rows').innerHTML=shots.map((s,i)=>{
    const id=history?(s.time.slice(0,8)||'#'+(i+1)):'#'+(i+1);
    const tds=history?[s.hole,esc(s.club),fmt(s.carry),lr(s.side),lr(s.hla,'°')]:[esc(s.group),fmt(s.carry),lr(s.side),Lab.measured(s)?fmt(Lab.miss(s,current.target)):'—','<button class="link edit">Edit</button>'];
    return `<tr data-i="${i}"><td><button class="link">${id}${clipStore.has(s)?' ▷':''}</button></td>${tds.map(t=>'<td>'+(t??'—')+'</td>').join('')}</tr>`;
  }).join('');
}
function selectShot(s,scroll=false){
  selected=s;
  const i=shots.indexOf(s);
  document.querySelectorAll('[data-i].on').forEach(e=>e.classList.remove('on'));
  document.querySelectorAll(`[data-i="${i}"]`).forEach(e=>e.classList.add('on'));
  if(scroll && s){
    const row=$('rows').querySelector(`[data-i="${i}"]`),box=row.closest('.tablewrap');
    box.scrollTop=row.offsetTop-$('rows').offsetTop-box.clientHeight/2+40;
  }
  const history=mode==='course';
  const info=!s?'No shot selected':history?`${s.course} · Hole ${s.hole??'—'} · ${s.time}`:`Shot ${i+1}  ·  ${s.group==='A'?'Stock swing':current.cue}`;
  $('inspected').textContent=s && Lab.measured(s)?`${history?s.club+' · '+s.time.slice(0,8):'Shot '+(i+1)}  /  ${fmt(s.carry)} yd  /  ${lr(s.side,' yd')}`:info;
  $('shotName').textContent=s?(history?s.club:'Shot '+(i+1)):'';
  $('detail').textContent=s?info+(history?`  ·  ${fmt(s.speed)} mph ball speed  ·  ${fmt(s.launch)}° launch  ·  ${lr(s.axis,'°')} spin axis  ·  ${s.spin??'—'} rpm`:''):'Add a shot before choosing a video, or select a different filter.';
  $('pick').disabled=!s;
  if(s&&!history&&current.videoOnly)$('detail').textContent=[current.club,current.cue,s.savedAt].filter(Boolean).join(' · ');
  if(s?.monitor)$('detail').textContent=MonitorFeed.describe(s.monitor);
  const fps=s?.clip?.fps;
  if(fps)$('detail').textContent+=' · '+fmt(fps,1)+' fps';
  $('prev').textContent=fps?'−1 frame':'−10 ms';
  $('next').textContent=fps?'+1 frame':'+10 ms';
  $('jump').disabled=!s;
  if(s?.timing)$('detail').textContent+=' · Saved tempo '+fmt(s.timing.ratio,2)+'∶1';
  showPlayer(clipStore.get(s));
  show('shotOptions',!library.local&&!!s?.clip?.id);
  if(!library.local&&s?.clip?.id)show('detach',SwingMenu.canDetach(s));
  else show('detach',true);
  show('coachSingle',library.coach&&!!s?.clip?.id);
  const waiting=mode==='test'&&current.videoOnly&&!s;
  show('awaiting',waiting);
  if(waiting){
    show('dropzone',false);$('detail').textContent='';
    $('awaiting').textContent='Your first swing will appear here.';
  }
  PoseUI.select(s);
  if(s&&!clipStore.has(s))offerSavedSwings();
}
$('jump').onclick=()=>$('videoPanel').scrollIntoView({block:'center',behavior:'smooth'});
$('rows').onclick=e=>{
  const row=e.target.closest('[data-i]');
  if(!row)return;
  const shot=shots[+row.dataset.i];selectShot(shot);
  if(e.target.classList.contains('edit'))openShot(shot);
};
function plotAction(e){
  const pt=e.target.closest('[data-i]');
  if(pt){e.preventDefault();selectShot(shots[+pt.dataset.i],true);}
}
$('plot').onclick=plotAction;
$('plot').onkeydown=e=>{if(['Enter',' '].includes(e.key))plotAction(e);};
$('course').onchange=()=>{
  const pool=rounds.shots.filter(s=>!$('course').value || Rounds.roundId(s)===$('course').value);
  for(const opt of $('club').options)opt.disabled=!!opt.value&&!pool.some(s=>s.club===opt.value);
  if($('club').selectedOptions[0]?.disabled)$('club').value='';
  render();
};
$('club').onchange=render;
$('band').onchange=render;
$('session').onchange=()=>switchMode('test',tests.find(t=>t.id===$('session').value)??sample);
$('roundTab').onclick=()=>switchMode('course');
$('testTab').onclick=()=>switchMode('test');
$('logTab').onclick=()=>switchMode('log');
$('notes').oninput=()=>{current.notes=$('notes').value;if(current!==sample)save();};
function renderJournal(){
  let badges=[];
  if(tests.some(t=>t.shots.length))badges.push('First shot logged');
  if(tests.some(t=>['A','B'].every(g=>Lab.summarize(t,g).n>=5)))badges.push('Five shots in both groups');
  const repeat=tests.some(t=>Lab.summarize(t).n>=10&&tests.some(u=>u.date!==t.date && u.club===t.club && u.target===t.target && u.radius===t.radius && t.cue===u.cue && u.source===t.source && Lab.summarize(u).n>=10));
  if(repeat)badges.push('Retested on a second day');
  $('entries').innerHTML=`<div class="line"><h2>${tests.length} saved test${tests.length===1?'':'s'}</h2><button id="exportBtn" ${tests.length?'':'disabled'}>Export JSON</button></div><p>${library.local?'Local browser history.':'Saved in the local library.'} Exports exclude video and course records.</p><br><div class="badges">${badges.map(b=>'<span>✓ '+b+'</span>').join('')}</div>`+
  tests.map((t,i)=>{
    const a=Lab.summarize(t,'A'), b=Lab.summarize(t,'B');
    const timings=t.shots.filter(s=>s.timing).map(s=>s.timing.ratio);
    return `<div class="record"><div class="line"><h3>${esc(t.club)} · ${esc(targetLabel(t))}${t.videoOnly?'':' · '+esc(t.cue)}</h3><button data-open="${i}">Open</button></div>
    <p>${esc(t.date)} · ${esc(t.source)} · ${t.videoOnly?t.shots.length+' swings':`${t.target==null?'Lateral distance':t.radius+' yd radius'} · Stock ${a.hits}/${a.n} (${ratio(a)}) · Change ${b.hits}/${b.n} (${ratio(b)})`}</p>
    <p>${esc(t.notes)}</p>${timings.length?'<p>Median tempo '+fmt(Lab.median(timings),2)+'∶1 from '+timings.length+' timed swings</p>':''}<button class="link" data-remove="${i}">Delete test</button></div>`;
  }).join('');
  $('exportBtn').onclick=()=>{
    const a=document.createElement('a');
    a.href=URL.createObjectURL(new Blob([JSON.stringify(tests,null,2)],{type:'application/json'}));a.download='rangebook-journal.json';a.click();
    setTimeout(()=>URL.revokeObjectURL(a.href),2000);
  };
}
$('entries').onclick=e=>{
  const {open,remove}=e.target.dataset;
  if(open!=null)switchMode('test',tests[+open]);
  if(remove!=null && confirm('Delete this practice test and detach its clips?')){
    const [t]=tests.splice(+remove,1);
    t.shots.forEach(release);
    if(t===current)current=null;
    save();renderJournal();
  }
};
const video=$('clip');
function release(shot){
  const clip=clipStore.get(shot);
  if(!clip)return;
  URL.revokeObjectURL(clip.url);clipStore.delete(shot);
  if(activeClip===clip)showPlayer(null);
}
async function attach(file){
  if(!selected || !file)return;
  if(!file.type.startsWith('video/')){warn('Choose a video that plays in this browser.');return;}
  const shot=selected;
  if(!library.local && !(mode==='test'&&current===sample)){
    if(shot.saving)return;
    try{
      Object.defineProperty(shot,'saving',{value:true,configurable:true});
      const meta=await library.upload(file);
      if(![...tests,rounds].some(g=>g?.shots.includes(shot)))return;
      release(shot);shot.clip=meta;
      clipStore.set(shot,{file,url:URL.createObjectURL(file),marks:meta.marks,note:''});
      save();
    }catch(e){warn(e.message);return;}
    finally{delete shot.saving;}
  }else{
    release(shot);clipStore.set(shot,{file,url:URL.createObjectURL(file),marks:[null,null,null],note:''});
  }
  if(mode==='log'||mode==='swings'||mode==='home'||mode==='train')return;
  renderLog();selectShot(selected,true);
}
function showPlayer(c){
  show('dropzone',!c);show('player',!!c);
  if(activeClip===c)return;
  activeClip=c;
  video.pause();video.removeAttribute('src');video.load();
  if(!c)return;
  video.src=c.url;video.playbackRate=+$('speed').value;
  $('audioNote').textContent=c.note;$('audio').disabled=false;
  $('scan').disabled=!!c.scanning;
  $('scanNote').textContent=c.motionNote||'';
  drawMotion();
  showMarkers();
}
function showMarkers(){
  const marks=activeClip.marks;
  document.querySelectorAll('[data-mark]').forEach((btn,i)=>btn.textContent=['Takeaway','Top','Impact'][i]+(marks[i]!=null?' '+fmt(marks[i],3)+'s':''));
  const t=Lab.tempo(marks);
  show('recordTempo',!!t && mode==='test' && current!==sample && !selected.clip);
  $('tempo').textContent=t?`Back ${fmt(t.back,3)} s · Down ${fmt(t.down,3)} s · Tempo ${fmt(t.ratio,2)}∶1. Compare with your own solid strikes.`:marks.includes(null)?'Set all three markers to calculate tempo.':'Check the order. Takeaway must precede the top, then impact.';
}
$('pick').onclick=()=>$('videoFile').click();
$('videoFile').onchange=e=>{attach(e.target.files[0]);e.target.value='';};
$('dropzone').ondragover=e=>e.preventDefault();
$('dropzone').ondrop=e=>{e.preventDefault();attach(e.dataTransfer.files[0]);};
$('detach').onclick=()=>{
  if(selected.clip&&!library.local){SwingMenu.confirmRemoval([selected],"detach");return;}
  release(selected);
  if(selected.clip){delete selected.clip;delete selected.timing;save();}renderLog();selectShot(selected,true);};
video.onerror=()=>{if(activeClip)$('audioNote').textContent='Video cannot play. Remove it and try a browser-compatible MP4 or WebM.';};
video.ontimeupdate=()=>$('clock').textContent=fmt(video.currentTime,3)+' s';
video.onloadedmetadata=()=>{
  video.playbackRate=+$('speed').value;
  if(selected?.clip?.fps&&video.paused){
    const start=Lab.replayStart(video.duration,selected.clip.marks,null,Playback.squareTail(selected));
    if(start>0)video.currentTime=start;
  }
};
$('speed').onchange=()=>video.playbackRate=+$('speed').value;
function seek(time){video.pause();if(Number.isFinite(video.duration))video.currentTime=Math.min(video.duration,Math.max(0,time));}
const frameStep=()=>selected?.clip?.fps?1/selected.clip.fps:.01;
$('prev').onclick=()=>seek(video.currentTime-frameStep());
$('next').onclick=()=>seek(video.currentTime+frameStep());
document.querySelectorAll('[data-mark]').forEach(b=>b.onclick=()=>{
  if(video.readyState<1)return;
  video.pause();activeClip.marks[+b.dataset.mark]=video.currentTime;if(selected.clip){
    delete selected.clip.review;
    selected.timing=Lab.tempo(activeClip.marks);
    save();renderLog();selectShot(selected);
  }
  showMarkers();
});
$('audio').onclick=async()=>{
  const c=activeClip;
  if(c.file.size>64*1024*1024 || !Number.isFinite(video.duration)||video.duration>60){
    $('audioNote').textContent='For sound search, use a loaded clip under 60 seconds and 64 MB. You can also set markers manually.';return;
  }
  $('audio').disabled=true;$('audioNote').textContent='Checking for a sharp sound…';
  try{
    const ctx=new OfflineAudioContext(1,1,22050);
    const buffer=await ctx.decodeAudioData(await c.file.arrayBuffer());
    const time=Lab.findTransient(buffer.getChannelData(0),buffer.sampleRate);
    c.note=time===null?'No clear sound. Set impact manually.':`Sharp sound near ${fmt(time,3)} s. Verify visually before marking impact.`;
    if(activeClip===c&&time!==null)seek(time);
  }catch{c.note='No decodable audio. Mark impact visually.';}
  if(activeClip===c){$('audioNote').textContent=c.note;$('audio').disabled=false;}
};

function openShot(shot=null){
  editing=shot;$('shotTitle').textContent=shot?'Edit shot':'Add shot';
  $('carry').value=shot?.carry??'';$('side').value=shot?.side??'';
  $('group').value=shot?.group??(shots.at(-1)?.group==='A'?'B':'A');
  $('shotError').textContent='';$('shotBox').showModal();
}
$('addBtn').onclick=()=>openShot();
$('shotForm').onsubmit=e=>{
  e.preventDefault();
  const carry=$('carry').value,side=$('side').value;
  if(current.videoOnly && (carry||side)){
    $('shotError').textContent='Leave distances blank in a video session. Use New test for scoring.';return;
  }
  if(!!carry!==!!side){$('shotError').textContent='Enter both distances or leave both blank.';return;}
  const shot=editing??{};
  Object.assign(shot,{group:$('group').value,carry:carry===''?null:+carry,side:side===''?null:+side});
  if(!editing)current.shots.push(shot);
  $('shotBox').close();selected=shot;
  if(current!==sample)save();
  render();selectShot(shot,true);
};
document.querySelectorAll('.close').forEach(b=>b.onclick=()=>b.closest('dialog').close());
function openSetup(){
  $('setupForm').reset();
  $('setupTitle').textContent='New practice test';
  $('setupError').textContent='';
  $('date').value=localDate();
  updateShape();
  $('setup').showModal();
}
function updateShape(){
  const lane=$('shape').value==='lane';
  $('distance').disabled=lane;show('targetLabel',!lane);
  $('widthLabel').textContent=lane?'Allowed each side (yd)':'Scoring radius (yd)';
}
$('shape').onchange=()=>{
  $('radius').value=$('shape').value==='lane'?20:10;
  updateShape();
};
$('retest').onclick=()=>{
  openSetup();
  const history=mode==='course';
  $('newClub').value=history?clubName($('club').value):current.club;
  $('shape').value=history||current.target==null?'lane':'circle';
  $('radius').value=history?$('band').value:current.radius;
  if(!history&&current.target!=null)$('distance').value=current.target;
  $('cue').value=history?'One alignment check before takeaway':current.cue;
  updateShape();
};
$('newBtn').onclick=$('start').onclick=()=>openSetup();
$('setupForm').onsubmit=e=>{
  e.preventDefault();
  try{
    const club=$('newClub').value.trim(),cue=$('cue').value.trim();
    if(!club||!cue)throw Error('Enter a club and a practice cue.');
    const t={id:String(Date.now()),date:$('date').value,club,target:$('shape').value==='lane'?null:+$('distance').value,radius:+$('radius').value,
      cue,source:'Manual',notes:'',shots:[]};
    tests.unshift(t);save();$('setup').close();switchMode('test',t);
  }catch(e){$('setupError').textContent=e.message;}
};
window.addEventListener('DOMContentLoaded',boot);

$('recordTempo').onclick=()=>{
  const timing=Lab.tempo(activeClip?.marks);
  if(!timing || mode!=='test'||current===sample)return;
  selected.timing=timing;save();selectShot(selected);
  show('recordTempo',false);
};
function drawMotion(){
  const samples=activeClip?.samples;
  show('motion',!!samples?.length);
  if(!samples?.length)return;
  const max=Math.max(.01,...samples);
  $('motion').innerHTML=samples.map((p,i)=>`<rect x="${340*i/samples.length}" y="${61-60*p/max}" width="${340/samples.length}" height="${1+60*p/max}" fill="#278268"/>`).join('');
}
$('motion').onclick=e=>{
  const bounds=$('motion').getBoundingClientRect();
  seek(video.duration*(e.clientX-bounds.left)/bounds.width);
};
function waitForFrame(source, event) {
  return new Promise((resolve,reject)=>{
    const timeout=setTimeout(()=>finish(false),3500);
    function finish(ok){
      clearTimeout(timeout);source.onerror=null;source['on'+event]=null;
      if(ok)resolve();else reject(Error('Frame unavailable'));
    }
    source['on'+event]=()=>finish(true);
    source.onerror=()=>finish(false);
  });
}
$('scan').onclick=async()=>{
  const c=activeClip;
  if(!Number.isFinite(video.duration) || video.duration>24 || video.duration<0.4){
    $('scanNote').textContent='Use a loaded clip between 0.4 and 24 seconds for the motion scan.';return;
  }
  c.scanning=true;$('scan').disabled=true;
  const v=document.createElement('video');
  v.muted=true;v.playsInline=true;v.preload='auto';
  try{
    const ready=waitForFrame(v,'loadeddata');v.src=c.url;await ready;
    const canvas=document.createElement('canvas');canvas.width=96;canvas.height=64;
    const ctx=canvas.getContext('2d',{willReadFrequently:true});
    const count=Math.min(145,Math.ceil(v.duration*24)),samples=[];
    let prev;
    for(let i=0;i<count;i++){
      if(activeClip!==c)return;
      if(i){
        const done=waitForFrame(v,'seeked');v.currentTime=v.duration*i/count;await done;
      }
      ctx.drawImage(v,0,0,96,64);
      const image=ctx.getImageData(0,0,96,64).data;
      if(prev)samples.push(Lab.motionFraction(image,prev));
      prev=image;
      if(activeClip===c)$('scanNote').textContent='Scanning motion… '+Math.round(100*(i+1)/count)+'%';
    }
    c.samples=samples;
    const peak=Math.max(...samples);
    const time=(samples.indexOf(peak)+1)*v.duration/count;
    c.motionNote=peak<.005?'Little movement detected. Check lighting and framing.':`Most visible change near ${fmt(time,2)} s. Tap the graph to seek. Camera movement and lighting also affect this trace.`;
  }catch{c.motionNote='Could not sample this video. Use manual timing.';}
  finally{
    c.scanning=false;v.removeAttribute('src');v.load();
    if(activeClip===c){$('scanNote').textContent=c.motionNote||'';$('scan').disabled=false;drawMotion();}
  }
};

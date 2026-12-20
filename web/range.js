"use strict";
// Coordinates are yards from the tee and the aim line. Keep equal scales on both axes.
const ShotRange=(()=>{
  const average=a=>a.reduce((x,y)=>x+y,0)/a.length;
  const yd=n=>Number.isFinite(n)?fmt(n,1)+' yd':'—';
  function chart(points,goal,selected,zoom=false){
    const target=goal?.mode==='gap'?0:goal?.target||0,radius=goal?.radius||0;
    const lane=goal?.mode==='lane'||goal?.lane;
    const xs=points.map(p=>p.side),ys=points.map(p=>p.carry);
    const top=Math.max(40,target+radius,...ys),bottom=zoom?Math.min(target?target-radius:top,...ys):Math.min(0,...ys);
    const halfWidth=Math.max(radius+6,20,...xs.map(Math.abs));
    const scale=Math.min(414/(top-bottom+15),231/halfWidth);
    const x=n=>275+n*scale, y=n=>238-(n-(top+bottom)/2)*scale;
    const interval=[5,10,20,25,50,75,100,150,200,250].find(d=>d*scale>=43)||300;
    const labels=[];
    for(let d=-interval*5;d<=1200;d+=interval){
      if(y(d)>18&&y(d)<456)labels.push(`<path d="M53 ${y(d)}H510" stroke="#edf3df" opacity=".3" stroke-dasharray="4 6"/>
        <text x="43" y="${y(d)+5}" text-anchor="end">${d}</text>`);
    }
    const meanX=average(xs),meanY=average(ys);
    let ellipse='';
    if(points.length>=3){
      const a=average(xs.map(v=>(v-meanX)**2)), b=average(ys.map(v=>(v-meanY)**2));
      const c=-average(xs.map((v,i)=>(v-meanX)*(ys[i]-meanY)));
      const delta=Math.hypot(a-b,2*c), rot=Math.atan2(2*c,a-b)*90/Math.PI;
      const rx=scale*Math.sqrt((a+b+delta)/2),ry=scale*Math.sqrt(Math.max(0,(a+b-delta)/2));
      ellipse=`<ellipse transform="translate(${x(meanX)} ${y(meanY)}) rotate(${rot})" rx="${rx}" ry="${ry}"
         fill="#fbec99" fill-opacity=".14" stroke="#ffed99" stroke-width="2" stroke-dasharray="7 4"/>`;
    }
    const current=points.find(p=>p.id===selected)||points[0];
    const flag=target?`<g fill="#efef8a" fill-opacity=".16" stroke="#f5f4c9" stroke-width="1.5">
        ${lane?`<rect x="${x(-radius)}" y="0" width="${radius*2*scale}" height="${y(target)}"/>`:
        `<circle cx="275" cy="${y(target)}" r="${radius*scale}"/>`}
      </g><path d="M275 ${y(target)}v-27" stroke="#fffbee" stroke-width="2"/>
        <path d="M276 ${y(target)-27}l21 6 -21 7Z" fill="#fe8e61"/>`:'';
    const dots=points.slice().reverse().map(p=>`<circle data-shot="${esc(p.id)}" cx="${x(p.side)}" cy="${y(p.carry)}"
      r="${current===p?7:5}" fill="${current===p?'#fff47f':p.hit===false?'#f7936b':'#fffbee'}" stroke="#123e30" stroke-width="1.7">
      <title>${esc(p.club)} · ${yd(p.carry)} · ${lr(p.side,' yd')}</title></circle>`).join('');
    const path=current&&!zoom?`<path d="M275 ${y(0)} Q${x(Math.tan((current.start||0)*Math.PI/180)*current.carry*.5)} ${y(current.carry/2)} ${x(current.side)} ${y(current.carry)}"
      fill="none" stroke="#fff47f" stroke-width="2" stroke-dasharray="5 4" opacity=".85"/>`:'';
    const ticks=[];
    for(let d=-interval*6;d<=interval*6;d+=interval)if(x(d)>=55&&x(d)<=500){
      ticks.push(`<text text-anchor="middle" x="${x(d)}" y="488">${d===0?'Aim':Math.abs(d)+(d>0?' R':' L')}</text>`);
    }
    return `<svg viewBox="0 0 530 504" class="landing" role="img" aria-label="Landing positions in yards. Positive offsets are right of aim.">
      <defs><pattern id="mow" width="38" height="106" patternUnits="userSpaceOnUse"><rect width="38" height="53" fill="#ffffff" opacity=".036"/></pattern></defs>
      <rect width="530" height="504" fill="#184a37"/><rect width="530" height="465" fill="url(#mow)"/>
      <path d="M275 8V465" stroke="#fffbe3" opacity=".72" stroke-dasharray="3 5"/>
      ${labels.join('')}${flag}${ellipse}${path}${dots}
      <rect y="464" width="530" height="40" fill="#103a29"/>${ticks.join('')}
    </svg>`;
  }
  function stats(rows){
    if(!rows.length)return '<p>Your landing pattern will appear after the first shot.</p>';
    const sides=rows.map(p=>p.side),center=average(sides),carry=average(rows.map(p=>p.carry));
    const width=Math.max(...sides)-Math.min(...sides);
    return `<div class="trainNumbers">
      <div><small>Mean carry</small><b>${yd(carry)}</b></div>
      <div><small>Center</small><b>${lr(center,' yd')}</b></div>
      <div><small>Spread</small><b>${rows.length>1?yd(width):'—'}</b></div></div>`;
  }
  return {chart,stats,yd};
})();

const Station=(()=>{
  const dlg=$('station'),film=$('stationFilm'),canvas=$('stationPose');
  let seen=new Set(),last='',count=0,run=0,latestData,again=0,timer;
  function stop(){
    run++;clearTimeout(timer);film.pause();film.removeAttribute('src');film.load();
    canvas.width=1;show('stationReady',true);
  }
  function info(data){
    const session=data.active;
    const step=data.active?.step;
    const p=data.points[0];
    $('stationStats').innerHTML=`<div class="label">${esc(session?.name||'Practice')}</div>
      <h2>${step?(step.mode==='gap'?'Stock carry':step.target+' yd')+' · '+esc(step.club||'Choose club'):'Free practice'}</h2>
      <p>${esc(step?.tip||'Every new saved video can replay here.')}</p>
      ${data.active?`<progress value="${session.count}" max="${session.total}"></progress><p>${session.count} / ${session.total} · ${esc(session.summary)}</p>`:''}
      ${p?`<h3>Last reading · ${esc(p.club)}</h3><b>${ShotRange.yd(p.carry)}</b><p>${lr(p.side,' yd')} · ${esc(p.shape)} ${p.estimated?'· Estimated':''}</p>`:''}
      ${ShotRange.chart((data.active?.points.slice(-12)||data.points.slice(0,12)),step)}`;
    $('stationLast').disabled=!data.latest;
  }
  function update(data){
    latestData=data;
    if(!dlg.open)return;
    info(data);
    const fresh=!seen.has(data.latest);
    for(const id of data.linked)seen.add(id);
    if(last===data.latest)return;

    last=data.latest;
    if(!last||!fresh)return;
    const policy=$('stationEvery').value;
    const p=data.points.find(p=>p.clip===last);
    count++;
    if(policy==='off'||(policy==='5'&&count%5)||(policy==='miss'&&p?.hit!==false))return;
    play(last);
  }
  async function play(id){
    if(!id)return;
    stop();
    const ticket=run,active=()=>ticket===run&&dlg.open;
    $('stationStatus').textContent='Loading replay…';
    const list=await fetch(library.api('swings')).then(r=>r.json()).catch(()=>null);
    if(!active())return;
    const s=list?.swings.find(s=>s.id===id);
    if(!s){$('stationStatus').textContent='Video unavailable. Try the latest swing.';return;}
    const start=()=>Number.isFinite(s.impact)?Math.max(0,s.impact-1.8):0;
    function begin(){
      show('stationReady',false);
      film.currentTime=start();film.playbackRate=+$('stationRate').value;
      film.play().catch(()=>{if(active())$('stationStatus').textContent='Press play to start.';});
    }
    again=$('stationTwice').checked?1:0;
    film.onloadedmetadata=()=>{
      if(!active())return;
      $('stationStatus').textContent=s.club+' · '+s.time;
      begin();
    };
    film.onerror=()=>{if(active())$('stationStatus').textContent='Video playback unavailable.';};
    function finish(){
      if(!active())return;
      if(again>0){again--;begin();}
      else{film.pause();timer=setTimeout(()=>{if(active())stop();},1000);}
    }
    film.onended=finish;
    film.ontimeupdate=()=>{if(!film.paused&&Number.isFinite(s.impact)&&film.currentTime>s.impact+1.65)finish();};
    film.src=library.api('clips/'+id);
    const data=await Playback.analysis(id,active);
    if(active())Playback.overlay(film,canvas,data,active);
  }
  $('stationRate').onchange=()=>{film.playbackRate=+$('stationRate').value;};
  $('stationLast').onclick=()=>play(latestData.latest);
  dlg.onclose=stop;
  new ResizeObserver(()=>film.refreshPose?.()).observe(film);
  return {update,play,open(data){
    seen=new Set(data.linked);count=0;last=data.latest;latestData=data;
    $('stationPlayer').textContent=library.golfer.name;
    $('stationStatus').textContent='Watching for new swings';
    dlg.showModal();info(data);
  }};
})();

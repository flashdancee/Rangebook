"use strict";
// Keep the video and its canvas in the same coordinate space, including on rotation.
for(const home of [false,true]){
  const stage=$(home?'miniStage':'stage'),film=$(home?'homeFilm':'clip');
  const expand=stage.querySelector('.expand'),tools=document.createElement('div');
  const bones=home?'homeSkeleton':'reviewSkeleton',path=home?'homePath':'reviewPath';
  tools.className='replayTools';
  tools.innerHTML=`<select aria-label="Replay speed">${$('speed').innerHTML}</select>
    <button data-step="-1"></button><button data-step="1"></button>
    <output></output>
    <label><input id="${bones}" type="checkbox" checked> Skeleton</label>
    <label><input id="${path}" type="checkbox" ${home?'':'checked'}> Head path</label>
    <div class="jumps"></div>`;
  stage.append(tools);
  const speed=tools.querySelector('select'),clock=tools.querySelector('output');
  const shot=()=>home?film.swing:selected;
  const data=()=>home?film.poseData:PoseUI.data;
  const redraw=()=>home?film.refreshPose?.():$('bones').onchange();
  const expanded=()=>stage.classList.contains('expanded');
  function go(time){
    if(!Number.isFinite(film.duration))return;
    film.pause();film.currentTime=Math.min(film.duration,Math.max(time,0));
  }
  function sync(){
    if(!expanded())return;
    const s=shot(),pose=data(),marks=s?.clip?.marks||[],fps=s?.clip?.fps;
    const times=[...(pose?.summary?.events?.times||[])];
    for(let i=0;i<3;i++)if(Number.isFinite(marks[i]))times[i]=marks[i];
    times[2]=Lab.impact(film.duration,marks[2],pose,Playback.squareTail(s))?.time;
    const jumps=tools.querySelector('.jumps');
    jumps.replaceChildren();
    ['Takeaway','Top','Impact','Finish'].forEach((title,i)=>{
      if(!Number.isFinite(times[i]))return;
      const b=document.createElement('button');
      b.textContent=title+(Number.isFinite(marks[i])?'':' ≈');
      b.onclick=()=>go(times[i]);jumps.append(b);
    });
    speed.value=String(film.playbackRate);
    for(const b of tools.querySelectorAll('[data-step]')){
      b.textContent=(+b.dataset.step>0?'+':'−')+(fps?'1 frame':'10 ms');
      b.onclick=()=>go(film.currentTime+(+b.dataset.step)*(fps?1/fps:.01));
    }
    for(const id of [bones,path])$(id).closest('label').hidden=!pose?.summary?.usable;
    clock.textContent=fmt(film.currentTime,3)+' s';
    requestAnimationFrame(redraw);
  }
  speed.onchange=()=>{
    film.playbackRate=+speed.value;
    if(!home)$('speed').value=speed.value;
  };
  for(const [id,source] of [[bones,'bones'],[path,'trace']]){
    $(id).onchange=()=>{if(!home)$(source).checked=$(id).checked;redraw();};
  }
  function display(on){
    stage.classList.toggle('expanded',on);
    document.body.classList.toggle('watching',on);
    expand.textContent=on?'✕  Done':'⛶  Expand';
    expand.setAttribute('aria-label',on?'Exit expanded replay':'Expand replay');
    if(!home){$(bones).checked=$('bones').checked;$(path).checked=$('trace').checked;}
    sync();requestAnimationFrame(redraw);
  }
  expand.onclick=async()=>{
    if(expanded()){
      if(document.fullscreenElement===stage)await document.exitFullscreen();
      if(expanded())display(false);
      return;
    }
    display(true);
    try{await stage.requestFullscreen?.();}catch{/* Fixed in-page view stays available. */}
  };
  film.addEventListener('dblclick',e=>{e.preventDefault();expand.click();});
  film.addEventListener('timeupdate',()=>{if(expanded())clock.textContent=fmt(film.currentTime,3)+' s';});
  for(const name of ['reviewchange','loadedmetadata'])film.addEventListener(name,sync);
  document.addEventListener('fullscreenchange',()=>{
    if(document.fullscreenElement===stage)sync();
    else if(expanded())display(false);
  });
  document.addEventListener('keydown',e=>{
    if(expanded()&&e.key==='Escape'&&!document.fullscreenElement)display(false);
  });
  new ResizeObserver(redraw).observe(film);
}

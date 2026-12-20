"use strict";
const Coach=(()=>{
  const box=$('coachBox'),status=$('coachStatus'),sheets=$('coachSheets'),past=$('historyBox');
  const focus=$('coachFocus'),previous=$('coachPrevious');
  const goals=['General improvement','Contact','Direction','Distance and power','Slice or hook','Balance','Tempo'];
  const clubs=['DR','3W','5W','7W','4I','5I','6I','7I','8I','9I','PW','SW','LW','PT'];
  focus.innerHTML=goals.map(g=>option(g,g)).join('');
  let generation=0,historyRun=0;
  async function request(body){
    const opts=body?{method:'POST',headers:{'Content-Type':'application/json','X-Rangebook':'local'},
      body:JSON.stringify(body)}:{};
    const res=await fetch(library.api(body?'coach':'coach/history'),{...opts,redirect:'error',signal:AbortSignal.timeout(60000)});
    if(!res.ok)throw Error(res.status===400?'Check the video, swing timing and library selection. Refresh if a shot changed.':'Coaching is unavailable. Local swing review still works.');
    const data=await res.json();
    if(data.error)throw Error(data.error);
    return data;
  }
  const title=r=>[new Date(r.created*1000).toLocaleString(),r.club,r.view,r.focus].filter(Boolean).join(' · ');
  const wait=ms=>new Promise(resolve=>setTimeout(resolve,ms));
  function progress(p){
    if(!p)return '';
    const metrics=m=>[fmt(m.speed)+' mph ball',Number.isFinite(m.axis)?lr(m.axis,'°')+' spin axis':''].filter(Boolean).join(' · ');
    return `<p>Local practice medians · ${esc(p.club)} · ${esc(p.hand)}<br>Latest five · ${metrics(p.recent)}${
      p.prior?'<br>Previous five · '+metrics(p.prior):''}</p>`;
  }
  async function history(s=null){
    const run=++historyRun,active=()=>past.open&&run===historyRun;
    past.showModal();
    $('pastReviews').replaceChildren();
    const label=$('historyStatus');
    label.textContent='Reading local coaching history…';
    try{
      do{
        const data=await request();
        if(!active())return;
        const matches=r=>!s||r.clips.includes(s.clip.id);
        const jobs=data.jobs.filter(matches),reviews=data.reviews.filter(matches);
        label.textContent=library.golfer.name+' · '+(s?SwingMenu.describe(s):'All swings')+' · '+reviews.length+' saved';
        const rows=$('pastReviews');
        rows.innerHTML=(s?'':progress(data.progress))+jobs.map(j=>`<p>${esc(title(j))} · ${esc(j.error||j.status)}</p>`).join('');
        for(const r of reviews){
          const card=document.createElement('section');
          card.innerHTML=`<h3>${esc(title(r))}</h3><small>${esc(r.provider)} · ${esc(r.model)}</small><p>${esc(r.review)}</p>`;
          const clips=r.clips.map(id=>[...clipStore.keys()].find(t=>t.clip?.id===id));
          if(clips.every(Boolean)){
            const b=document.createElement('button');
            b.textContent=clips.length===2?'Reopen comparison':'Review swing';
            b.onclick=()=>{past.close();openSwing(clips[0]);if(clips[1])compareSwings(clips[1]);};
            card.append(b);
            if(clips.length===1){
              const original=clips[0],pair=tests.find(t=>t.shots.includes(original));
              const next=tests.filter(t=>pair&&t.club===pair.club&&t.cue===pair.cue)
                .flatMap(t=>t.shots).filter(t=>t.clip?.added>original.clip.added&&t.clip.id!==original.clip.id&&
                  (t.monitor?.hand||t.clip.hand)===(original.monitor?.hand||original.clip.hand))
                .sort((a,b)=>b.clip.added-a.clip.added)[0];
              if(next){
                const compare=document.createElement('button');
                compare.textContent='Compare with latest';
                compare.onclick=()=>{past.close();openSwing(original);compareSwings(next);};
                card.append(' ',compare);
              }
            }
          }
          rows.append(card);
        }
        if(!jobs.length&&!reviews.length)rows.insertAdjacentHTML('beforeend','<p>Confirmed reviews will appear here after analysis.</p>');
        if(!jobs.some(j=>j.status!=='failed'))break;
        await wait(3000);
      }while(active());
    }catch(e){if(active())label.textContent=e.message;}
  }
  function metadata(items){
    $('coachMeta').innerHTML=items.map(({launch},i)=>`<div class="coachFields">
      ${[['club','Club',clubs],['hand','Hand',['RH','LH']],['view','Camera',['Face on','Down the line']]].map(([k,label,values])=>
        `<label>${items.length>1?(i?'B · ':'A · '):''}${label}<select data-pos="${i}" data-field="${k}">${
          option('','Unknown')+values.map(v=>option(v,v)).join('')}</select></label>`).join('')}</div>`).join('');
    for(const el of $('coachMeta').querySelectorAll('select')){
      el.value=items[+el.dataset.pos].launch[el.dataset.field]||'';
    }
  }
  async function open(shots,times){
    video.pause();
    const run=++generation,active=()=>run===generation&&box.open;
    $('coachTitle').textContent=shots.length===2?'Compare with AI':'Analyse swing with AI';
    $('coachResult').textContent='';$('coachContext').textContent='';sheets.replaceChildren();
    $('coachMeta').replaceChildren();focus.value=goals[0];
    $('useTraining').checked=false;
    previous.innerHTML=option('','None');
    show('coachConsent',false);show('coachOptions',true);show('refreshCoach',false);
    box.showModal();
    const clips=shots.map((s,i)=>({id:s.clip.id,key:swingKey(s),impact:times[i]}));
    async function preview(){
      status.textContent='Preparing six frames locally for each swing. Nothing has been sent.';
      show('refreshCoach',false);show('coachConsent',false);
      $('coachOptions').inert=true;
      try{
        for(const el of $('coachMeta').querySelectorAll('select'))clips[+el.dataset.pos][el.dataset.field]=el.value;
        await library.whenSaved();
        if(library.unsaved)throw Error('Wait for the swing to finish saving, then update the preview.');
        if(shots.length===1&&clips[0].impact==null){
          const pose=await Playback.analysis(clips[0].id,active,1);
          const s=shots[0];
          clips[0].impact=Lab.impact(video.duration,null,pose,Playback.squareTail(s))?.time??
            (s.clip.squareTail&&s.clip.triggerAt>.75?s.clip.triggerAt-.45:null);
        }
        if(!active())return;
        const data=await request({op:'preview',clips,useProfile:$('useTraining').checked,focus:focus.value,previous:previous.value||undefined});
        if(!active())return;
        metadata(data.sheets);
        sheets.replaceChildren();
        for(const [i,s] of data.sheets.entries()){
          const image=document.createElement('img'),caption=document.createElement('small');
          image.alt='Swing '+(i?'B':'A')+' in chronological order';
          image.src='data:image/jpeg;base64,'+s.image;
          const m=s.launch;
          caption.textContent=[i?'B':'A',m.view,m.club,m.hand,
            ...[['speed','m/s ball'],['vla','° launch'],['hla','° start'],['axis','° spin axis'],['spin','rpm']]
              .filter(([k])=>Number.isFinite(m[k])).map(([k,u])=>m[k]+' '+u),
            s.offsets?'Seconds from impact '+s.offsets.join(', '):'Even spacing across clip'].filter(Boolean).join(' · ');
          sheets.append(image,caption);
        }
        $('coachContext').textContent=[data.training?'Training context included\n'+data.training:'',data.context?'Previous feedback included\n'+data.context:''].filter(Boolean).join('\n\n');
        status.textContent='Check the frames before sending. Adjust impact if needed. Preview expires in three minutes.';
        $('coachDestination').textContent=data.destination+' · '+data.model+'. '+(data.subscription?'Uses the server’s subscription.':'Uses the server’s paid API account.');
        $('sendReview').textContent='Send to '+data.destination;
        show('coachConsent',true);
        $('sendReview').onclick=async()=>{
          if(!active())return;
          show('coachConsent',false);show('coachOptions',false);
          status.textContent='Review in progress. You can close this window and find the result under Swings → Coaching history.';
          try{
            const {job}=await request({op:'confirm',confirmed:true,ticket:data.ticket,background:true});
            while(active()){
              await wait(1300);
              if(!active())return;
              const {jobs,reviews}=await request();
              if(!active())return;
              const result=reviews.find(r=>r.id===job);
              if(result){
                status.textContent='Saved to coaching history · '+result.focus+' · '+data.destination;
                $('coachResult').textContent=result.review;
                $('coachResult').scrollIntoView({block:'nearest'});
                return;
              }
              const j=jobs.find(r=>r.id===job);
              if(!j||j.status==='failed')throw Error(j?.error||'Review no longer available.');
            }
          }catch(e){if(active())status.textContent=e.message+' Check coaching history before retrying.';}
        };
      }catch(e){if(active()){status.textContent=e.message;show('refreshCoach',true);}}
      finally{if(active())$('coachOptions').inert=false;}
    }
    $('coachOptions').onchange=()=>{
      show('coachConsent',false);show('refreshCoach',true);
      $('sendReview').onclick=null;
      status.textContent='Update the preview to include your changes.';
      $('coachContext').textContent='';
    };
    $('refreshCoach').onclick=preview;
    request().then(({reviews})=>{
      if(active())for(const r of reviews)previous.add(new Option(title(r),r.id));
    }).catch(()=>{if(active())previous.options[0].text='History unavailable';});
    await preview();
  }
  $('coachSingle').onclick=()=>open([selected],[activeClip.marks[2]]);
  $('cancelReview').onclick=()=>box.close();
  box.onclose=()=>{generation++;sheets.replaceChildren();$('sendReview').onclick=null;$('coachResult').textContent='';};
  return {open,history};
})();

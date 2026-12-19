"use strict";
const Coach=(()=>{
  const box=$('coachBox'), status=$('coachStatus'), sheets=$('coachSheets');
  let generation=0;
  async function request(body){
    const res=await fetch(library.api('coach'),{method:'POST',headers:{'Content-Type':'application/json','X-Rangebook':'local'},
      body:JSON.stringify(body),signal:AbortSignal.timeout(130000)});
    if(!res.ok)throw Error(res.status===400?'Could not prepare these frames. Choose a saved clip under two minutes and check its timing.':'The AI service is unavailable. Local swing review still works.');
    const data=await res.json();
    if(data.error)throw Error(data.error);
    return data;
  }
  async function open(shots,times){
    video.pause();
    const run=++generation,active=()=>run===generation&&box.open;
    $('coachTitle').textContent=shots.length===2?'Compare with AI':'Analyse swing with AI';
    status.textContent='Preparing a local preview. Nothing has been sent to the AI provider.';
    $('coachResult').textContent='';sheets.replaceChildren();show('coachConsent',false);
    box.showModal();
    try{
      const clips=shots.map((s,i)=>({id:s.clip.id,impact:times[i]}));
      if(shots.length===1&&clips[0].impact==null){
        const duration=video.duration;
        const pose=await Playback.analysis(clips[0].id,active,1);
        clips[0].impact=Lab.impact(duration,null,pose,Playback.squareTail(shots[0]))?.time??null;
      }
      if(!active())return;
      const data=await request({op:'preview',clips});
      if(!active())return;
      for(const [i,s] of data.sheets.entries()){
        const image=document.createElement('img'), caption=document.createElement('small');
        image.alt='Swing '+(i?'B':'A')+' in chronological order';
        image.src='data:image/jpeg;base64,'+s.image;
        const m=s.launch;
        caption.textContent=[i?'B':'A',m.view,m.club,m.hand,
          ...[['speed','m/s ball'],['vla','° launch'],['hla','° start'],['axis','° spin axis'],['spin','rpm']]
            .filter(([k])=>Number.isFinite(m[k])).map(([k,u])=>m[k]+' '+u),
          s.offsets?'Seconds from impact '+s.offsets.join(', '):'Even spacing across clip'].filter(Boolean).join(' · ');
        sheets.append(image,caption);
      }
      status.textContent='Check the frames before sending. Adjust impact if the swing is missing. Preview expires in three minutes.';
      $('coachDestination').textContent=data.destination+' · '+data.model+'. '+(data.subscription?'Uses the server’s subscription.':'Uses the server’s paid API account.');
      $('sendReview').textContent='Send to '+data.destination;
      show('coachConsent',true);
      $('sendReview').onclick=async()=>{
        if(!active())return;
        show('coachConsent',false);
        status.textContent='Review in progress. Closing this window discards the answer and won’t cancel usage.';
        try{
          const result=await request({op:'confirm',confirmed:true,ticket:data.ticket});
          if(!active())return;
          status.textContent=data.destination+' · '+data.model+'. Check the suggestions against your footage.';
          $('coachResult').textContent=result.review;
          $('coachResult').scrollIntoView({block:'nearest'});
        }catch(e){if(active())status.textContent=e.message;}
      };
    }catch(e){if(active())status.textContent=e.message;}
  }
  $('coachSingle').onclick=()=>open([selected],[activeClip.marks[2]]);
  $('cancelReview').onclick=()=>box.close();
  box.onclose=()=>{generation++;sheets.replaceChildren();$('sendReview').onclick=null;$('coachResult').textContent='';};
  return {open};
})();

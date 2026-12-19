"use strict";
const MonitorFeed=(()=>{
  let session, timer, running=false, receive, halt, pending=[], generation=0;
  const modeField=$('monitorMode'), club=$('monitorClub'),hand=$('monitorHand');
  const enabled=()=>!library.local&&!!modeField.value;
  let lastEdit=-Infinity;
  club.onchange=hand.onchange=()=>{lastEdit=performance.now();};
  const camera=()=>$('feed').value!=='none';
  const newId=()=>Array.from(crypto.getRandomValues(new Uint8Array(16)),n=>n.toString(16).padStart(2,'0')).join('');
  const clubs=['DR','3W','5W','7W','4I','5I','6I','7I','8I','9I','PW','SW','LW','PT'];
  const name=c=>c==='PT'?'Putter':/^\d[IW]$/.test(c)?c[0]+(c[1]==='I'?' iron':' wood'):clubName(c);
  club.innerHTML=clubs.map(c=>option(c,name(c))).join('');
  show('monitorLine',!library.local);
  const source=m=>m.mode==='gspro'?'GSPro Companion':'Square practice';
  const sent=m=>({practice:'Square',sent:'Sent to GSPro',offline:'GSPro offline · local only',uncertain:'GSPro delivery uncertain'})[m.delivery];
  function describe(m){
    return [name(m.club),m.hand,fmt(m.speed/.44704)+' mph ball speed',fmt(m.vla)+'° launch',lr(m.hla,'°')+' start',
      ...(m.kind==='full'?[m.spin+' rpm',fmt(m.axis)+'° spin axis',m.back+' backspin',m.side+' sidespin']:['Putt · spin unavailable']),sent(m)].join(' · ');
  }
  function prepare(){
    session=newId();
    hand.value=library.golfer.hand;
    club.value=clubs.find(c=>Insights.canonical(name(c))===Insights.canonical($('liveClub').value))||'DR';
    $('lastNumbers').replaceChildren();$('shotMessage').textContent='';
    $('playerLabel').textContent=library.golfer.name;
    lastEdit=-Infinity;
    show('recover',false);
  }
  function configure(){
    const on=enabled();
    for(const id of ['monitorSetup','liveReadout','noCamera'])show(id,on);
    for(const id of ['manualClub','keep'])show(id,!on);
    show('gsHint',modeField.value==='gspro');
    show('squareHint',modeField.value==='square');
    if(!on&&!camera())$('feed').value='webcam';
    show('launchCard',!camera());show('idle',camera());
    $('bayTitle').textContent=name(club.value);
    $('gridToggle').parentElement.hidden=!camera();
    if(on){
      $('monitorState').textContent='Checking connector…';
      if(!running)poll('peek',++generation);
    }
  }
  async function request(op){
    const body=JSON.stringify({session,op,mode:modeField.value,club:club.value,hand:hand.value,view:$('angle').value});
    const res=await fetch(library.api('monitor/control'),{method:'POST',headers:{'Content-Type':'application/json','X-Rangebook':'local'},
      body,keepalive:op==='stop',signal:AbortSignal.timeout(4000)});
    if(!res.ok)throw Error('Monitor service unavailable');
    return res.json();
  }
  function importShot(m,allowCapture){
    if(tests.some(t=>t.monitor&&t.shots.some(s=>s.monitor?.id===m.id)))return;
    const {age,...reading}=m;
    const d=new Date(m.time*1000);
    let t=tests.find(t=>t.monitor===m.session&&t.club===name(m.club)&&t.cue===m.view);
    if(!t){
      t=videoSession(name(m.club),m.view,new Date(+d-d.getTimezoneOffset()*60000).toISOString().slice(0,10),source(m));
      t.id=newId();t.monitor=m.session;
      tests.unshift(t);
    }
    const s={group:'A',carry:null,side:null,savedAt:d.toTimeString().slice(0,8),monitor:reading};
    t.shots.push(s);save();
    $('lastNumbers').innerHTML=[['Ball speed',fmt(m.speed/.44704),'mph'],['Launch',fmt(m.vla),'°'],['Start',lr(m.hla,'°'),''],['Spin',fmt(m.spin,0),'rpm']]
      .map(([k,v,u])=>`<div><small>${k}</small><b>${v}</b> ${u}</div>`).join('');
    $('shotMessage').textContent=[name(m.club),m.hand,sent(m),s.savedAt].join(' · ');
    if(receive)receive(s,allowCapture&&m.session===session&&age<2.5,age);
  }
  async function poll(op,run){
    try{
      const data=await request(op);
      if(run!==generation)return;
      if(data.busy||(!data.active&&running)){
        const reason=data.busy?'Another session controls Square.':'Session expired. Start again.';
        $('monitorState').textContent=reason;
        if(running)halt(reason);
        return;
      }
      const d=data.device;
      const matching=d.session===session;
      if(matching&&modeField.value==='gspro'&&performance.now()-lastEdit>2000){
        if(clubs.includes(d.club))club.value=d.club;
        if(['LH','RH'].includes(d.hand))hand.value=d.hand;
      }
      if(!camera())$('bayTitle').textContent=name(club.value);
      $('monitorState').textContent=!data.online?'Waiting for connector':!matching?'Connector available':
        [d.square,d.club,d.hand,modeField.value==='gspro'?'GSPro · '+d.gspro:''].filter(Boolean).join(' · ');
      $('monitorState').classList.toggle('ready',d.square==='Ready'&&matching);
      pending=data.pending;
      if(running){
        for(const m of pending)importShot(m,true);
      }else{
        show('recover',!!pending.length);
        $('recover').textContent=`Recover ${pending.length} shot(s) without video`;
      }
    }catch(e){
      if(run===generation)$('monitorState').textContent='Monitor service unavailable · retrying';
      if(run===generation&&op==='start'){halt('Could not start monitor. Try again.');return;}
    }
    if(run===generation&&enabled()&&$('liveBox').open)
      timer=setTimeout(()=>poll(running?'pulse':'peek',run),running?400:2200);
  }
  $('recover').onclick=()=>{
    pending.forEach(m=>importShot(m,false));show('recover',false);
    $('shotMessage').textContent='Recovered shots in Journal.';
  };
  function start(callback,fail){
    clearTimeout(timer);running=true;receive=callback;halt=fail;
    session=newId();
    modeField.disabled=true;show('recover',false);
    poll('start',++generation);
  }
  function stop(){
    generation++;clearTimeout(timer);
    if(running)request('stop').catch(()=>{});
    modeField.disabled=false;running=false;receive=null;
    $('monitorState').textContent='Session stopped';
  }
  return {enabled,prepare,configure,start,stop,describe,camera};
})();

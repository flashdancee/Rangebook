"use strict";
const AIAccount=(()=>{
  const box=$('accountBox'),button=$('aiAccount'),url='/api/coach/account';
  let timer,serial=0,busy=false;
  const info=msg=>$('accountNotice').textContent=msg;
  const fail=msg=>$('accountError').textContent=msg;
  function hideTools(){
    for(const id of ['pairOwner','ownerTools','deviceLogin','connectAccounts','disconnectAccount'])show(id,false);
    $('ownerCode').value='';$('claudeKey').value='';$('deviceCode').textContent='';
  }
  async function call(data){
    const response=await fetch(url,data?{method:'POST',headers:{'X-Rangebook':'local','Content-Type':'application/json'},
      body:JSON.stringify(data),signal:AbortSignal.timeout(30000)}:{signal:AbortSignal.timeout(9000)});
    const result=await response.json().catch(()=>null);
    if(!response.ok||!result||result.error)throw Error(result?.error||'Review service unavailable. Try again from the internal HTTPS site.');
    return result;
  }
  async function refresh(){
    if(!library.coach||busy)return;
    show('aiAccount',true);
    clearTimeout(timer);
    const run=++serial;
    try{
      const d=await call();
      if(run!==serial)return;
      const name=d.account?.destination||'AI';
      const state=d.pending?'Signing in':d.ready?'Connected':'Disconnected';
      button.classList.toggle('online',!!d.ready);
      $('aiLabel').textContent=d.ready?name+' · Connected':d.pending?'AI · Signing in':'AI · Connect';
      $('accountName').textContent=d.ready?name:'Frontier AI';
      $('accountBadge').textContent=state;
      $('accountModel').textContent=(d.ready?d.account.model+' · ':'')+d.limit+' reviews per hour across all golfers';
      if(!box.open)return;
      const manage=d.owner&&d.managed;
      show('pairOwner',d.managed&&!d.owner);
      show('ownerTools',manage);
      show('deviceLogin',manage&&d.pending);
      show('connectAccounts',manage&&!d.pending&&!d.ready);
      show('disconnectAccount',manage&&!d.pending&&d.ready);
      if(!manage||!d.pending)$('deviceCode').textContent='';
      if(!manage||d.ready)$('claudeKey').value='';
      if(!d.managed)info('This account is configured with a Docker secret. The installation owner can change it in Compose.');
      else if(d.pending)info('Waiting for ChatGPT sign-in. Keep this dialog open.');
      else if(!manage)info('Only the installation owner can change the connection.');
      else info('Owner browser paired. Account changes affect all golfers.');
      if(d.pending)timer=setTimeout(refresh,2000);
    }catch(e){
      if(run!==serial)return;
      button.classList.remove('online');$('aiLabel').textContent='AI · Unavailable';
      hideTools();$('accountBadge').textContent='Unavailable';$('accountModel').textContent='';
      info(e.message);
    }
  }
  async function act(action,extra={}){
    if(busy)return;
    busy=true;serial++;clearTimeout(timer);fail('');
    $('ownerTools').inert=$('pairOwner').inert=true;
    info('Checking the connection…');
    try{
      const result=await call({action,...extra});
      if(result.deviceCode&&box.open)$('deviceCode').textContent=result.deviceCode;
      if(box.open&&action==='login'&&!result.deviceCode)fail('Could not get a device code.');
    }catch(e){fail(e.message);}
    finally{
      $('ownerTools').inert=$('pairOwner').inert=false;busy=false;
      await refresh();
    }
  }
  button.onclick=()=>{fail('');hideTools();box.showModal();info('Checking the connection…');refresh();};
  $('pairForm').onsubmit=e=>{e.preventDefault();const code=$('ownerCode').value;$('ownerCode').value='';act('pair',{code});};
  $('connectChatGPT').onclick=()=>act('login');
  $('cancelLogin').onclick=()=>act('cancel');
  $('claudeForm').onsubmit=e=>{e.preventDefault();const key=$('claudeKey').value.trim();$('claudeKey').value='';act('claude',{key});};
  $('disconnectAccount').onclick=()=>{
    if(confirm('Disconnect the AI account for every golfer? Local swing analysis and recordings will stay available.'))act('logout');
  };
  $('forgetOwner').onclick=()=>act('forget');
  box.onclose=()=>{clearTimeout(timer);hideTools();};
  setInterval(()=>{if(!document.hidden&&mode==='home'&&!box.open)refresh();},60000);
  document.addEventListener('visibilitychange',()=>{if(!document.hidden&&(box.open||mode==='home'))refresh();});
  return {refresh};
})();

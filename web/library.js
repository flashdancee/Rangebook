"use strict";
// Keep the portable report independent from the server. The app updates records
// serially. A revision conflict rejects stale writers instead of merging silently.
const library=(()=>{
  const local=location.protocol==='file:';
  let id=local?1:Number(sessionStorage.getItem('rangebook-golfer')||localStorage.getItem('rangebook-golfer')||1);
  let profiles=[];
  const api=path=>'/api/p/'+id+'/'+path;
  let camera=false,simulator=false,coach=false;
  let rev=0,queue=Promise.resolve(),dirty=0,blocked=false;
  const key='rangebook-tests-1';
  const status=msg=>document.getElementById('saveState').textContent=msg;
  async function open(){
    if(local)return {tests:JSON.parse(localStorage.getItem(key)||'[]')};
    let res=await fetch(api('library'));
    if(res.status===404&&id!==1){id=1;res=await fetch(api('library'));}
    if(!res.ok)throw Error('Cannot read the local library. Reload the app.');
    simulator=res.headers.get('X-Rangebook-Simulator')==='square';
    const data=await res.json();
    coach=!!data.coach&&(!data.httpsHost||location.protocol==='https:');
    if(data.httpsHost&&!window.isSecureContext){
      document.getElementById('lanIntro').textContent='Use trusted HTTPS for webcam and Square Bluetooth capture in Chrome.';
      const secure=document.getElementById('securePage');
      secure.href='https://'+data.httpsHost+'/';secure.hidden=false;
    }
    profiles=data.profiles;camera=!!data.camera;rev=data.rev;return data.state;
  }
  async function post(path,body,type,recording=false){
    const resp=await fetch(path,{method:'POST',headers:{'X-Rangebook':'local','Content-Type':type,...(recording?{'X-Recording':'webm'}:{})},body});
    if(resp.status===409){
      blocked=true;throw Error('Another tab changed the library. Reload this tab before making more changes.');
    }
    if(!resp.ok)throw Error('Save failed ('+resp.status+'). Check free space and the local service.');
    return resp.json();
  }
  function save(tests,rounds){
    if(local){
      try{localStorage.setItem(key,JSON.stringify(tests));}
      catch{warn('The browser could not save your practice tests. Export the journal before closing.');}
      return;
    }
    if(blocked)return;
    const state=JSON.stringify({tests,rounds});
    queue=queue.then(async()=>{
      if(blocked)return;
      const response=await post(api('library'),`{"rev":${rev},"state":${state}}`,'application/json');
      rev=response.rev;
    }).catch(e=>{blocked=true;warn(e.message);status('Unsaved changes');}).finally(()=>{if(!--dirty&&!blocked&&$('saveState').textContent==='Saving…')status('');});
    dirty++;status('Saving…');
  }
  async function upload(file,recording=false){
    if(file.size>256*1024*1024)throw Error('Choose a clip up to 256 MB to save it.');
    dirty++;status('Saving local video…');
    try{
      const {id,size}=await post(api('clips'),file,file.type,recording);
      return {id,size,added:Date.now(),marks:[null,null,null]};
    }finally{dirty--;status('');}
  }
  function restore(shot){
    const meta=shot.clip;
    if(!meta)return;
    const url=api('clips/')+meta.id;
    clipStore.set(shot,{file:{size:meta.size,arrayBuffer:async()=>(await fetch(url)).arrayBuffer()},url,marks:meta.marks,note:''});
  }
  window.addEventListener('beforeunload',e=>{if(dirty){e.preventDefault();e.returnValue=true;}});
  return {local,open,save,upload,restore,api,whenSaved:()=>queue,get camera(){return camera;},get simulator(){return simulator;},
    get coach(){return coach;},get profiles(){return profiles;},get golfer(){return profiles.find(g=>g.id===id);},
    get rev(){return rev;},get unsaved(){return dirty||blocked;}};
})();

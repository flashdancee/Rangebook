"use strict";
(async()=>{
  if(library.local||!window.isSecureContext)return;
  const box=$('phoneBox'),view=$('phoneView');
  let timer,objectURL,run=0;
  function display(jpeg){
    if(objectURL)URL.revokeObjectURL(objectURL);
    objectURL=jpeg?URL.createObjectURL(jpeg):null;
    if(objectURL)view.src=objectURL;
    else view.removeAttribute('src');
    show('phoneView',!!jpeg);show('phoneWaiting',!jpeg);
  }
  async function poll(id){
    let jpeg;
    try{
      const res=await fetch(library.api('phone/preview'),{signal:AbortSignal.timeout(3000)});
      if(res.status===200)jpeg=await res.blob();
    }catch{}
    if(id!==run||!box.open)return;
    display(jpeg);timer=setTimeout(()=>poll(id),950);
  }
  box.onclose=()=>{run++;clearTimeout(timer);display(null);};
  $('phoneRefresh').onclick=()=>{
    if(library.unsaved||!$('sessionBar').hidden)return;
    sessionStorage.setItem('open-phone-swings','1');location.reload();
  };
  try{
    const res=await fetch('/api/phone');
    if(!res.ok)return;
    const {versionCode}=await res.json();
    if(!versionCode)return;
    show('homeApk',true);
    $('apk').textContent='Download APK · Build '+versionCode;
    for(const id of ['androidFoot','androidLive']){
      show(id,true);
      $(id).onclick=()=>{
        if(!library.golfer)return;
        $('phoneIntro').textContent='Line up the rear camera for '+library.golfer.name+'. Match the golfer on both devices.';
        $('phoneRefresh').disabled=library.unsaved||!$('sessionBar').hidden;
        box.showModal();poll(++run);
      };
    }
  }catch{}
})();

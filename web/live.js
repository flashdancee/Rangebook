"use strict";
(()=>{
  const box=$('liveBox'),finder=$('finder'),img=$('network');
  const lan=!library.local&&!window.isSecureContext;
  show('lanHelp',lan);show('lanLive',lan);
  const startLabel=()=>MonitorFeed.direct()?'Connect Square':MonitorFeed.enabled()?'Start session':'Start camera';
  let stream, timer, canvasTimer, windows=[], started=false, saving=false, token=0, session, latest, mime;
  let docked=false, barTimer, pendingShot, previous, triggerTime, previewRate='';
  function measurePreview(generation){
    if(!finder.requestVideoFrameCallback)return;
    let start,baseline;
    function frame(now,{presentedFrames}){
      if(generation!==token)return;
      if(!start){start=now;baseline=presentedFrames;}
      if(now-start>=2000){
        previewRate=Math.round(1000*(presentedFrames-baseline)/(now-start))+' fps preview';
        start=now;baseline=presentedFrames;
      }
      finder.requestVideoFrameCallback(frame);
    }
    finder.requestVideoFrameCallback(frame);
  }
  const note=msg=>{
    $('liveNote').textContent=msg;
    $('liveSummary').textContent=msg;
  };
  function refreshBar(){
    const meter=MonitorFeed.enabled();
    const state=meter?$('monitorState').textContent:'Camera on';
    const secs=windows.length?Math.floor((performance.now()-windows[0].start)/1000):0;
    $('liveState').textContent=[library.golfer?.name,state,stream?secs+' s buffered':'Shot data only',previewRate].filter(Boolean).join(' · ');
    $('liveState').classList.toggle('ready',(!meter||$('monitorState').classList.contains('ready'))&&(!stream||secs>=7));
    $('barKeep').disabled=$('keep').disabled;
  }
  function practice(group){
    if(!started||docked)return;
    const previousMode=mode;
    docked=true;previous=current;
    session=group;
    $('golferBtn').disabled=true;
    $('homeLive').textContent='Live controls';
    $('liveSelectors').append($('monitorPick'));
    show('liveSelectors',MonitorFeed.enabled());show('barKeep',!MonitorFeed.enabled());
    show('reviewLive',true);show('sessionBar',true);
    refreshBar();barTimer=setInterval(refreshBar,250);
    box.close();
    if(previousMode!=='train')switchMode('test',group);
    $('sessionBar').focus({preventScroll:true});
    window.scrollTo(0,0);
  }
  function displayShot(s,autoplay=false){
    const group=tests.find(t=>t.shots.includes(s));
    if(!group||!docked)return;
    session=group;
    if(mode==='test'){
      if(current!==group)switchMode('test',group);
      else render();
      selectShot(s,true);
      if(!clipStore.has(s)&&stream){
        show('dropzone',false);show('awaiting',true);
        $('awaiting').textContent='Saving the replay…';
      }
      if(autoplay&&!box.open&&!document.querySelector('dialog[open]')&&video.src){
        const url=video.src;
        video.addEventListener('loadedmetadata',()=>{
          if(!started||url!==video.src||selected!==s||mode!=='test'||document.querySelector('dialog[open]'))return;
          video.muted=true;
          video.currentTime=Math.max(0,video.duration-(s.monitor?3.65:5));
          $('speed').value='.5';video.playbackRate=.5;
          video.play().catch(()=>{});
        },{once:true});
      }
    }else{
      current=group;
      if(mode==='log')renderJournal();
      else if(mode==='home')Dashboard.render();
      else if(mode==='swings')renderGallery();
    }
  }
  let audio,listener,delayedSave,blockedUntil=0;
  const automatic=()=>!MonitorFeed.enabled()&&$('feed').value==='webcam'&&$('mic').checked&&$('autoCapture').checked;
  // Look only for abrupt peaks. Base the threshold on the recent room noise.
  function armTrigger(){
    const analyzer=audio.createAnalyser();
    analyzer.fftSize=2048;
    audio.createMediaStreamSource(stream).connect(analyzer);
    const samples=new Float32Array(analyzer.fftSize);
    let floor=.04;
    blockedUntil=performance.now()+5000;
    listener=setInterval(()=>{
      if(!started||saving||delayedSave)return;
      analyzer.getFloatTimeDomainData(samples);
      let peak=0;
      for(const x of samples)peak=Math.max(peak,Math.abs(x));
      const threshold=Math.max(.25,floor*3.5);
      floor+=.06*(peak-floor);
      if(peak<threshold||performance.now()<blockedUntil||$('keep').disabled)return;
      note('Sharp sound detected. Saving after the follow-through…');
      delayedSave=setTimeout(()=>{delayedSave=null;keep();},1700);
    },25);
  }
  function configure(){
    MonitorFeed.configure();
    const net=$('feed').value==='network';
    const cam=MonitorFeed.camera(),meter=MonitorFeed.enabled();
    show('camLine',!net&&cam);show('micLine',!net&&cam);show('camHint',net);
    show('triggerOptions',!meter&&!net&&$('mic').checked);
    $('begin').textContent=startLabel();
    $('camHint').textContent=library.camera?'Video only · server camera · up to 20 fps':'Set RANGEBOOK_CAMERA_URL in the Docker .env file and restart the app. Use RTSP or HTTP MJPEG.';
    $('begin').disabled=(net&&!library.camera)||(lan&&!net&&cam);
    if(lan&&!net&&cam){note('Use trusted HTTPS or the Windows package for webcam access.');return;}
    if(meter){
      note(cam?'Each shot saves a clip. Keep this window visible.':'Save launch readings without video. Keep this window visible.');
      return;
    }
    note(library.local?'Clips in this portable view last until reload. Use Docker to keep them.':'A short buffer runs while the camera is on. Only the swings you save go to the local library.');
  }
  async function devices(){
    if(!navigator.mediaDevices?.enumerateDevices)return;
    try{
      const inputs=(await navigator.mediaDevices.enumerateDevices()).filter(d=>d.kind==='videoinput'&&d.deviceId);
      const id=stream?.getVideoTracks()[0]?.getSettings().deviceId||$('webcam').value;
      $('webcam').innerHTML=option('','Default camera')+inputs.map((d,i)=>option(d.deviceId,d.label||'Camera '+(i+1))).join('');
      if(inputs.some(d=>d.deviceId===id))$('webcam').value=id;
    }catch{ /* Default camera can still work when enumeration is unavailable. */ }
  }
  function discard(win){
    if(win.rec.state!=='inactive')win.rec.stop();
  }
  function stop(message){
    if(started&&pendingShot&&!saving)keep(pendingShot);
    token++;started=false;pendingShot=null;previewRate='';
    MonitorFeed.stop();clearInterval(barTimer);
    if(docked){
      docked=false;
      $('autoCapture').checked=false;
      show('sessionBar',false);show('reviewLive',false);
      $('monitorSetup').prepend($('monitorPick'));
      $('golferBtn').disabled=false;
      $('homeLive').textContent='Start live session';
      $('endedNotice').textContent=message||'Session stopped. Camera and monitor disconnected.';
      show('endedNotice',true);
      if(current===session&&!tests.includes(session)){
        current=previous;
        if(mode==='test')switchMode('test',current);
      }
    }
    clearInterval(listener);clearTimeout(delayedSave);delayedSave=null;
    if(audio){audio.close();audio=null;}
    clearInterval(timer);clearInterval(canvasTimer);
    windows.forEach(discard);windows=[];
    stream?.getTracks().forEach(t=>t.stop());stream=null;
    finder.srcObject=null;img.removeAttribute('src');
    $('camOptions').disabled=false;$('begin').disabled=false;$('begin').textContent='Start camera';
    show('idle',MonitorFeed.camera());show('armed',false);show('gridLines',false);
    show('network',false);show('finder',true);
    $('begin').textContent=startLabel();
    $('keep').disabled=true;note(message||'Camera off. Unsaved buffer discarded.');
  }
  // Retain at most two complete, overlapping recordings. A MediaRecorder
  // timeslice is not necessarily independently decodable.
  function rotate(){
    if(windows.length===2)discard(windows.shift());
    const rec=new MediaRecorder(stream,{mimeType:mime,videoBitsPerSecond:4500000});
    const win={rec,start:performance.now()};
    rec.onerror=()=>{if(started&&windows.includes(win))stop('Recording interrupted. Check camera settings.');};
    rec.start();windows.push(win);
  }
  function tick(){
    if(!started)return;
    const now=performance.now();
    try{
      if(now-windows.at(-1).start>=7000)rotate();
    }catch{stop('This camera could not sustain the rolling buffer. Stop other camera apps and try again.');return;}
    const secs=(now-windows[0].start)/1000;
    $('armed').textContent='● LIVE   /   '+secs.toFixed(1)+' s buffered';
    $('keep').disabled=saving||secs<1;
  }
  async function webcam(){
    if(!navigator.mediaDevices?.getUserMedia)throw Error('Open this app via localhost or HTTPS to allow camera access.');
    const id=$('webcam').value;
    return navigator.mediaDevices.getUserMedia({
      video:{width:{ideal:1280},height:{ideal:720},frameRate:{ideal:60},...(id?{deviceId:{exact:id}}:{})},
      audio:$('mic').checked?{echoCancellation:false,noiseSuppression:false}:false
    });
  }
  async function network(generation){
    show('finder',false);show('network',true);
    img.src='/api/camera.mjpg';
    const deadline=Date.now()+12000;
    while(!img.naturalWidth){
      if(token!==generation||Date.now()>deadline)throw Error('No camera frames. Check the stream address, camera availability and server connection.');
      await new Promise(r=>setTimeout(r,100));
    }
    const canvas=document.createElement('canvas');
    canvas.width=img.naturalWidth;canvas.height=img.naturalHeight;
    const ctx=canvas.getContext('2d');
    const draw=()=>ctx.drawImage(img,0,0);
    draw();canvasTimer=setInterval(draw,50);
    return canvas.captureStream(20);
  }
  async function start(){
    const generation=++token,net=$('feed').value==='network';
    $('begin').disabled=true;$('camOptions').disabled=true;note('Waiting for the camera…');
    $('monitorMode').disabled=true;
    try{
      let device=null;
      if(MonitorFeed.direct()){
        note('Choose your Square in the Bluetooth prompt…');
        try{device=await SquareBLE.select();}
        catch(e){
          if(generation===token)stop(e.name==='NotFoundError'?'No monitor selected. Turn on Square and try again.':
            'Bluetooth unavailable. Allow Bluetooth in Chrome and check the PC adapter.');
          return;
        }
        if(generation!==token)return;
        note('Square selected. Waiting for the camera…');
      }
      if(!MonitorFeed.camera()&&MonitorFeed.enabled()){
        started=true;MonitorFeed.start(onShot,stop,device,practice);
        $('begin').disabled=false;$('begin').textContent='Stop session';
        note('Shot data only. Wait for Square to report Ready.');return;
      }
      if(!window.MediaRecorder)throw Error('This browser has no MediaRecorder. Try desktop Chromium.');
      if(automatic()){
        audio=new AudioContext();await audio.resume();
        if(token!==generation)return;
      }
      mime=['video/webm;codecs=vp8','video/webm','video/mp4'].find(type=>MediaRecorder.isTypeSupported(type));
      if(!mime)throw Error('No recording format available. Try desktop Chromium.');
      const source=await(net?network(generation):webcam());
      if(generation!==token){source.getTracks().forEach(t=>t.stop());return;}
      stream=source;
      stream.getVideoTracks()[0].onended=()=>{if(token===generation)stop('The camera disconnected.');};
      if(!net){finder.srcObject=stream;await finder.play();devices();measurePreview(generation);}
      if(generation!==token)return;
      session=videoSession($('liveClub').value.trim()||'Unspecified',$('angle').value,localDate(),net?'Stream':'Webcam');
      started=true;rotate();timer=setInterval(tick,200);tick();
      if(automatic())armTrigger();
      show('idle',false);show('gridLines',$('gridToggle').checked);show('armed',true);
      $('begin').disabled=false;$('begin').textContent='Stop camera';$('begin').focus();
      if(MonitorFeed.enabled()){
        MonitorFeed.start(onShot,stop,device,practice);$('begin').textContent='Stop session';
        note('Wait for Ready and at least 7 seconds of buffer. Each shot saves a replay.');return;
      }
      practice(session);
      const settings=stream.getVideoTracks()[0].getSettings();
      if(automatic()){
        note('Sound trigger on. Wait 7 seconds, then swing. Press Space to save manually if needed.');
        return;
      }
      note(`${settings.width||'?'} × ${settings.height||'?'} · ${Math.round(settings.frameRate||0)} fps requested or reported. Wait 7 seconds, swing, then press Space or Save last swing.`);
    }catch(e){
      if(generation===token)stop(e.name==='NotAllowedError'?'Camera permission declined. Allow access in your browser to start.':e.message);
    }
  }
  function onShot(s,fresh,age){
    const group=tests.find(t=>t.shots.includes(s));
    if(!group||group.monitor!==session?.monitor){
      if(mode==='log')renderJournal();
      return;
    }
    latest=s;
    if(!fresh||!stream||saving||delayedSave||!windows.length||
       performance.now()-windows[0].start<1000*(age+2)){
      displayShot(s);
      if(mode==='test'&&selected===s){
        show('awaiting',false);show('dropzone',true);
      }
      note('Launch reading logged without a clip.');return;
    }
    // Let the follow-through finish while the overlapping camera buffer continues.
    pendingShot=s;triggerTime=performance.now()-age*1000;displayShot(s);
    note('Shot detected. Saving the follow-through…');
    delayedSave=setTimeout(()=>{delayedSave=null;keep(s);},Math.max(100,1450-age*1000));
  }
  async function keep(matched=null){
    if(!started||saving||$('keep').disabled)return;
    clearTimeout(delayedSave);delayedSave=null;blockedUntil=performance.now()+6000;
    const generation=token, tail=matched?(performance.now()-triggerTime)/1000:0;
    pendingShot=null;
    saving=true;$('keep').disabled=true;
    const win=windows.shift(), target=session;
    const captureMime=mime.split(';')[0];
    try{
      const data=new Promise((resolve,reject)=>{
        const chunks=[];
        win.rec.ondataavailable=e=>{if(e.data.size)chunks.push(e.data);};
        win.rec.onstop=()=>resolve(new Blob(chunks,{type:captureMime}));
        win.rec.onerror=()=>reject(Error('Recording failed.'));
      });
      win.rec.stop();
      if(!windows.length)rotate();
      note('Saving this swing locally…');
      const file=await data;
      if(!file.size)throw Error('The camera produced an empty clip. Wait a few seconds and try again.');
      if(matched){
        const clip=await library.upload(file,true);
        if(!tests.some(t=>t.shots.includes(matched)))return;
        // Square reports after the strike. Include ~0.45 s of reporting lag.
        clip.squareTail=Math.max(.45,tail+.45);
        matched.clip=clip;library.restore(matched);save();
        await library.whenSaved();
        if(library.unsaved){note('Clip save pending. Check the library before leaving.');return;}
      }else latest=await addVideo(target,file,true);
      if(generation===token&&(!matched||latest===matched)){
        displayShot(latest,true);
        note(matched?'Shot and video saved. Wait for Ready before swinging again.':`Saved swing ${target.shots.length} · ${(file.size/1e6).toFixed(1)} MB. Camera still on.`);
      }else if(mode==='test'&&selected===matched&&matched)render();
    }catch(e){
      if(mode==='test'&&selected===matched){show('awaiting',false);show('dropzone',true);}
      note(e.message);if(!windows.length)stop(e.message);
    }
    finally{saving=false;if(!library.local)Dashboard.storage();}
  }
  $('liveBtn').onclick=()=>{
    video.pause();$('homeFilm').pause();
    if(docked){
      $('monitorSetup').prepend($('monitorPick'));box.showModal();return;
    }
    latest=null;session=null;show('reviewLive',false);show('endedNotice',false);
    if(mode==='course'&&$('club').value)$('liveClub').value=clubName($('club').value);
    else if(mode==='test'&&current!==sample)$('liveClub').value=current.club;
    if(!library.local)MonitorFeed.prepare();
    box.showModal();configure();devices();
    if(!library.local)Dashboard.storage();
  };
  $('monitorMode').onchange=configure;
  $('feed').onchange=configure;
  $('mic').onchange=()=>{if(!$('mic').checked)$('autoCapture').checked=false;configure();};
  $('gridToggle').onchange=()=>show('gridLines',started&&$('gridToggle').checked);
  $('begin').onclick=()=>started?stop():start();
  $('keep').onclick=()=>keep();
  $('reviewLive').onclick=()=>{box.close();switchMode('test',session);};
  $('liveSettings').onclick=()=>$('liveBtn').click();
  $('barKeep').onclick=()=>keep();
  $('endLive').onclick=()=>stop();
  document.addEventListener('keydown',e=>{
    if(e.code==='Space'&&started&&!MonitorFeed.enabled()&&(box.open||!document.querySelector('dialog[open]'))&&
       !['INPUT','SELECT','TEXTAREA','VIDEO','BUTTON'].includes(e.target.tagName)){
      e.preventDefault();if(!e.repeat)keep();
    }
  });
  box.onclose=()=>{
    if(docked){$('liveSelectors').append($('monitorPick'));$('sessionBar').focus({preventScroll:true});return;}
    stop();$('autoCapture').checked=false;if(mode==='home')Dashboard.render();
  };
  window.addEventListener('pagehide',()=>{if(started||stream)stop();});
  document.addEventListener('visibilitychange',()=>{
    if(document.hidden&&started)stop('Camera stopped when the tab was hidden. Restart it to resume.');
  });
})();

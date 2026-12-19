"use strict";
(()=>{
  const box=$('liveBox'),finder=$('finder'),img=$('network');
  let stream, timer, canvasTimer, windows=[], started=false, saving=false, token=0, session, latest, mime;
  const note=msg=>$('liveNote').textContent=msg;
  function configure(){
    const net=$('feed').value==='network';
    show('camLine',!net);show('micLine',!net);show('camHint',net);
    $('camHint').textContent=library.camera?'Video only · server camera · up to 20 fps':'Set RANGEBOOK_CAMERA_URL in the Docker .env file and restart the app. Use RTSP or HTTP MJPEG.';
    $('begin').disabled=net&&!library.camera;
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
    token++;started=false;
    clearInterval(timer);clearInterval(canvasTimer);
    windows.forEach(discard);windows=[];
    stream?.getTracks().forEach(t=>t.stop());stream=null;
    finder.srcObject=null;img.removeAttribute('src');
    $('camOptions').disabled=false;$('begin').disabled=false;$('begin').textContent='Start camera';
    show('idle',true);show('armed',false);show('gridLines',false);
    show('network',false);show('finder',true);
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
    try{
      if(!window.MediaRecorder)throw Error('This browser has no MediaRecorder. Try desktop Chromium.');
      mime=['video/webm;codecs=vp8','video/webm','video/mp4'].find(type=>MediaRecorder.isTypeSupported(type));
      if(!mime)throw Error('No recording format available. Try desktop Chromium.');
      const source=await(net?network(generation):webcam());
      if(generation!==token){source.getTracks().forEach(t=>t.stop());return;}
      stream=source;
      stream.getVideoTracks()[0].onended=()=>{if(token===generation)stop('The camera disconnected.');};
      if(!net){finder.srcObject=stream;await finder.play();devices();}
      if(generation!==token)return;
      session=videoSession($('liveClub').value.trim()||'Unspecified',$('angle').value,localDate(),net?'Stream':'Webcam');
      started=true;rotate();timer=setInterval(tick,200);tick();
      show('idle',false);show('gridLines',$('gridToggle').checked);show('armed',true);
      $('begin').disabled=false;$('begin').textContent='Stop camera';$('begin').focus();
      const settings=stream.getVideoTracks()[0].getSettings();
      note(`${settings.width||'?'} × ${settings.height||'?'} · ${Math.round(settings.frameRate||0)} fps requested or reported. Wait 7 seconds, swing, then press Space or Save last swing.`);
    }catch(e){
      if(generation===token)stop(e.name==='NotAllowedError'?'Camera permission declined. Allow access in your browser to start.':e.message);
    }
  }
  async function keep(){
    if(!started||saving||$('keep').disabled)return;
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
      latest=await addVideo(target,file,true);
      if(box.open){
        show('reviewLive',true);
        note(`Saved swing ${target.shots.length} · ${(file.size/1e6).toFixed(1)} MB. ${started?'The camera is still on.':'Camera off.'}`);
      }
      if(mode==='swings')renderGallery();
    }catch(e){note(e.message);if(!windows.length)stop(e.message);}
    finally{saving=false;}
  }
  $('liveBtn').onclick=()=>{
    video.pause();latest=null;show('reviewLive',false);
    if(mode==='course'&&$('club').value)$('liveClub').value=clubName($('club').value);
    else if(mode==='test'&&current!==sample)$('liveClub').value=current.club;
    configure();devices();box.showModal();
  };
  $('feed').onchange=configure;
  $('gridToggle').onchange=()=>show('gridLines',started&&$('gridToggle').checked);
  $('begin').onclick=()=>started?stop():start();
  $('keep').onclick=keep;
  $('reviewLive').onclick=()=>{box.close();openSwing(latest);};
  document.addEventListener('keydown',e=>{
    if(e.code==='Space'&&box.open&&started&&!['INPUT','SELECT'].includes(e.target.tagName)){
      e.preventDefault();if(!e.repeat)keep();
    }
  });
  box.onclose=()=>stop();
  window.addEventListener('pagehide',()=>{if(stream)stop();});
  document.addEventListener('visibilitychange',()=>{
    if(document.hidden&&started)stop('Camera stopped when the tab was hidden. Restart it to resume.');
  });
})();

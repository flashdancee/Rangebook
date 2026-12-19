"use strict";
// Square Home Edition. Keep the wire format in sync with connector/rangebook_connector.py.
const SquareBLE=(()=>{
  const uuid=id=>'8660'+id+'-6b7e-439a-bdd1-489a3213e9bb';
  const SERVICE=uuid('1001'), COMMAND=uuid('2101'), NOTIFY=uuid('2102');
  const clubs={DR:[2,4],PT:[1,7],PW:[10,6],LW:[11,6],SW:[12,6]};
  for(const n of [3,5,7])clubs[n+'W']=[n,5];
  for(let n=4;n<=9;n++)clubs[n+'I']=[n,6];

  function decode(data){
    if(data.byteLength<9||data.getUint16(0)!==0x1102)return null;
    const field=i=>data.getInt16(i,true);
    const speed=field(3)/100,vla=field(5)/100,hla=field(7)/100;
    if(speed<=0||speed>110||Math.abs(vla)>90||Math.abs(hla)>90)return null;
    if(data.getUint8(2)===0x13&&speed<=15)return {kind:'putt',speed,vla,hla};
    if(data.getUint8(2)!==0x37||data.byteLength<17)return null;
    const spin=field(9),axis=-field(11)/100;
    if(spin<0||spin>20000||Math.abs(axis)>180)return null;
    return {kind:'full',speed,vla,hla,spin,axis,back:field(13),side:field(15)};
  }
  function select(){
    // Discovery must run inside the click, before camera permission or any network await.
    const filters=['Square','SQUARE','square','BlueZ','SQG','SGO'].map(namePrefix=>({namePrefix}));
    filters.push({services:[SERVICE]});
    return navigator.bluetooth.requestDevice({filters,optionalServices:[SERVICE]});
  }

  function open(device,{selection,status,shot,fail}){
    let closed=false, seq=0, applied=null, rearm=0, last='', lastAt=-Infinity;
    let command, events, timer, deadline, writing=false;
    const disconnected=()=>end('Square disconnected. Turn it on and connect again.');
    function end(message){
      if(closed)return;
      closed=true;clearTimeout(timer);clearTimeout(deadline);
      device.removeEventListener('gattserverdisconnected',disconnected);
      events?.removeEventListener('characteristicvaluechanged',notify);
      const disconnect=()=>{if(device.gatt.connected)device.gatt.disconnect();};
      if(device.gatt.connected&&command&&!writing){
        // A missing response must never keep the device reserved.
        const force=setTimeout(disconnect,750);
        write(0x81,[0,0x11,0,0,0,0]).catch(()=>{}).finally(()=>{clearTimeout(force);disconnect();});
      }else disconnect();
      if(message)fail(message);
    }
    function notify(e){
      if(closed||!applied)return;
      const data=e.target.value;
      if(data.byteLength>=5&&data.getUint16(0)===0x1101){
        if(!rearm)status([1,2].includes(data.getUint8(3))&&data.getUint8(4)===1?'Ready':'Waiting for ball',applied);
        return;
      }
      const reading=decode(data);
      if(!reading)return;
      const key=JSON.stringify(reading),now=performance.now();
      if(key===last&&now-lastAt<3000)return;
      last=key;lastAt=now;rearm=now+3000;
      status('Rearming',applied);
      shot({...reading,...applied,time:Date.now()/1000});
    }
    async function write(op,body){
      const packet=Uint8Array.of(0x11,op,seq++&255,...body);
      writing=true;
      try{
        if(command.properties.write)await command.writeValueWithResponse(packet);
        else if(command.properties.writeWithoutResponse)await command.writeValueWithoutResponse(packet);
        else throw Error('Square command characteristic is read-only.');
      }finally{writing=false;}
    }
    const arm=on=>write(0x81,[Number(on),0x11,0,0,0,0]);
    const heartbeat=()=>write(0x83,[0,0,0,0,0]);
    const wait=ms=>new Promise(resolve=>{timer=setTimeout(resolve,ms);});
    const matches=(a,b)=>a&&a.club===b.club&&a.hand===b.hand;
    async function drive(){
      status('Connecting to Square');
      device.addEventListener('gattserverdisconnected',disconnected);
      deadline=setTimeout(()=>end('Square timed out. Close other Square apps and reconnect.'),18000);
      const server=await device.gatt.connect();
      if(closed){server.disconnect();return;}
      const service=await server.getPrimaryService(SERVICE);
      if(closed)return;
      command=await service.getCharacteristic(COMMAND);
      if(closed)return;
      events=await service.getCharacteristic(NOTIFY);
      if(closed)return;
      events.addEventListener('characteristicvaluechanged',notify);
      await events.startNotifications();
      if(closed)return;
      await heartbeat();
      clearTimeout(deadline);
      if(closed)return;
      await wait(2000);
      let next=performance.now()+5000, first=true;
      while(!closed){
        deadline=setTimeout(()=>end('Square stopped responding. Connect again.'),10000);
        if(performance.now()>=next){
          await heartbeat();
          if(closed)return;
          next=performance.now()+5000;
        }
        const wanted=selection();
        if(!matches(applied,wanted)){
          status('Setting club',wanted);
          await arm(false);
          if(closed)return;
          applied=null;rearm=0;
          await write(0x82,[...clubs[wanted.club],Number(wanted.hand==='LH'),0,0,0]);
          if(closed)return;
          await wait(first?3000:500);
          first=false;
          if(closed)return;
          if(matches(wanted,selection())){
            applied=wanted;
            status('Waiting for ball',applied);
            await arm(true);
          }
        }else if(rearm&&performance.now()>=rearm){
          rearm=0;status('Waiting for ball',applied);
          await arm(true);
        }
        clearTimeout(deadline);
        if(!closed)await wait(150);
      }
    }
    drive().catch(e=>end(e.name==='NotFoundError'?'Square service unavailable. Check the device or use the Windows connector.':
      'Bluetooth connection failed. Close other Square apps and reconnect. ('+e.name+')'));
    return ()=>end();
  }
  return {select,open,decode};
})();
if(typeof module!=='undefined')module.exports=SquareBLE;

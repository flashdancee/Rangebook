"use strict";
// Optional real-browser integration test. Run with Playwright, Chromium and ffmpeg.
// Uses a temporary library, Chromium's virtual GATT peripheral and a synthetic webcam.
const {chromium}=require('playwright');
const assert=require('node:assert/strict');
const {spawn}=require('node:child_process');
const {once}=require('node:events');
const path=require('node:path');

async function main(){
  const app=spawn('python3',['-u','-c',`
import server, tempfile
from pathlib import Path
with tempfile.TemporaryDirectory() as d:
    server.DATA=Path(d)
    server.LAN=None
    server.ANALYSIS=False
    server.initialize()
    class Quiet(server.Handler):
        def log_request(self,*args): pass
    with server.LocalServer(('127.0.0.1',0),Quiet) as http:
        print(http.server_port)
        try: http.serve_forever()
        except KeyboardInterrupt: pass
`],{cwd:path.join(__dirname,'..'),stdio:['ignore','pipe','inherit']});
  let browser;
  try{
    const [port]=await once(app.stdout,'data');
    const url='http://127.0.0.1:'+port.toString().trim();
    browser=await chromium.launch({executablePath:process.env.CHROMIUM||'/usr/bin/chromium',
      args:['--use-fake-device-for-media-stream','--use-fake-ui-for-media-stream','--enable-features=WebBluetooth']});
    const page=await browser.newPage({viewport:{width:1440,height:920}});
    page.setDefaultTimeout(14000);
    const errors=[],writes=[];
    page.on('console',m=>{if(m.type()==='error')console.log(m.text());});
    page.on('pageerror',e=>{errors.push(e.message);console.log(e.message);});
    page.on('response',r=>{if(r.status()>=400)console.log('HTTP',r.status(),r.url());});
    const cdp=await page.context().newCDPSession(page);
    const adapter=await browser.newBrowserCDPSession();
    const ble=(command,args)=>adapter.send('BluetoothEmulation.'+command,args);
    const address='09:23:45:67:89:AB';
    const serviceUuid='86601001-6b7e-439a-bdd1-489a3213e9bb';
    await cdp.send('DeviceAccess.enable');
    await ble('enable',{state:'powered-on',leSupported:true});
    await ble('simulatePreconnectedPeripheral',{address,name:'SquareGolf Test',manufacturerData:[],knownServiceUuids:[serviceUuid]});
    const {serviceId}=await ble('addService',{address,serviceUuid});
    for(const [id,properties] of [['2101',{write:true}],['2102',{notify:true}]]){
      const {characteristicId}=await ble('addCharacteristic',{serviceId,characteristicUuid:serviceUuid.replace('1001',id),properties});
      if(properties.notify)await ble('addDescriptor',{characteristicId,descriptorUuid:'00002902-0000-1000-8000-00805f9b34fb'});
    }
    let picked=false;
    let promptId=null;
    cdp.on('DeviceAccess.deviceRequestPrompted',({id,devices})=>{
      promptId=id;
      const match=devices.find(d=>d.id===address||d.name==='SquareGolf Test');
      if(match&&!picked){
        picked=true;
        cdp.send('DeviceAccess.selectPrompt',{id,deviceId:match.id}).catch(e=>errors.push(e.message));
      }
    });
    adapter.on('BluetoothEmulation.gattOperationReceived',({address,type})=>
      ble('simulateGATTOperationResponse',{address,type,code:0}).catch(e=>errors.push(e.message)));
    adapter.on('BluetoothEmulation.characteristicOperationReceived',({characteristicId,type,data})=>{
      if(type==='write')writes.push(Buffer.from(data,'base64').toString('hex'));
      ble('simulateCharacteristicOperationResponse',{characteristicId,type,code:0}).catch(e=>errors.push(e.message));
    });
    // CDP emulates the real chooser, connection, services, subscription and writes.
    // Inject the incoming notification payloads on the subscribed characteristic.
    await page.addInitScript(()=>{
      const proto=BluetoothRemoteGATTCharacteristic.prototype;
      const start=proto.startNotifications;
      proto.startNotifications=async function(){
        const result=await start.call(this).catch(e=>{console.error(e.message);throw e;});
        window.inject=bytes=>{
          Object.defineProperty(this,'value',{configurable:true,value:new DataView(Uint8Array.from(bytes).buffer)});
          this.dispatchEvent(new Event('characteristicvaluechanged'));
        };
        return result;
      };
    });
    const waitText=(id,text)=>page.waitForFunction(([id,text])=>document.getElementById(id).textContent.includes(text),[id,text]);
    try{
      await page.goto(url);
      await page.waitForSelector('#home');
      await page.click('#liveBtn');
      await page.selectOption('#monitorMode','browser');
      await page.selectOption('#monitorClub','7I');
      await page.selectOption('#monitorHand','LH');
      await page.click('#begin');
      for(let i=0;i<12&&!picked;i++){
        await page.waitForTimeout(180);
        await ble('simulateAdvertisement',{entry:{deviceAddress:address,rssi:-38,scanRecord:{name:'SquareGolf Test',uuids:[serviceUuid]}}});
      }
      if(!picked&&promptId)await cdp.send('DeviceAccess.cancelPrompt',{id:promptId});
      assert.ok(picked,'The emulated Square was not selected');
      await waitText('monitorState','Waiting for ball');
      assert.deepEqual(writes.slice(0,4),['1183000000000000','118101001100000000','118202070601000000','118103011100000000']);
      await page.evaluate(()=>window.inject([17,1,0,1,1]));
      await waitText('monitorState','Ready');
      await page.waitForFunction(()=>parseFloat(document.querySelector('#armed').textContent.match(/[0-9.]+/)?.[0])>=7);
      const bytes=Buffer.alloc(17);
      bytes.set([17,2,55]);[5100,1720,-125,6100,-400,6010,-420].forEach((n,i)=>bytes.writeInt16LE(n,3+2*i));
      await page.evaluate(bytes=>{window.inject(bytes);window.inject(bytes);},[...bytes]);
      await waitText('liveNote','video saved');
      await page.waitForSelector('#quickReplay');
      const library=await (await page.request.get(url+'/api/library')).json();
      const [session]=library.state.tests;
      const [shot]=session.shots;
      assert.equal(session.shots.length,1);
      assert.equal(shot.monitor.hand,'LH');assert.equal(shot.monitor.club,'7I');
      assert.equal(shot.monitor.speed,51);assert.equal(shot.monitor.axis,4);
      assert.equal(shot.monitor.delivery,'practice');assert.ok(shot.clip.size>0);
      await waitText('monitorState','Waiting for ball');
      assert.equal(writes.filter(w=>/^1181..01/.test(w)).length,2);
      await page.selectOption('#monitorClub','PT');
      await waitText('monitorState','PT');
      await page.waitForTimeout(800);
      assert.ok(writes.some(w=>/^1182..010701/.test(w)));
      await ble('simulateGATTDisconnection',{address});
      await waitText('liveNote','disconnected');
      assert.equal(await page.textContent('#begin'),'Connect Square');
      assert.deepEqual(errors,[]);
      console.log('Browser Square passed. Permission, GATT, rearm, club, journal, duplicate filtering, webcam, replay and disconnect.',shot.clip.size,'bytes');
    }catch(e){
      console.log({writes,picked,status:await page.textContent('#monitorState'),note:await page.textContent('#liveNote')});
      throw e;
    }
  }finally{
    app.kill('SIGINT');
    if(browser)await browser.close();
  }
}
main().catch(e=>{console.error(e);process.exitCode=1;});

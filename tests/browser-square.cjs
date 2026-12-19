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
import server, tempfile, review, owner
from pathlib import Path
connected=False
def mock_service(payload):
    global connected
    if payload['op']=='status':
        return {'ready':connected,'account':{'destination':'Test provider','model':'Mock','subscription':False},
                'managed':True,'limit':12}
    if payload['op']=='manage':
        connected=payload['action']=='claude'
        return {'connected':connected}
    assert payload['confirmed'] and len(payload['sheets'])==2
    return {'review':'Test response <img> in plain text'}
review.ENABLED=True
review.bridge=mock_service
with tempfile.TemporaryDirectory() as d:
    server.DATA=Path(d)
    owner.ROOT=Path(d)
    owner.save("owner-pair","TESTING",60)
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
      await page.setViewportSize({width:1536,height:730});
      await page.waitForSelector('#home');
      await page.click('#aiAccount');
      await page.waitForSelector('#pairOwner');
      assert.ok(!await page.isVisible('#connectChatGPT'));
      const change=action=>page.evaluate(async action=>(await fetch('/api/coach/account',{
        method:'POST',headers:{'X-Rangebook':'local','Content-Type':'application/json'},body:JSON.stringify({action})})).status,action);
      assert.equal(await change('login'),403);
      await page.fill('#ownerCode','TESTING');
      await page.click('#pairForm button');
      await page.waitForSelector('#connectChatGPT');
      await page.click('#connectAccounts summary');
      await page.fill('#claudeKey','synthetic');
      await page.click('#claudeForm button');
      await page.waitForSelector('#disconnectAccount');
      await waitText('aiLabel','Connected');
      await page.click('#forgetOwner');
      await page.waitForSelector('#pairOwner');
      assert.equal(await change('logout'),403);
      await page.click('#accountBox .close');
      await page.click('#liveBtn');
      await page.selectOption('#monitorMode','browser');
      await page.selectOption('#monitorClub','7I');
      await page.selectOption('#monitorHand','LH');
      if(process.env.QA_DIR)await page.screenshot({path:path.join(process.env.QA_DIR,'setup.png')});
      assert.ok(await page.locator('#liveBox').evaluate(e=>e.scrollHeight<=e.clientHeight));
      await page.click('#begin');
      for(let i=0;i<12&&!picked;i++){
        await page.waitForTimeout(180);
        await ble('simulateAdvertisement',{entry:{deviceAddress:address,rssi:-38,scanRecord:{name:'SquareGolf Test',uuids:[serviceUuid]}}});
      }
      if(!picked&&promptId)await cdp.send('DeviceAccess.cancelPrompt',{id:promptId});
      assert.ok(picked,'The emulated Square was not selected');
      await waitText('monitorState','Waiting for ball');
      await page.waitForSelector('#sessionBar');
      assert.equal(await page.isVisible('#liveBox'),false);
      assert.equal(await page.getAttribute('#testTab','aria-pressed'),'true');
      assert.equal(await page.locator('#rows tr').count(),0);
      assert.deepEqual(writes.slice(0,4),['1183000000000000','118101001100000000','118202070601000000','118103011100000000']);
      await page.evaluate(()=>window.inject([17,1,0,1,1]));
      await waitText('monitorState','Ready');
      await page.waitForFunction(()=>parseFloat(document.querySelector('#armed').textContent.match(/[0-9.]+/)?.[0])>=7);
      const bytes=Buffer.alloc(17);
      bytes.set([17,2,55]);[5100,1720,-125,6100,-400,6010,-420].forEach((n,i)=>bytes.writeInt16LE(n,3+2*i));
      await page.evaluate(bytes=>{window.inject(bytes);window.inject(bytes);},[...bytes]);
      await waitText('liveNote','video saved');
      await page.waitForSelector('#player');
      await page.waitForFunction(()=>document.querySelector('#clip').currentTime>1);
      assert.match(await page.textContent('#rows'),/\+4.0°.*yd/s);
      const library=await (await page.request.get(url+'/api/library')).json();
      const [session]=library.state.tests;
      const [shot]=session.shots;
      assert.equal(session.shots.length,1);
      assert.equal(shot.monitor.hand,'LH');assert.equal(shot.monitor.club,'7I');
      assert.equal(shot.monitor.speed,51);assert.equal(shot.monitor.axis,4);
      assert.equal(shot.monitor.delivery,'practice');assert.ok(shot.clip.size>0);
      await waitText('monitorState','Waiting for ball');
      assert.equal(writes.filter(w=>/^1181..01/.test(w)).length,2);
      await page.click('#liveSettings');
      await page.click('#liveBox .close');
      await page.waitForSelector('#sessionBar #monitorClub');
      await page.waitForFunction(()=>parseFloat(document.querySelector('#armed').textContent.match(/[0-9.]+/)?.[0])>=7);
      bytes.writeInt16LE(4900,3);
      await page.evaluate(bytes=>{window.inject([17,1,0,1,1]);window.inject(bytes);},[...bytes]);
      await page.waitForSelector('#rows tr:nth-child(2)');
      await waitText('liveNote','video saved');
      assert.match(await page.textContent('#rows tr:first-child.on'),/#2/);
      assert.equal(await page.textContent('#shotName'),'Shot 2');
      if(process.env.QA_DIR)await page.screenshot({path:path.join(process.env.QA_DIR,'practice.png')});
      await page.click('#coachSingle');
      await page.waitForSelector('#coachConsent');
      await waitText('coachDestination','Test provider');
      assert.equal(await page.locator('#coachSheets img').count(),1);
      await page.click('#cancelReview');
      await page.click('#compare');
      await waitText('compareHelp','Sync ready');
      if(process.env.QA_DIR)await page.screenshot({path:path.join(process.env.QA_DIR,'compare.png')});
      for(const k of ['A','B']){
        await waitText('mark'+k,'Square estimate');
        await page.click('#sync'+k);
        await waitText('compareHelp',k+' marked');
      }
      await page.click('#playPair');
      await waitText('playPair','Pause both');
      await page.click('#impact');
      await page.click('#coachPair');
      await page.waitForSelector('#coachConsent');
      assert.equal(await page.locator('#coachSheets img').count(),2);
      await page.click('#sendReview');
      await waitText('coachResult','Test response <img>');
      assert.equal(await page.locator('#coachResult img').count(),0);
      await page.click('#coachBox .close');
      await page.selectOption('#other','-1');
      assert.ok(await page.isVisible('#playPair')&&await page.isDisabled('#playPair'));
      await page.click('#duel .close');
      await waitText('monitorState','Waiting for ball');
      await page.selectOption('#monitorClub','PT');
      await waitText('monitorState','PT');
      await page.waitForTimeout(800);
      assert.ok(writes.some(w=>/^1182..010701/.test(w)));
      await ble('simulateGATTDisconnection',{address});
      await waitText('liveNote','disconnected');
      assert.equal(await page.isVisible('#sessionBar'),false);
      await page.click('#liveBtn');
      await page.selectOption('#monitorMode','');
      await page.click('#begin');
      await page.waitForSelector('#sessionBar');
      await page.waitForTimeout(1800);
      await page.click('#barKeep');
      await waitText('liveSummary','Saved swing');
      await page.click('#endLive');
      assert.equal(await page.isVisible('#sessionBar'),false);
      assert.equal(await page.evaluate(()=>document.querySelector('#finder').srcObject),null);
      await page.click('#liveBtn');
      await page.selectOption('#monitorMode','browser');
      assert.equal(await page.textContent('#begin'),'Connect Square');
      // Stand in for the Windows connector. Its lease must still be refreshed
      // while the setup dialog is closed, including data-only sessions.
      await page.selectOption('#monitorMode','gspro');
      await page.selectOption('#feed','none');
      await page.click('#begin');
      const exchange=async data=>(await page.request.post(url+'/api/monitor/device',{
        headers:{'X-Rangebook':'local'},data:{peer:'e'.repeat(32),...data}})).json();
      let control;
      for(let n=0;n<12&&!control;n++){
        await page.waitForTimeout(100);
        control=(await exchange({})).control;
      }
      assert.equal(control.mode,'gspro');
      const state={...control,hand:'RH',club:'5I',gspro:'Connected',square:'Ready'};
      await exchange(state);
      await page.waitForSelector('#sessionBar');
      assert.equal(await page.inputValue('#monitorClub'),'5I');
      assert.equal(await page.isVisible('#liveBox'),false);
      await exchange({...state,delay:0,shot:{...state,id:'f'.repeat(32),delivery:'sent',kind:'full',
        speed:40,spin:4900,axis:-12,back:4790,side:1000,vla:18,hla:3,time:Date.now()/1000}});
      await waitText('detail','Sent to GSPro');
      assert.match(await page.textContent('#rows'),/-12.0°.*yd/s);
      await page.click('#endLive');
      assert.deepEqual(errors,[]);
      console.log('Browser tests passed for Square BLE, GSPro, camera, journal, comparison, consent and disconnect.');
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

"use strict";
// Run with Playwright, Chromium, Python 3 and FFmpeg. All media is synthetic.
const {chromium}=require('playwright');
const {spawn}=require('node:child_process');
const {once}=require('node:events');
const assert=require('node:assert/strict');
const path=require('node:path');

(async()=>{
  const app=spawn('python3',['tests/replay_server.py'],{cwd:path.join(__dirname,'..'),
    env:{...process.env,PYTHONPATH:'.'},stdio:['ignore','pipe','inherit']});
  let browser;
  try{
    const [port]=await once(app.stdout,'data');
    const url='http://127.0.0.1:'+port.toString().trim();
    browser=await chromium.launch({executablePath:process.env.CHROMIUM||'/usr/bin/chromium'});
    const page=await browser.newPage({viewport:{width:1536,height:730}});
    const errors=[];
    page.setDefaultTimeout(8000);
    page.on('pageerror',e=>{errors.push(e.message);console.error(e);});
    await page.goto(url);
    const click=selector=>page.click(selector);
    const tab=i=>click('#trainTabs [data-id="'+i+'"]');
    const act=(a,id)=>click('[data-do="'+a+'"]'+(id!==undefined?'[data-id="'+id+'"]':''));
    const snapshot=async()=> (await page.request.get(url+'/api/p/1/training')).json();
    const capture=async name=>{if(process.env.QA_DIR)await page.screenshot({path:path.join(process.env.QA_DIR,name+'.png')});};
    await click('#trainTab');
    await page.waitForSelector('.trainHero');
    const baseline=await snapshot();
    assert.equal(baseline.points.filter(p=>p.estimated).length,2);
    await capture('plan');
    await act('profile');
    await page.selectOption('[name=goal]','Wedge control');
    await page.fill('[name=cue]','Hold the finish');
    await click('#trainingSave');
    await page.waitForSelector('.swingCue');
    await tab(1);
    await act('start','pressure');
    await click('#trainingSave');
    await page.waitForSelector('[data-do=manual]');
    await capture('active');
    for(let i=0;i<3;i++){
      await act('manual');
      await page.fill('[name=carry]','140');
      await click('#trainingSave');
      await page.waitForSelector('#trainingBox',{state:'hidden'});
    }
    const end=await snapshot();
    assert.equal(end.history[0].score,100);
    assert.equal(end.active,null);
    await tab(3);
    await capture('bag');
    await act('matrix','SW|Hip');
    await click('#trainingSave');
    await page.waitForSelector('[data-do=manual]');
    await act('manual');
    await page.fill('[name=carry]','59');
    await click('#trainingSave');
    await page.waitForSelector('#trainingBox',{state:'hidden'});
    assert.equal((await snapshot()).matrix[0].carry,59);
    await act('end');
    await click('#trainingSave');
    await page.waitForSelector('#trainingBox',{state:'hidden'});
    await tab(4);
    await act('reference','3'.repeat(32));
    await page.waitForSelector('[data-do=reference].primary');
    await tab(2);
    await page.selectOption('[name=clubFilter]','7I');
    await capture('dispersion');
    await tab(1);
    await act('start','iron');
    await click('#trainingSave');
    await page.waitForSelector('[data-do=manual]');
    await act('station');
    const existing=await page.request.get(url+'/api/p/1/clips/'+'3'.repeat(32));
    const upload=await page.request.post(url+'/api/p/1/phone',{
      headers:{'X-Rangebook':'local','Content-Type':'video/mp4','X-Rangebook-Shot':JSON.stringify({
        id:'d'.repeat(32),session:'e'.repeat(32),hand:'LH',club:'7I',view:'Face on',
        fps:120,at:new Date().toISOString(),lead:2.45,tail:1.55,
        reading:{kind:'full',speed:51,vla:13,hla:1,spin:4400,axis:-6,back:4310,side:470}})},
      data:await existing.body()});
    assert.equal(upload.status(),201);
    await page.waitForFunction(()=>document.getElementById('stationFilm').currentTime>.2);
    const scored=await snapshot();
    assert.equal(scored.active.count,1);
    assert.equal(scored.active.points[0].clip,'d'.repeat(32));
    assert.equal(scored.active.points[0].estimated,true);
    assert.match(await page.textContent('#stationStats'),/Last reading · 7I/);
    await capture('station');
    await click('#station .close');
    await click('#swingsTab');
    await click('[data-menu="0"]');
    await click('#swingChoices button:has-text("Analyse")');
    await page.waitForSelector('#coachConsent');
    assert.equal(await page.textContent('#coachContext'),'');
    await page.check('#useTraining');
    await click('#refreshCoach');
    await page.waitForSelector('#coachConsent');
    assert.match(await page.textContent('#coachContext'),/Hold the finish/);
    await click('#cancelReview');
    await page.setViewportSize({width:390,height:820});
    await click('#trainTab');
    for(let i=0;i<6;i++){
      await tab(i);
      assert.ok(await page.evaluate(()=>document.documentElement.scrollWidth<=innerWidth+1),'horizontal overflow on '+i);
    }
    assert.deepEqual(errors,[]);
    console.log('Training web scenarios and phone-triggered replay passed.');
  }finally{
    if(browser)await browser.close();
    app.kill();
  }
})().catch(e=>{console.error(e);process.exitCode=1;});

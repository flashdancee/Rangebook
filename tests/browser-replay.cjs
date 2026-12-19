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
    const state=async()=> (await page.request.get(url+'/api/library')).json();
    async function aligned(stage){
      await page.waitForFunction(stage=>{
        const node=document.getElementById(stage);
        const c=node.querySelector('canvas'),f=node.querySelector('video');
        const [a,b]=[c,f].map(e=>e.getBoundingClientRect());
        if(!f.videoWidth||!a.height||Math.abs(a.width-b.width)+Math.abs(a.height-b.height)+
            Math.abs(a.left-b.left)+Math.abs(a.top-b.top)>1||Math.abs(c.height-b.height)>1)return false;
        const scale=Math.min(b.width/f.videoWidth,b.height/f.videoHeight);
        const x=c.width/2-.1*scale*f.videoWidth,y=c.height/2-.22*scale*f.videoHeight;
        return c.getContext('2d').getImageData(Math.round(x),Math.round(y),1,1).data[3]>0;
      },stage);
    }
    for(const [stage,landscape] of [['miniStage',false],['stage',true]]){
      if(landscape){
        await click('#swingsTab');
        await click('[data-menu="2"]');
        await click('#swingChoices button:first-child');
        await page.waitForSelector('#layers');
      }
      await aligned(stage);
      await click('#'+stage+' .expand');
      await page.waitForSelector('#'+stage+'.expanded');
      await aligned(stage);
      await click('#'+stage+' .jumps button:nth-child(3)');
      await click('#'+stage+' [data-step="1"]');
      assert.ok(Math.abs((await page.locator('#'+stage+' video').evaluate(v=>v.currentTime))-2-1/120)<.002);
      await page.setViewportSize({width:390,height:810});
      await aligned(stage);
      const skeleton='#'+(landscape?'reviewSkeleton':'homeSkeleton');
      await click(skeleton);
      assert.equal(await page.isChecked(skeleton),false);
      await click(skeleton);
      await aligned(stage);
      await click('#'+stage+' .expand');
      await page.setViewportSize({width:1536,height:730});
      await aligned(stage);
    }
    await click('#swingsTab');
    await click('[data-menu="0"]');
    await click('#swingChoices button:has-text("Analyse")');
    await page.waitForSelector('#coachConsent');
    assert.equal(await page.locator('#coachSheets img').evaluate(i=>i.naturalHeight),852);
    await page.selectOption('#coachFocus','Balance');
    assert.ok(!await page.isVisible('#coachConsent'));
    await click('#refreshCoach');
    await click('#sendReview');
    await click('#coachBox .close');
    await click('#swingsTab');
    await click('#historyBtn');
    await page.waitForSelector('#pastReviews section');
    assert.match(await page.textContent('#pastReviews'),/Sample response for Balance/);
    await click('#historyBox .close');
    await click('[data-menu="0"]');
    await click('#swingChoices button:has-text("Remove video")');
    await click('#removeBox .closeRemoval');
    assert.equal((await state()).rev,3);
    await click('[data-menu="0"]');
    await click('#swingChoices button:has-text("Remove video")');
    await Promise.all([page.waitForEvent('load'),click('#removeConfirm')]);
    await page.waitForSelector('[data-menu="1"]');
    const kept=(await state()).state.tests[0].shots[1];
    assert.ok(kept.monitor&&!kept.clip);
    await click('#selectSwings');
    await click('[data-clip="0"]');
    await click('[data-clip="1"]');
    await click('#manageSwings');
    await click('#swingChoices button:has-text("Delete swings")');
    await Promise.all([page.waitForEvent('load'),click('#removeConfirm')]);
    await page.waitForSelector('#gallery .panel');
    assert.equal((await state()).state.tests.length,1);
    assert.deepEqual(errors,[]);
    console.log('Both replay players aligned, 120 fps stepping, rotation, coaching, cancel, detach and bulk delete passed.');
  }finally{
    if(browser)await browser.close();
    app.kill();
  }
})().catch(e=>{console.error(e);process.exitCode=1;});

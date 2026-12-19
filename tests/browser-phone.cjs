"use strict";
// Local-only integration test. A synthetic JPEG stands in for the rear camera.
const {chromium}=require('playwright');
const assert=require('node:assert/strict');
const {spawn}=require('node:child_process');
const {once}=require('node:events');
const path=require('node:path');

(async()=>{
  const app=spawn('python3',['-u','-c',`
import server,tempfile
from pathlib import Path
with tempfile.TemporaryDirectory() as d:
    server.DATA=Path(d)
    server.LAN=None
    server.HTTPS_HOST=''
    server.initialize()
    (server.DATA/'android').mkdir()
    (server.DATA/'android'/'Rangebook-2.apk').write_bytes(b'test')
    with server.LocalServer(('127.0.0.1',0),server.Handler) as http:
        print(http.server_port)
        try: http.serve_forever()
        except KeyboardInterrupt: pass
`],{cwd:path.join(__dirname,'..')});
  let browser;
  try{
    const [port]=await once(app.stdout,'data');
    const base='http://127.0.0.1:'+port.toString().trim();
    browser=await chromium.launch({executablePath:process.env.CHROMIUM||'/usr/bin/chromium'});
    const page=await browser.newPage({viewport:{width:390,height:815}});
    page.setDefaultTimeout(6000);
    const errors=[];
    page.on('pageerror',error=>errors.push(error.message));
    await page.goto(base);
    const link=page.getByRole('link',{name:'Download Android app'});
    await link.waitFor();
    const rect=await link.boundingBox();
    assert.ok(rect.height>=44 && rect.y+rect.height<=815 && rect.x>=0 && rect.x+rect.width<=390);
    const [download]=await Promise.all([page.waitForEvent('download'),link.click()]);
    assert.equal(download.suggestedFilename(),'Rangebook.apk');
    assert.equal(await download.failure(),null);
    assert.equal(page.url(),base+'/');
    await page.click('#androidFoot');
    assert.match(await page.textContent('#apk'),/Build 2/);
    const apk=await page.request.get(base+'/Rangebook.apk');
    assert.equal(apk.headers()['content-type'],'application/vnd.android.package-archive');
    assert.equal(await apk.text(),'test');
    const flag=await page.getAttribute('link[rel="icon"]','href');
    assert.equal(flag,'flag.svg');
    assert.equal((await page.request.get(base+'/'+flag)).headers()['content-type'],'image/svg+xml');
    const jpeg=await page.screenshot({type:'jpeg',quality:40});
    const result=await page.request.post(base+'/api/p/1/phone/preview',{
      headers:{'X-Rangebook':'local','Content-Type':'image/jpeg'},data:jpeg});
    assert.equal(result.status(),200);
    await page.waitForFunction(()=>document.querySelector('#phoneView').naturalWidth===390);
    await page.waitForFunction(()=>document.querySelector('#phoneView').hidden);
    await page.click('#phoneRefresh');
    await page.waitForSelector('#swingsTab[aria-pressed=true]');
    await page.setViewportSize({width:1536,height:730});
    await page.click('#liveBtn');
    await page.click('#androidLive');
    await page.waitForSelector('#phoneBox[open]');
    assert.deepEqual(errors,[]);
    console.log('Flag, APK, preview, expiration and reload passed.');
  }finally{
    if(browser)await browser.close();
    app.kill('SIGINT');
  }
})().catch(error=>{console.error(error);process.exitCode=1;});

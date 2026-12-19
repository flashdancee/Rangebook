"use strict";
const test=require('node:test');
const assert=require('node:assert/strict');
const fs=require('node:fs');
const path=require('node:path');
const Lab=require('../web/core');
const Rounds=require('../web/rounds');
const range=Lab.parseCSV(fs.readFileSync(path.join(__dirname,'../examples/range.csv'),'utf8'));
const map={carry:2,side:3,club:0,onlyClub:'I7',group:4,unit:'yd',flip:false};
test('BOM, quoted comma, literal timestamp, left suffix, deduplication, unknown zero columns',()=>{
  const line='s1,"Range, 1","Saturday, Jan 1, 2000 (08:25)","=""08:28:17.123""",DR,1,125.2,10.0 L,4.2° R,0.0';
  const data=Lab.parseCSV('\ufeffShot Key,Course Name,Round Date,Shot Time,Club Name,Hole,Carry Dist (yd),Offline (yd),HLA,Club Speed (mph)\r\n'+line+'\r\n'+line);
  const r=Rounds.parse(data);
  assert.equal(r.duplicate,1);assert.equal(r.shots.length,1);
  assert.equal(r.shots[0].course,'Range, 1');assert.equal(r.shots[0].time,'08:28:17.123');
  assert(r.missing.includes('Club Speed (mph)'));
  assert.equal(Rounds.stats(r.shots,10).rlInside,1);
  assert.equal(Rounds.stats(r.shots,5).wideLeft,1);
});
test('missing values never count as straight shots or paired data',()=>{
  assert.equal(Rounds.readValue(''),null);
  assert.equal(Rounds.readValue('3.4° L'),-3.4);
  assert.equal(Rounds.readValue('0.0'),0);
  assert.equal(Rounds.readTime('=SUM(A1)'), '');
  const a=Rounds.stats([{side:null,hla:3},{side:7,hla:null}]);
  assert.equal(a.pairs,0);assert.equal(a.within,1);assert.equal(a.sides,1);
});
test('range sample scores 4 against 8 and excludes a video-only swing',()=>{
  const {shots,skipped}=Lab.convert(range,map);
  assert.equal(shots.length,20);assert.equal(skipped,0);
  shots.push({carry:null,side:null,group:'A'});
  const session={shots,target:150,radius:10};
  assert.equal(Lab.summarize(session,'A').hits,4);
  assert.equal(Lab.summarize(session,'B').hits,8);
  assert.equal(Lab.summarize(session).n,20);
  assert.match(Lab.advice(session)[1],/40 percentage points/);
});
test('metric conversion, explicit L/R before sign choice, other clubs, invalid rows',()=>{
  const data=Lab.parseCSV('Club;Index;Carry;Side;Group\nI7;1;91,44;1 R;B\nI7;2;70;2;A\nDR;3;150;3;A\nI7;4;;5;A\nI7;5;80;0;bad');
  const r=Lab.convert(data,{...map,unit:'m',flip:true});
  assert.equal(r.filtered,1);assert.equal(r.skipped,2);assert.equal(r.shots.length,2);
  assert(Math.abs(r.shots[0].carry-100)<1e-9);
  assert(r.shots[0].side>0&&r.shots[1].side<0);
  assert.throws(()=>Lab.convert(data,{...map,side:2}));
  assert.throws(()=>Lab.parseCSV('A,B\n"unfinished,3'));
});
test('time ordering and median math',()=>{
  assert.equal(Lab.tempo([0,.8,null]),null);
  assert.equal(Lab.tempo([0,1,1]),null);
  assert.equal(Lab.tempo([0,.75,1]).ratio,3);
  assert.equal(Lab.median([14,8,9,2]),8.5);
  assert.equal(Lab.median([]),null);
});
test('motion and audio cues are measured independently',()=>{
  const quiet=new Float32Array(1000);
  assert.equal(Lab.findTransient(quiet,1000),null);
  quiet.fill(.4,500,505);assert.equal(Lab.findTransient(quiet,1000),.5);
  const frame=new Uint8ClampedArray(8);
  assert.equal(Lab.motionFraction(frame,frame),0);
  assert.equal(Lab.motionFraction(frame,[255,255,255,0,0,0,0,0]),.5);
});
test('fairway scoring ignores carry and includes equal left and right boundaries',()=>{
  const t={target:null,radius:20,shots:[{carry:200,side:20},{carry:80,side:-20},{carry:260,side:20.1},{carry:201,side:-25}]};
  const a=Lab.summarize(t);
  assert.equal(a.hits,2);assert.equal(a.left,1);assert.equal(a.right,1);
  assert.equal(a.long,0);assert.equal(a.short,0);assert.equal(a.carry,200.5);
});
test('crossing the aim line can still finish inside the requested window',()=>{
  const sample=[{hla:3,side:-4},{hla:-1,side:-23},{hla:8,side:-11},{hla:5,side:8}];
  const ten=Rounds.stats(sample,10),twenty=Rounds.stats(sample,20);
  assert.equal(ten.rightLeft,2);assert.equal(ten.rlInside,1);
  assert.equal(twenty.rightLeft,2);assert.equal(twenty.rlInside,2);
  assert.equal(twenty.wideLeftStart,1);assert.equal(twenty.wideLeft,1);
});

test('carry uses full readings, preserves sign symmetry and leaves measured results alone',()=>{
  const shot={kind:'full',speed:69,vla:13,axis:0,spin:2600};
  const yardage=Lab.carryYards(shot);
  assert.ok(yardage>220&&yardage<275);
  assert.ok(Lab.carryYards({...shot,axis:55})<yardage);
  assert.equal(Lab.carryYards({...shot,axis:-55}),Lab.carryYards({...shot,axis:55}));
  for(const invalid of [{kind:'putt'},{vla:-1},{spin:0},{axis:null},{speed:Infinity}])
    assert.equal(Lab.carryYards({...shot,...invalid}),null);
  assert.equal(Lab.measured({monitor:shot,carry:null,side:null}),false);
});
test('user markers win and Square timing never leaks into unrelated video',()=>{
  const result={summary:{events:{times:[0,1,2]}}};
  assert.equal(Lab.impact(8,3,result,1.9).time,3);
  assert.equal(Lab.impact(8,null,result,null).time,2);
  assert.equal(Lab.impact(8,null,result,1.9).time,6.1);
  assert.equal(Lab.impact(8,null,null,null),null);
  assert.equal(Lab.impact(1,2,null,1.9),null);
  const frames=[[5.85,.28],[6.16,.57],[6.35,.29]].map(([time,y])=>[time,{15:[.5,y,.8]}]);
  assert.equal(Lab.impact(8,null,{frames},1.9).time,6.16);
});

test('phone replay begins before takeaway and keeps non-overlapping saves selectable',()=>{
  const group={phoneSession:'one',club:'Driver',cue:'Face on'};
  const late={s:{clip:{}},group,added:15000};
  const square={s:{monitor:{},clip:{}},group,added:10500};
  assert.equal(Lab.defaultReplay([late,square]),1);
  assert.equal(Lab.defaultReplay([square,late]),0);
  assert.equal(Lab.defaultReplay([late,{...square,added:7000}]),0);
  assert.equal(Lab.defaultReplay([late,{...square,group:{...group,phoneSession:'two'}}]),0);
  const data={summary:{events:{times:[8.9,9.6,10.1,10.7]}}};
  const marks=[null,null,null];
  assert.ok(Lab.replayStart(20.55,marks,data,10.45)<8.9);
  assert.ok(Lab.replayStart(20.55,marks,null,10.45)>7);
  assert.equal(Lab.replayStart(5.6,marks,null,null),0);
  assert.equal(Lab.replayStart(21,[3,4,5],data,10.45),2.4);
});

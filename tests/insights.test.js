"use strict";
const test=require('node:test');
const assert=require('node:assert/strict');
const I=require('../web/insights');
const marks=[0,.7,1];
const make=(i,view='Face on',club='7 iron')=>({
  carry:130+i*2,side:-i,clip:{id:String(i),marks,
    review:{marks:marks.slice(),club,view,ratio:1+i*.1,head:10-i,lean:15,reference:true}}
});
const range=shots=>({shots,club:'I7',source:'Square Home',target:150});

test('nose path uses image aspect and skips weak landmarks',()=>{
  const data={summary:{fps:10,aspect:2},frames:Array.from({length:11},(_,i)=>[i/10,[[.5+i/100,.5,.9]],[15]])};
  const result=I.measure(data,marks);
  assert.ok(Math.abs(result.head-20)<.001);
  assert.equal(result.lean,15);
  assert.ok(Math.abs(result.ratio-7/3)<.001);
  data.frames.slice(1,6).forEach(f=>f[1][0][2]=.2);
  assert.equal(I.measure(data,marks).head,null);
  assert.equal(I.measure(data,[0,1,.5]),null);
  assert.equal(I.measure(data,[0,1,2]),null);
  assert.equal(I.point([2,.5,1]),null);
});

test('baseline needs three other unique reviewed clips in the same club and view',()=>{
  const valid=[make(1),make(2),make(3),make(4)];
  const stale=make(7);stale.clip.review.marks[1]=.5;
  const copy={...range(valid),videoOnly:true};
  const {references}=I.history([copy,range([...valid,make(5,'Down the line'),make(6,'Face on','driver'),stale])],'7i','Face on','1');
  assert.equal(references.length,3);
  assert.equal(I.history([copy],'7i','','1').references.length,0);
  const baseline=I.compare(valid[2].clip.review,references);
  assert.equal(baseline.score,100);
  assert.equal(baseline.baseline.head,7);
  assert.equal(I.compare({ratio:1.3,head:7},references.slice(0,2)).score,null);
  assert.equal(I.compare({ratio:1.3},references).score,null);
  assert.equal(I.compare({ratio:3,head:40,lean:45},references).score,0);
});

test('correlations isolate context, use absolute misses and reject ambiguous pairings',()=>{
  const eight=Array.from({length:8},(_,i)=>make(i));
  const course={shots:[{...make(9),course:'Test links',club:'I7'}]};
  const different={...range([make(10)]),target:180};
  const history=extras=>I.history([range(eight),course,different,...extras],'7 iron','Face on','0').groups;
  const groups=history([]);
  assert.deepEqual(groups.map(g=>g.count),[8,1,1]);
  const [carry,miss,head]=groups[0].correlations;
  assert.ok(carry.r>.999&&miss.r>.999&&head.r<-.999);
  const overlap=history([range([make(3)])]);
  assert.equal(overlap[0].count,7);
  assert.equal(overlap[0].correlations[0].r,null);
  assert.equal(I.pearson(eight.map(s=>[s.carry,10])),null);
  assert.equal(I.history([range(eight)],'Driver','Face on','0').groups.length,0);
});
test('Square sessions use actual ball speed and launch even without simulator carry',()=>{
  const shots=Array.from({length:8},(_,i)=>({...make(i),carry:null,side:null,
    monitor:{speed:20+i,vla:30-i,hand:'LH'}}));
  const [g]=I.history([{club:'7 iron',source:'Square practice',videoOnly:true,shots}],'7I','Face on','1').groups;
  assert.equal(g.count,8);
  assert.equal(g.correlations[0].y,'speed');
  assert.ok(g.correlations[0].r>.999);
  assert.ok(g.correlations[1].r<-.999);
});

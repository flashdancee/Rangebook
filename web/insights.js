"use strict";
// Pure, local calculations. A single clip can appear in multiple sessions.
const Insights = ((lab)=>{
  const canonical = name => {
    const key=String(name||'').toLowerCase().replace(/[^a-z0-9]/g,'');
    const iron=key.match(/^(?:i(\d)|(\d)(?:iron|i))$/);
    if(iron)return 'iron'+(iron[1]||iron[2]);
    return ({dr:'driver',w3:'3wood',h3:'3hybrid',pw:'pitchingwedge',sw:'sandwedge',
      gw:'gapwedge',lw:'lobwedge'})[key]||key;
  };
  const point=p=>p&&p[2]>=.5&&p[0]>=0&&p[0]<=1&&p[1]>=0&&p[1]<=1?p:null;
  const near=(data,t)=>Math.min(data.frames.length-1,Math.max(0,Math.round(t*data.summary.fps)));
  function measure(data,marks){
    const timing=lab.tempo(marks);
    if(!timing||marks[2]>data.frames.at(-1)[0]+1/data.summary.fps)return null;
    const begin=near(data,marks[0]), end=near(data,marks[2]);
    if(end-begin<3)return null;
    const span=data.frames.slice(begin,end+1);
    const heads=span.map(f=>point(f[1]?.[0]));
    const origin=heads[0],seen=heads.filter(Boolean);
    const head=origin&&seen.length>=.7*span.length?
      100*Math.max(...seen.map(p=>Math.hypot((p[0]-origin[0])*data.summary.aspect,p[1]-origin[1]))):null;
    const lean=lab.median(span.slice(0,3).map(f=>f[2]?.[0]).filter(Number.isFinite));
    return {ratio:timing.ratio,head,lean};
  }
  // Require an explicit choice of reference and exclude the swing under review.
  const scales={ratio:.8,head:8,lean:20};
  function compare(value,records){
    const baseline={},losses={};
    for(const [key,scale] of Object.entries(scales)){
      const sample=records.map(r=>r[key]).filter(Number.isFinite);
      if(sample.length<3)continue;
      baseline[key]=lab.median(sample);
      if(Number.isFinite(value[key]))losses[key]=Math.min(1,Math.abs(value[key]-baseline[key])/scale);
    }
    const deviations=Object.values(losses);
    const score=deviations.length>=2?Math.round(100*(1-deviations.reduce((s,v)=>s+v,0)/deviations.length)):null;
    return {baseline,score,losses};
  }
  function pearson(pairs){
    if(pairs.length<8)return null;
    const mean=i=>pairs.reduce((s,p)=>s+p[i],0)/pairs.length;
    const mx=mean(0),my=mean(1);
    let xx=0,yy=0,xy=0;
    for(const [x,y] of pairs){
      xx+=(x-mx)**2;yy+=(y-my)**2;xy+=(x-mx)*(y-my);
    }
    return xx<1e-10||yy<1e-10?null:Math.max(-1,Math.min(1,xy/Math.sqrt(xx*yy)));
  }
  function history(groups,club,view,id){
    const references=new Map(),rows=new Map(),paired=new Set(),ambiguous=new Set();
    const key=canonical(club);
    if(!key||key==='unspecified'||!['Face on','Down the line'].includes(view))return {references:[],groups:[]};
    for(const g of groups){
      if(!g)continue;
      for(const shot of g.shots){
        const clip=shot.clip, r=clip?.review;
        if(!clip)continue;
        const live=Number.isFinite(shot.monitor?.speed)&&Number.isFinite(shot.monitor?.vla);
        const measured=live||(!g.videoOnly&&lab.measured(shot));
        if(measured){
          if(paired.has(clip.id))ambiguous.add(clip.id);
          paired.add(clip.id);
        }
        if(!r||r.view!==view||canonical(r.club)!==key||
            canonical(shot.club||g.club)!==key||!r.marks.every((v,i)=>v===clip.marks[i]))continue;
        if(r.reference&&clip.id!==id)references.set(clip.id,r);
        if(!measured)continue;
        const label=live?g.source+' · '+shot.monitor.hand:shot.course?'GSPro · course play':
          (g.source||'Manual')+' · '+(g.target==null?'fairway':g.target+' yd target');
        if(!rows.has(label))rows.set(label,new Map());
        const outcome=live?{speed:shot.monitor.speed/.44704,launch:shot.monitor.vla}:
          {carry:shot.carry,offline:Math.abs(shot.side)};
        rows.get(label).set(clip.id,{...r,...outcome});
      }
    }
    const results=[];
    for(const [label,items] of rows){
      const valid=Array.from(items).filter(([k])=>!ambiguous.has(k)).map(([,v])=>v);
      if(!valid.length)continue;
      const correlations=[];
      const outcomes='speed' in valid[0]?['speed','launch']:['carry','offline'];
      for(const x of ['ratio','head'])for(const y of outcomes){
        const pairs=valid.filter(v=>Number.isFinite(v[x])&&Number.isFinite(v[y])).map(v=>[v[x],v[y]]);
        correlations.push({x,y,n:pairs.length,r:pearson(pairs)});
      }
      results.push({label,count:valid.length,correlations});
    }
    return {references:[...references.values()],groups:results.sort((a,b)=>b.count-a.count)};
  }
  return {canonical,point,near,measure,compare,pearson,history};
})(typeof module!=='undefined'?require('./core.js'):window.Lab);
if(typeof module!=='undefined')module.exports=Insights;

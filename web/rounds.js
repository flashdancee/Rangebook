"use strict";
var Lab = typeof module !== "undefined" ? require("./core.js") : window.Lab;
// PlayerShots is course history. Retain shot identity, context and missingness.
// CSV cells are always handled as text. The timestamp wrapper is parsed literally.
const Rounds = (() => {
  function readValue(value) {
    const match = String(value ?? '').trim().match(/^([+-]?(?:\d+(?:\.\d*)?|\.\d+))°?\s*([LR])?$/i);
    if (!match) return null;
    const n = Number(match[1]);
    if (!Number.isFinite(n)) return null;
    return match[2] ? Math.abs(n)*(match[2].toUpperCase()==='L'?-1:1) : n;
  }
  function readTime(value) {
    const literal = value?.match(/^="(\d{2}:\d{2}:\d{2}(?:\.\d{1,3})?)"$/)?.[1] ?? value;
    return /^\d{2}:\d{2}:\d{2}(\.\d{1,3})?$/.test(literal) ? literal : '';
  }
  const matches = headers => ['Shot Key','Course Name','Round Date','Shot Time','Club Name','Hole'].every(k=>headers.includes(k));
  const fields = ['Club Speed (mph)','Smash Factor','Club AoA','Club Path','Face to Path','Face to Target','Club Lie','Club Loft','Speed at Impact','Vertical Impact','Horizontal Impact','Closure Rate'];
  function parse(data) {
    if(!matches(data.headers)) throw Error('Expected a GSPro PlayerShots export.');
    if(!['Carry Dist (yd)','Offline (yd)','HLA'].every(k=>data.headers.includes(k))) throw Error('This course export needs the PlayerShots yard format, with HLA, Carry Dist (yd) and Offline (yd).');
    const seen = new Set(), shots = [], available = new Set();
    let duplicate=0, skipped=0;
    for (const row of data.rows) {
      const get = key => row[data.headers.indexOf(key)];
      const num = key => readValue(get(key));
      const key=get('Shot Key'), club=get('Club Name'), course=get('Course Name'), round=get('Round Date');
      if(!key || !club || !course || !round || row.length!==data.headers.length) {skipped++;continue;}
      if(seen.has(key)){duplicate++;continue;}
      seen.add(key);
      for(const k of fields) if(num(k)) available.add(k);
      shots.push({key,club,course,round,time:readTime(get('Shot Time')),hole:num('Hole'),number:num('Shot Number'),order:num('Global Shot Number'),
        carry:num('Carry Dist (yd)'),side:num('Offline (yd)'),hla:num('HLA'),speed:num('Ball Speed (mph)'),axis:num('Spin Axis'),
        launch:num('VLA'),spin:num('Total Spin'),total:num('Total Dist (yd)')});
    }
    if(!shots.length) throw Error('No complete shot identifiers found.');
    const missing = fields.filter(k=>!available.has(k));
    return {shots,missing,duplicate,skipped};
  }
  const roundId = s => s.course+' · '+s.round;
  function stats(shots, limit=10) {
    const vals = key=>shots.map(s=>s[key]).filter(Number.isFinite);
    const sides=vals('side'), pairs=shots.filter(s=>Number.isFinite(s.hla)&&Number.isFinite(s.side));
    const rightLeft=pairs.filter(s=>s.hla>0 && s.side<0).length;
    const leftRight=pairs.filter(s=>s.hla<0 && s.side>0).length;
    return {n:shots.length, pairs:pairs.length, rightLeft,leftRight, left:sides.filter(n=>n<0).length,right:sides.filter(n=>n>0).length,
      sides:sides.length,within:sides.filter(n=>Math.abs(n)<=limit).length,medianSide:Lab.median(sides), medianHla:Lab.median(vals('hla')),
      wideLeft:sides.filter(n=>n < -limit).length,wideRight:sides.filter(n=>n>limit).length,
      wideLeftStart:pairs.filter(s=>s.side < -limit && s.hla<0).length,wideRightStart:pairs.filter(s=>s.side>limit && s.hla>0).length,
      rlInside:pairs.filter(s=>s.hla>0 && s.side<0 && s.side>=-limit).length,
      lrInside:pairs.filter(s=>s.hla<0 && s.side>0 && s.side<=limit).length,
      medianMiss:Lab.median(sides.map(Math.abs)), zero:vals('carry').filter(n=>n===0).length,
      rounds:new Set(shots.map(roundId)).size, clubs:new Set(shots.map(s=>s.club)).size};
  }
  return {matches,parse,stats,roundId,readValue,readTime};
})();
if(typeof module!=='undefined') module.exports=Rounds;

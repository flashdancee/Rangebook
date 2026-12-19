"use strict";
// Pure calculations shared by the browser and the Node tests.
var Lab = (() => {
  const measured = s => Number.isFinite(s.carry) && Number.isFinite(s.side);
  const miss = (s, target) => target == null ? Math.abs(s.side) : Math.hypot(s.carry - target, s.side);
  const median = values => {
    if (!values.length) return null;
    const sorted = [...values].sort((a,b) => a-b), i = Math.floor(sorted.length/2);
    return sorted.length % 2 ? sorted[i] : (sorted[i-1]+sorted[i])/2;
  };
  function summarize(session, group) {
    const shots = session.shots.filter(s => measured(s) && (!group || s.group === group));
    const errors = shots.map(s => miss(s, session.target));
    return {
      n: shots.length,
      hits: errors.filter(e => e <= session.radius + 1e-8).length,
      miss: median(errors),
      carry: median(shots.map(s => s.carry)),
      side: median(shots.map(s => s.side)),
      short: session.target == null ? 0 : shots.filter(s => s.carry < session.target - session.radius).length,
      long: session.target == null ? 0 : shots.filter(s => s.carry > session.target + session.radius).length,
      left: shots.filter(s => s.side < -session.radius).length,
      right: shots.filter(s => s.side > session.radius).length
    };
  }
  function advice(session) {
    const a = summarize(session,'A'), b = summarize(session,'B'), all = summarize(session);
    if (!all.n) return ['Start with one swing', 'Add a video to a shot and mark takeaway, top and impact. You can track tempo even without a launch monitor.'];
    if (!b.n && a.n >= 5) {
      const [direction, count] = ['short','long','left','right'].map(k=>[k,a[k]]).sort((x,y)=>y[1]-x[1])[0];
      if (count >= a.n * 0.6) {
        const drill = ['short','long'].includes(direction) ? 'Alternate five shots each with this club and the next '+(direction==='short'?'longer':'shorter')+' club in separate tests. Check typical carry before changing your swing.' : 'Check the alignment of the mat and monitor against the target line. Recheck five shots before changing your swing.';
        return ['Check the '+(direction==='long'||direction==='short'?'distance':'target line'), count+' of '+a.n+' stock shots finished more than '+session.radius+' yd '+direction+'. '+drill];
      }
    }
    if (Math.min(a.n,b.n)<5) return ['Build a comparison', 'Log at least five measured shots per group. Alternate your usual swing (A) with one change (B). Keep the club, ball and target fixed.'];
    const delta = b.hits/b.n - a.hits/a.n;
    const better = b.miss < a.miss - 0.05, worse = b.miss > a.miss + 0.05;
    if ((delta>0 && worse) || (delta<0 && better))
      return ['The measures disagree', 'The higher hit rate came with a larger median miss. Check the wide misses on video, then repeat with the same target and radius.'];
    if (Math.abs(delta)<1e-9) return ['Same hit rate', 'Compare the largest misses in each group. Try another set on a different day with the order reversed.'];
    const name = delta>0 ? 'The change' : 'Your stock swing';
    return [name+' hit more often', name+' led by '+Number((Math.abs(delta)*100).toFixed(1))+' percentage points in this session. Repeat on another day with B first. Keep the same target and count every attempt.'];
  }
  function tempo(marks) {
    if (!marks || marks.length!==3 || !marks.every(Number.isFinite)) return null;
    const [start,top,impact] = marks;
    if (!(start>=0 && top>start && impact>top)) return null;
    return {back:top-start, down:impact-top, ratio:(top-start)/(impact-top)};
  }
  // Loud, abrupt energy rises are only navigation cues. The golfer marks actual impact.
  function findTransient(signal, rate) {
    const width = Math.max(1, Math.round(rate*0.005));
    let best = 0, index = null, recent = 0;
    for(let i=0; i+width<=signal.length; i+=width) {
      let power = 0;
      for(let j=i; j<i+width; j++) power += signal[j]*signal[j];
      const rms = Math.sqrt(power/width);
      const rise = rms - recent;
      if (i>rate*0.08 && rms>0.025 && rms>recent*3 && rise>best) {
        best=rise; index=i;
      }
      recent = 0.80*recent + 0.20*rms;
    }
    return index===null ? null : index/rate;
  }
  function parseCSV(raw) {
    const input = raw.replace(/^\uFEFF/,'').replace(/\r\n?/g,'\n');
    const first = input.split('\n',1)[0].replace(/"(?:[^"]|"")*"/g,'');
    const delimiter = [',',';','\t'].sort((a,b)=>first.split(b).length-first.split(a).length)[0];
    const rows = [];
    let row=[],field='',quoted=false;
    for (let i=0;i<=input.length;i++) {
      const ch = input[i] ?? '\n';
      if(ch==='"') {
        if(quoted && input[i+1]==='"'){field+='"';i++;}
        else quoted=!quoted;
      } else if(!quoted && (ch===delimiter || ch==='\n')) {
        row.push(field.trim()); field='';
        if(ch==='\n'){
          if(row.some(Boolean)) rows.push(row);
          row=[];
        }
      } else field+=ch;
    }
    if(quoted || rows.length<2 || rows[0].length<2) throw Error('Use a header row followed by shots, with commas, tabs or semicolons between fields.');
    if(rows.length>5001 || rows[0].length>100) throw Error('Choose a smaller export (at most 5,000 rows and 100 columns).');
    const headers=rows.shift();
    return {headers,rows};
  }
  function number(text) {
    const normalized = String(text ?? '').trim().replace('−','-').replace(',','.');
    return /^[+-]?(?:\d+(?:\.\d*)?|\.\d+)$/.test(normalized) ? Number(normalized) : NaN;
  }
  function convert(data, map) {
    if(map.carry<0 || map.side<0 || map.carry===map.side) throw Error('Choose separate carry and lateral columns.');
    const ids=[map.carry,map.side,map.club,map.group].filter(i=>i>=0);
    if(new Set(ids).size!==ids.length) throw Error('Use each column only once.');
    let skipped=0, filtered=0;
    const shots=[];
    const factor=map.unit==='m'?1/0.9144:1;
    for(const row of data.rows) {
      if(row.length!==data.headers.length){skipped++;continue;}
      if(map.club>=0 && row[map.club]!==map.onlyClub){filtered++;continue;}
      const carry = number(row[map.carry])*factor;
      const lateral = row[map.side].trim().match(/^([+-]?(?:\d+(?:[.,]\d*)?|[.,]\d+))\s*([LR])?$/i);
      let side = lateral ? number(lateral[1]) : NaN;
      if(lateral?.[2]) side=Math.abs(side)*(lateral[2].toUpperCase()==='L'?-1:1);
      else if(map.flip) side=-side;
      side*=factor;
      const group = map.group>=0 ? row[map.group].toUpperCase() : 'A';
      if(!(carry>=0 && carry<=700 && Math.abs(side)<=500 && ['A','B'].includes(group))){skipped++;continue;}
      shots.push({carry,side,group});
    }
    return {shots,skipped,filtered};
  }
  // Fraction of downsampled pixels with a large change in luminance.
  function motionFraction(a,b) {
    let changed=0;
    for(let i=0;i<a.length;i+=4) {
      const delta=(a[i]-b[i])*0.299+(a[i+1]-b[i+1])*0.587+(a[i+2]-b[i+2])*0.114;
      if(Math.abs(delta)>24)changed++;
    }
    return changed/(a.length/4);
  }
  return {median,miss,measured,summarize,advice,tempo,findTransient,parseCSV,convert,motionFraction};
})();
if(typeof module!=='undefined') module.exports=Lab;

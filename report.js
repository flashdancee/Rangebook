"use strict";
// Build a self-contained review outside the static Docker web root.
const fs=require('node:fs');
const path=require('node:path');
const Lab=require('./web/core.js');
const Rounds=require('./web/rounds.js');
const file=process.argv[2];
if(!file) throw Error('Usage: node report.js path/to/PlayerShots.csv');
const r=Rounds.parse(Lab.parseCSV(fs.readFileSync(file,'utf8')));
const web=name=>fs.readFileSync(path.join(__dirname,'web',name),'utf8');
const dir=path.join(__dirname,'private');
fs.mkdirSync(dir,{recursive:true,mode:0o700});
const out=path.join(dir,path.basename(file,path.extname(file))+'-review.html');
for(const s of r.shots)delete s.key;
const doc=web('index.html')
  .replace('href="flag.svg"',()=>'href="data:image/svg+xml,'+encodeURIComponent(web('flag.svg'))+'"')
  .replace('<link rel="stylesheet" href="style.css">',()=>'<style>'+web('style.css')+'</style>')
  .replace(/<script src="([^"]+)"><\/script>/g,(_,src)=>'<script>'+web(src)+'</script>')
  .replace('type="application/json">null',()=> 'type="application/json">'+JSON.stringify(r).replaceAll('<','\\u003c'));
fs.writeFileSync(out,doc,{mode:0o600});
console.log(out,Rounds.stats(r.shots));

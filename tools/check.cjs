const fs=require("node:fs"), vm=require("node:vm"), assert=require("node:assert/strict");
const page=fs.readFileSync(__dirname+"/../index.html","utf8");
let js=page.split("<script>")[1].split("</script>")[0];
new vm.Script(js);
const ctx={base:"https://github.com/FateChopper/NuvioFold/releases"};
vm.runInNewContext(js.slice(js.indexOf('function candidate'),js.indexOf('function render')),ctx);
const release=(tag,force={})=>{const name='NuvioFold-'+tag+'-arm64-v8a.apk'; return {tag_name:tag,prerelease:tag.includes('-'),draft:false,assets:[{state:'uploaded',size:50000000,name,browser_download_url:ctx.base+'/download/'+tag+'/'+name}],...force}};
const a=release("1.1.0-beta.9"), b=release("1.1.0-beta.10"), s=release("1.1.0"), i=release("1.0.2");
const pick=(list,beta=true)=>ctx.candidate(list,beta)?.tag;
assert.equal(pick([]),undefined);
assert.equal(pick([a,b,i]),b.tag_name);
assert.equal(pick([a,b,i],false),i.tag_name);
assert.equal(pick([a,b,s,i]),s.tag_name);
assert.equal(pick([a,b],false),undefined);
assert.equal(pick([release('1.1.0',{draft:true}),release('1.1.0',{prerelease:true}),release('1.1.0-beta.10',{prerelease:false})]),undefined);
assert.equal(pick([release('1.0.1-rc.1'),release('v3.0.0'),release('0.3.2',{assets:[]})]),undefined);
for(const wrong of [{state:'pending'},{size:0},{name:'universal.apk'},{browser_download_url:'https://example.org/unsafe.apk'}]){
 assert.equal(pick([{...s,assets:[{...s.assets[0],...wrong}]}]),undefined)
}
console.log("Page syntax and 11 release selection checks passed")
assert.equal(pick([release('alpha-1'),release('1.2.0-alpha.1'),null]),undefined);
assert.equal(pick([{...s,assets:[null,{...s.assets[0],size:268435457}]}]),undefined);
console.log('Two additional checks passed for source previews, invalid rows and oversized packages')
// Exercise playback logic without a network connection or device media.
const events={}, revoked=[];
const widget=()=>({hidden:true,classList:{add(){},remove(){}},setAttribute(){},scrollIntoView(){}});
const elements=Object.fromEntries(['movie','localVideo','remote','closeVideo','toggle','back10','next10','rate','seek','elapsed','privacy','caption','chooseVideo'].map(k=>[k,widget()]));
const m=elements.movie;
Object.assign(m,{paused:true,currentTime:0,duration:100,playbackRate:1,addEventListener(k,v){events[k]=v},
 play(){this.paused=false;events.play();return Promise.resolve()},pause(){this.paused=true;events.pause()},
 removeAttribute(){this.src=''},load(){this.currentTime=0}});
const phone={...widget(),dataset:{mode:'open'}};
const playerCtx={el:id=>elements[id],document:{querySelector:()=>phone},
 URL:{createObjectURL:()=>'blob:local-movie',revokeObjectURL:u=>revoked.push(u)},captions:{open:'Open',table:'Tabletop',book:'Book'}};
vm.runInNewContext(js.slice(js.indexOf('const phone='),js.indexOf("const repo=")),playerCtx);
elements.localVideo.files=[{type:'video/webm'}];elements.localVideo.onchange();
assert.ok(m.controls&&!m.hidden&&!m.paused);assert.equal(m.src,'blob:local-movie');
m.currentTime=45.5;
for(const mode of ['table','book','open']){
 phone.dataset.mode=mode;playerCtx.layout();
 assert.equal(m.controls,mode==='open');assert.equal(elements.remote.hidden,mode==='open');
 assert.equal(m.currentTime,45.5);assert.equal(m.paused,false);assert.equal(m.src,'blob:local-movie')
}
elements.back10.onclick();assert.equal(m.currentTime,35.5);
elements.next10.onclick();assert.equal(m.currentTime,45.5);
elements.seek.oninput({target:{value:'98'}});elements.next10.onclick();assert.equal(m.currentTime,100);
elements.rate.onclick();assert.equal(m.playbackRate,1.25);
elements.toggle.onclick();assert.equal(m.paused,true);
elements.closeVideo.onclick();assert.deepEqual(revoked,['blob:local-movie']);assert.ok(m.hidden);
assert.equal(playerCtx.clock(3661),'1:01:01');
console.log("Player event simulation passed for local loading, three layouts, seek, speed, pause and cleanup")

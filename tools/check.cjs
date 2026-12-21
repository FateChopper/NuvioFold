const fs=require("node:fs"), vm=require("node:vm"), assert=require("node:assert/strict");
const page=fs.readFileSync(__dirname+"/../index.html","utf8");
let js=page.split("<script>")[1].split("</script>")[0];
new vm.Script(js);
const ctx={base:"https://github.com/FateChopper/NuvioFold/releases"};
vm.runInNewContext(js.slice(js.indexOf('function candidate'),js.indexOf('function render')),ctx);
const release=(tag,force={})=>{const name='NuvioFold-'+tag+'-arm64-v8a.apk'; return {tag_name:tag,prerelease:tag.includes('-'),draft:false,assets:[{state:'uploaded',size:50000000,name,browser_download_url:ctx.base+'/download/'+tag+'/'+name}],...force}};
const alpha=release('1.2.0-alpha.6'),beta=release('1.2.0-beta.1'),stable=release('1.2.0');
const pick=(list,previews=true)=>ctx.candidate(list,previews)?.tag;
const canonical=alpha.assets[0].browser_download_url;
const readme=fs.readFileSync(__dirname+'/../README.md','utf8');
assert.deepEqual([...page.matchAll(/href="([^"]+\.apk)"/g)].map(m=>m[1]),[canonical]);
assert.deepEqual([...readme.matchAll(/\]\(([^)\s]+\.apk)\)/g)].map(m=>m[1]),[canonical]);
for(const text of [page,readme]){
 assert.ok(text.includes(canonical+'.sha256'));
 assert.ok(text.includes(ctx.base+'/download/'+alpha.tag_name+'/NuvioFold-Mobile-source.zip'));
 assert.ok(text.includes(ctx.base+'/tag/'+alpha.tag_name));
 assert.ok(text.includes('com.nuviofold.mobile'));
 assert.ok(!text.includes('Nuvio Fold Alpha 2'));
}
assert.match(page,/data-channel="previews" aria-pressed="true"/);
assert.match(js,/let channel='previews'/);
assert.equal(pick([]),undefined);
assert.equal(pick([release('1.2.0-alpha.4'),alpha,release('1.2.0-alpha.3')]),alpha.tag_name);
const legacy=['alpha-1','1.2.0-alpha.1','1.2.0-alpha.2','1.1.0-beta.9','1.1.0'].map(t=>release(t));
assert.equal(pick(legacy),undefined);
assert.equal(pick(legacy,false),undefined);
assert.equal(pick([...legacy,alpha]),alpha.tag_name);
assert.equal(pick([alpha,beta],false),undefined);
assert.equal(pick([beta,alpha]),beta.tag_name);
assert.equal(pick([alpha,stable,beta]),stable.tag_name);
const latest=release('1.2.1-alpha.1');
assert.equal(pick([stable,beta,latest]),latest.tag_name);
assert.equal(pick([latest,beta,stable],false),stable.tag_name);
for(const stage of ['alpha','beta']){
 const nine=release('1.2.0-'+stage+'.9'),ten=release('1.2.0-'+stage+'.10');
 assert.equal(pick([ten,nine]),ten.tag_name);
 assert.equal(pick([nine,ten]),ten.tag_name);
}
assert.equal(pick([release('1.10.0-alpha.3'),release('1.9.99')]),'1.10.0-alpha.3');
assert.equal(pick([release('1.2.0',{draft:true}),release('1.2.0',{prerelease:true}),
 release('1.2.0-beta.1',{prerelease:false}),release('1.2.0-alpha.6',{prerelease:false})]),undefined);
for(const bad of ['v3.0.0','1.2.0-alpha.0','1.2.1-alpha.01','1.2.0-rc.1','1.3.0-alpha.3+local','1.3.0-BETA.1','02.0.0']){
 assert.equal(pick([release(bad)]),undefined);
}
for(const wrong of [{state:'pending'},{size:0},{size:268435457},{name:'universal.apk'},{browser_download_url:'https://example.org/unsafe.apk'}]){
 assert.equal(pick([{...stable,assets:[{...stable.assets[0],...wrong}]},alpha]),alpha.tag_name);
}
assert.equal(pick([null,{},release('2.0.0',{assets:[]}),{...stable,assets:[null]}, {...stable,assets:stable.assets.concat(stable.assets)}]),undefined);
const links={action:{},status:{},detail:{}};
const renderCtx={...ctx,el:id=>links[id],channel:'previews',items:[stable,latest],failed:false};
vm.runInNewContext(js.slice(js.indexOf('function render'),js.indexOf("for(const b of document.querySelectorAll('[data-channel]')")),renderCtx);
renderCtx.render();
assert.equal(links.action.href,ctx.base+'/tag/'+latest.tag_name);
renderCtx.channel='stable';
renderCtx.render();
assert.equal(links.action.href,ctx.base+'/tag/'+stable.tag_name);
renderCtx.items=null;
renderCtx.failed=true;
renderCtx.render();
assert.equal(links.action.href,ctx.base);
console.log('Page syntax, Alpha 6 links, release selection and channel switching passed');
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

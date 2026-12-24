const fs=require("node:fs"), vm=require("node:vm"), assert=require("node:assert/strict");
const page=fs.readFileSync(__dirname+"/../index.html","utf8");
let js=page.split("<script>")[1].split("</script>")[0];
new vm.Script(js);
const ctx={base:"https://github.com/FateChopper/NuvioFold/releases"};
vm.runInNewContext(js.slice(js.indexOf('function parse'),js.indexOf('function offer')),ctx);
const release=(tag,force={})=>{const name='NuvioFold-'+tag+'-arm64-v8a.apk'; return {tag_name:tag,prerelease:tag.includes('-'),draft:false,assets:[{state:'uploaded',size:50000000,name,browser_download_url:ctx.base+'/download/'+tag+'/'+name}],...force}};
const alpha=release('1.2.0-alpha.6'),beta=release('1.2.0-beta.1'),stable=release('1.2.0');
const pick=(list,minimum='1.2.0-alpha.3')=>ctx.candidate(list,minimum)?.tag;
const canonical=alpha.assets[0].browser_download_url;
const testBuild='https://github.com/FateChopper/NuvioFold/raw/claude/project-thread-ta69g7/NuvioFold-1.2.0-alpha.8-TEST.apk';
const readme=fs.readFileSync(__dirname+'/../README.md','utf8');
// The page offers the current test build. The README offers the last signed release.
assert.deepEqual([...page.matchAll(/href="([^"]+\.apk)"/g)].map(m=>m[1]),[testBuild]);
assert.deepEqual([...readme.matchAll(/\]\(([^)\s]+\.apk)\)/g)].map(m=>m[1]),[canonical]);
for(const text of [page,readme])assert.ok(text.includes(ctx.base+'/tag/'+alpha.tag_name));
assert.ok(readme.includes(canonical+'.sha256'));
assert.ok(readme.includes(ctx.base+'/download/'+alpha.tag_name+'/NuvioFold-Mobile-source.zip'));
assert.ok(readme.includes('com.nuviofold.mobile'));
assert.match(page,/<code>[a-f0-9]{64}<\/code>/);
for(const [,file] of page.matchAll(/(?:src|href|poster)="(site\/[^"]+)"/g))assert.ok(fs.existsSync(__dirname+'/../'+file),file);
assert.equal(pick([]),undefined);
assert.equal(pick([release('1.2.0-alpha.4'),alpha,release('1.2.0-alpha.3')]),alpha.tag_name);
// Only a signed release at least as new as the test build may replace it.
assert.equal(pick([alpha,release('1.2.0-alpha.7')],'1.2.0-alpha.8'),undefined);
assert.equal(pick([alpha,release('1.2.0-alpha.8')],'1.2.0-alpha.8'),'1.2.0-alpha.8');
const legacy=['alpha-1','1.2.0-alpha.1','1.2.0-alpha.2','1.1.0-beta.9','1.1.0'].map(t=>release(t));
assert.equal(pick(legacy),undefined);
assert.equal(pick([...legacy,alpha]),alpha.tag_name);
assert.equal(pick([beta,alpha]),beta.tag_name);
assert.equal(pick([alpha,stable,beta]),stable.tag_name);
const latest=release('1.2.1-alpha.1');
assert.equal(pick([stable,beta,latest]),latest.tag_name);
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
// A signed release takes over the button, the version line and the notes.
const parts=Object.fromEntries(['get','facts','testNotes','signed','checksum'].map(k=>[k,{append(n){this.link=n}}]));
const offerCtx={...ctx,el:id=>parts[id],document:{createElement:()=>({})}};
vm.runInNewContext(js.slice(js.indexOf('function offer'),js.indexOf('async function load')),offerCtx);
offerCtx.offer(null);
assert.equal(parts.get.href,undefined);
const next=release('1.2.0-alpha.8');
offerCtx.offer(ctx.candidate([next],'1.2.0-alpha.8'));
assert.equal(parts.get.href,next.assets[0].browser_download_url);
assert.equal(parts.facts.link.href,ctx.base+'/tag/'+next.tag_name);
assert.ok(parts.signed.hidden&&parts.checksum.hidden);
console.log('Page syntax, download link, page files and release selection passed');

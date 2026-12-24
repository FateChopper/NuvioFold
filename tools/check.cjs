const fs=require("node:fs"), vm=require("node:vm"), assert=require("node:assert/strict");
const root=__dirname+'/../',page=fs.readFileSync(root+'index.html','utf8'),readme=fs.readFileSync(root+'README.md','utf8');
new vm.Script(page.split('<script>')[1].split('</script>')[0]);
// The page offers the project's own newest build. The README offers the last signed release.
const build='site/NuvioFold-round-27.apk';
const signed='https://github.com/FateChopper/NuvioFold/releases/download/1.2.0-alpha.6/NuvioFold-1.2.0-alpha.6-arm64-v8a.apk';
assert.deepEqual([...page.matchAll(/href="([^"]+\.apk)"/g)].map(m=>m[1]),[build]);
assert.ok(!page.includes('/releases'),'The page must not send people to GitHub releases');
const digest=require('node:crypto').createHash('sha256').update(fs.readFileSync(root+build)).digest('hex');
assert.ok(page.includes('<code>'+digest+'</code>'),'The checksum must match the hosted APK');
assert.deepEqual(fs.readdirSync(root+'site').filter(f=>f.endsWith('.apk')).map(f=>'site/'+f),[build]);
// Installed apps read this to update themselves. tools/site_update.py writes it.
const offered=JSON.parse(fs.readFileSync(root+'site/update.json','utf8')).builds;
assert.deepEqual(offered.map(({file,size,sha256})=>({file:'site/'+file,size,sha256})),
  [{file:build,size:fs.statSync(root+build).size,sha256:digest}],'Run tools/site_update.py for the hosted APK');
for(const [,file] of page.matchAll(/(?:src|href|poster)="(site\/[^"]+)"/g))assert.ok(fs.existsSync(root+file),file);
for(const [,name] of page.matchAll(/(?:flat|bent):'([^']+)'/g))assert.ok(fs.existsSync(root+'site/'+name+'.webp'),name);
const handoff=fs.readFileSync(root+'site/chatgpt-handoff.txt','utf8');
assert.ok(!/BEGIN [A-Z ]*PRIVATE KEY|\.jks|\.p12|[\w.+-]+@[\w-]+\.\w+/.test(handoff),'The handoff is public: no keys or email addresses');
assert.ok(decodeURIComponent(page.match(/chatgpt\.com\/\?q=([^"]+)"/)[1]).includes('/site/chatgpt-handoff.txt'));
assert.deepEqual([...readme.matchAll(/\]\(([^)\s]+\.apk)\)/g)].map(m=>m[1]),[signed]);
assert.ok(readme.includes(signed+'.sha256'));
assert.ok(readme.includes(signed.replace(/[^/]+$/,'NuvioFold-Mobile-source.zip')));
assert.ok(readme.includes('com.nuviofold.mobile'));
console.log('Page syntax, download link, page files and README links passed');

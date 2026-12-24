const fs=require("node:fs"), vm=require("node:vm"), assert=require("node:assert/strict");
const root=__dirname+'/../',page=fs.readFileSync(root+'index.html','utf8'),readme=fs.readFileSync(root+'README.md','utf8');
new vm.Script(page.split('<script>')[1].split('</script>')[0]);
// The page offers the project's own newest build. The README offers the last signed release.
const build='https://github.com/FateChopper/NuvioFold/raw/claude/project-thread-ta69g7/NuvioFold-1.2.0-alpha.8-TEST.apk';
const signed='https://github.com/FateChopper/NuvioFold/releases/download/1.2.0-alpha.6/NuvioFold-1.2.0-alpha.6-arm64-v8a.apk';
assert.deepEqual([...page.matchAll(/href="([^"]+\.apk)"/g)].map(m=>m[1]),[build]);
assert.ok(!page.includes('/releases'),'The page must not send people to GitHub releases');
assert.match(page,/<code>[a-f0-9]{64}<\/code>/);
for(const [,file] of page.matchAll(/(?:src|href|poster)="(site\/[^"]+)"/g))assert.ok(fs.existsSync(root+file),file);
assert.deepEqual([...readme.matchAll(/\]\(([^)\s]+\.apk)\)/g)].map(m=>m[1]),[signed]);
assert.ok(readme.includes(signed+'.sha256'));
assert.ok(readme.includes(signed.replace(/[^/]+$/,'NuvioFold-Mobile-source.zip')));
assert.ok(readme.includes('com.nuviofold.mobile'));
console.log('Page syntax, download link, page files and README links passed');

// Draws the app's icons and the TV banner from ui/icons/mark.svg. Run with Node and Playwright.
const { chromium } = require('playwright');
const fs = require('fs');
const path = require('path');
const root = path.join(__dirname, '..');
const res = path.join(root, 'android/app/src/main/res');
const mark = fs.readFileSync(path.join(root, 'ui/icons/mark.svg'), 'utf8');
const font = name => fs.readFileSync(path.join(root, `ui/fonts/jetbrains_sans_${name}.ttf`)).toString('base64');
const back = 'radial-gradient(circle at 20% 8%, #1f4b8c 0, transparent 55%), radial-gradient(circle at 88% 80%, #57208a 0, transparent 60%), #0a0a18';
const page = (w, h, body) => `<style>
@font-face{font-family:J;font-weight:700;src:url(data:font/ttf;base64,${font('bold')})}
@font-face{font-family:J;font-weight:400;src:url(data:font/ttf;base64,${font('regular')})}
*{margin:0;box-sizing:border-box}body{width:${w}px;height:${h}px;display:grid;place-items:center;font-family:J;color:#fff}
svg{display:block;width:100%;height:100%}</style>${body}`;
const jobs = [
  // macOS and Linux leave a margin around the plate, so does Windows for its larger sizes.
  ['pack/icons/icon.png', 1024, 1024, `<div style="width:860px;height:860px;border-radius:200px;background:${back};box-shadow:inset 0 0 0 4px #ffffff24;padding:95px">${mark}</div>`],
  [`${res}/mipmap-xxxhdpi/icon.png`, 192, 192, `<div style="width:176px;height:176px;border-radius:42px;background:${back};padding:18px">${mark}</div>`],
  [`${res}/mipmap-xxxhdpi/icon_mark.png`, 432, 432, `<div style="width:260px;height:260px">${mark}</div>`],
  [`${res}/drawable-xxxhdpi/banner.png`, 640, 360, `<div style="width:640px;height:360px;background:${back};display:flex;align-items:center;justify-content:center;gap:22px"><div style="width:190px;height:190px;margin:0 -30px 0 -30px">${mark}</div><div style="font-size:72px;font-weight:700;letter-spacing:-1px">NUVIO <span style="font-weight:400;color:#46e0f5">MAX</span></div></div>`],
];
(async () => {
  const browser = await chromium.launch();
  for (const [file, width, height, body] of jobs) {
    const tab = await browser.newPage({ viewport: { width, height } });
    await tab.setContent(page(width, height, body));
    await tab.evaluate(() => document.fonts.ready);
    await tab.screenshot({ path: path.resolve(root, file), omitBackground: true });
    await tab.close();
  }
  await browser.close();
})();

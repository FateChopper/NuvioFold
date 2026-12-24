// Draws the app's icons and the TV banner from the logo's pictures. Run with Node and Playwright, then dev/icons.py.
const { chromium } = require('playwright');
const fs = require('fs');
const path = require('path');
const root = path.join(__dirname, '..');
const res = path.join(root, 'android/app/src/main/res');
const picture = (file, type) => `data:image/${type};base64,${fs.readFileSync(path.join(root, file)).toString('base64')}`;
const logo = `<img src="${picture('ui/icons/logo.png', 'png')}">`;
const white = `<img src="${picture('dev/logo/white.svg', 'svg+xml')}">`;
const plate = `url(${picture('dev/logo/icon.png', 'png')}) center/cover`;
const font = name => fs.readFileSync(path.join(root, `ui/fonts/jetbrains_sans_${name}.ttf`)).toString('base64');
const page = (w, h, body) => `<style>
@font-face{font-family:J;font-weight:700;src:url(data:font/ttf;base64,${font('bold')})}
@font-face{font-family:J;font-weight:400;src:url(data:font/ttf;base64,${font('regular')})}
*{margin:0;box-sizing:border-box}body{width:${w}px;height:${h}px;display:grid;place-items:center;font-family:J;color:#fff}
img{display:block;width:100%;height:100%}</style>${body}`;
const jobs = [
  // macOS and Linux leave a margin around the plate, so does Windows for its larger sizes.
  ['pack/icons/icon.png', 1024, 1024, `<div style="width:860px;height:860px;border-radius:200px;background:${plate};box-shadow:inset 0 0 0 4px #ffffff24"></div>`],
  [`${res}/mipmap-xxxhdpi/icon.png`, 192, 192, `<div style="width:176px;height:176px;border-radius:42px;background:${plate}"></div>`],
  [`${res}/mipmap-xxxhdpi/icon_mark.png`, 432, 432, `<div style="width:216px;height:216px">${logo}</div>`],
  [`${res}/mipmap-xxxhdpi/icon_white.png`, 432, 432, `<div style="width:196px;height:196px">${white}</div>`],
  [`${res}/drawable-xxxhdpi/banner.png`, 640, 360, `<div style="width:640px;height:360px;background:radial-gradient(circle at 15% 0, #1d3a8f 0, transparent 55%), radial-gradient(circle at 95% 100%, #6b1c4f 0, transparent 60%), #0c0d24;display:flex;align-items:center;justify-content:center;gap:26px"><div style="width:150px;height:150px">${logo}</div><div style="font-size:68px;font-weight:700;letter-spacing:-0.03em">NUVIO MAX</div></div>`],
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

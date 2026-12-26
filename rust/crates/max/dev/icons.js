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
  [`${res}/drawable-xxxhdpi/icon_mark.png`, 432, 432, `<div style="width:216px;height:216px">${logo}</div>`],
  [`${res}/drawable-xxxhdpi/icon_white.png`, 432, 432, `<div style="width:196px;height:196px">${white}</div>`],
  // Fire TV lays its marks over the edges, so the logo and the name keep to the middle 441 x 224.
  [`${res}/drawable-xhdpi/banner.png`, 640, 360, `<div style="width:640px;height:360px;background:radial-gradient(circle at 15% 0, #2348b4 0, transparent 58%), radial-gradient(circle at 95% 100%, #7d2160 0, transparent 60%), #0c0d24;display:flex;align-items:center;justify-content:center;gap:26px"><div style="width:178px;height:178px;margin-left:-14px">${logo}</div><div style="font-size:76px;line-height:.98;font-weight:700;letter-spacing:-0.03em">NUVIO<br>MAX</div></div>`],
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

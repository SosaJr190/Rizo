// Genera los iconos de Android (adaptables y clásicos) con el logo «Portada». Uso: node render-android-icons.js
const { chromium } = require('playwright');
const path = require('path');
const RES = path.join(__dirname, 'android/app/src/main/res');
const K = '#0b0b0f', WAVE = 'M8 56c8-14 14-14 21 0s13 14 21 0 13-14 21 0 12 12 21 0';
const defs = `<defs><linearGradient id="g" x1="0" y1="0" x2="1" y2="1"><stop offset="0" stop-color="#3d5afe"/><stop offset="1" stop-color="#22d3ee"/></linearGradient></defs>`;
const motif = `<circle cx="50" cy="50" r="30" fill="${K}"/><circle cx="50" cy="50" r="24" stroke="#ffffff1f" stroke-width="1.4" fill="none"/><circle cx="50" cy="50" r="18" stroke="#ffffff14" stroke-width="1.2" fill="none"/><path d="M50 22.5a27.5 27.5 0 0 1 23.8 13.7" stroke="#ffffff5c" stroke-width="2.4" stroke-linecap="round" fill="none"/><circle cx="50" cy="50" r="11" fill="url(#g)"/><circle cx="50" cy="50" r="2.2" fill="${K}"/><path d="${WAVE}" stroke="#fff" stroke-width="6" stroke-linecap="round" fill="none"/>`;
// capa delantera adaptable: 108dp con el logo dentro de la zona segura (66dp)
const fg = `<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 100 100">${defs}<g transform="translate(50 50) scale(.66) translate(-50 -50)">${motif}</g></svg>`;
const bg = `<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 100 100">${defs}<rect width="100" height="100" fill="url(#g)"/></svg>`;
const legacy = `<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 100 100">${defs}<rect width="100" height="100" rx="22" fill="url(#g)"/>${motif}</svg>`;
const round = `<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 100 100">${defs}<circle cx="50" cy="50" r="50" fill="url(#g)"/><g transform="translate(50 50) scale(.9) translate(-50 -50)">${motif}</g></svg>`;
const dens = { mdpi: 1, hdpi: 1.5, xhdpi: 2, xxhdpi: 3, xxxhdpi: 4 };
(async () => {
  const b = await chromium.launch(); const p = await b.newPage();
  const shot = async (svg, size, file) => {
    await p.setViewportSize({ width: size, height: size });
    await p.setContent(`<html><body style="margin:0;background:transparent">${svg.replace('<svg ', `<svg width="${size}" height="${size}" `)}</body></html>`);
    await p.screenshot({ path: file, omitBackground: true, clip: { x: 0, y: 0, width: size, height: size } });
  };
  for (const [d, k] of Object.entries(dens)) {
    const dir = path.join(RES, 'mipmap-' + d);
    await shot(fg, Math.round(108 * k), path.join(dir, 'ic_launcher_foreground.png'));
    await shot(bg, Math.round(108 * k), path.join(dir, 'ic_launcher_background.png'));
    await shot(legacy, Math.round(48 * k), path.join(dir, 'ic_launcher.png'));
    await shot(round, Math.round(48 * k), path.join(dir, 'ic_launcher_round.png'));
  }
  await b.close(); console.log('iconos de Android listos');
})();

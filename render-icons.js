// Dibuja los iconos de Rizo (PNG) a partir del logo vectorial. Uso: node render-icons.js
const { chromium } = require('playwright');
const fs = require('fs');
const path = require('path');
const OUT = path.join(__dirname, 'icons-src');
fs.mkdirSync(OUT, { recursive: true });

const K = '#0b0b0f';
// motivo definitivo «Portada»: la portada gira como un disco y la onda la atraviesa
const motif = (ink, grad) => `
<circle cx="50" cy="50" r="30" fill="${ink}"/>
<circle cx="50" cy="50" r="24" stroke="#ffffff1f" stroke-width="1.4" fill="none"/>
<circle cx="50" cy="50" r="18" stroke="#ffffff14" stroke-width="1.2" fill="none"/>
<path d="M50 22.5a27.5 27.5 0 0 1 23.8 13.7" stroke="#ffffff5c" stroke-width="2.4" stroke-linecap="round" fill="none"/>
<circle cx="50" cy="50" r="11" fill="${grad}"/><circle cx="50" cy="50" r="2.2" fill="${ink}"/>
<path d="M8 56c8-14 14-14 21 0s13 14 21 0 13-14 21 0 12 12 21 0" stroke="#fff" stroke-width="6" stroke-linecap="round" fill="none"/>`;
const WAVE = 'M8 56c8-14 14-14 21 0s13 14 21 0 13-14 21 0 12 12 21 0';
const defs = `<defs><linearGradient id="g" x1="0" y1="0" x2="1" y2="1"><stop offset="0" stop-color="#3d5afe"/><stop offset="1" stop-color="#22d3ee"/></linearGradient></defs>`;
const svgs = {
  // icono normal: cuadro redondeado con esquinas transparentes
  any: `<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 100 100">${defs}<rect width="100" height="100" rx="24" fill="url(#g)"/>${motif(K, 'url(#g)')}</svg>`,
  // adaptable (Android recorta la forma): fondo a sangre y motivo dentro de la zona segura
  maskable: `<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 100 100">${defs}<rect width="100" height="100" fill="url(#g)"/><g transform="translate(50 50) scale(.72) translate(-50 -50)">${motif(K, 'url(#g)')}</g></svg>`,
  // iPhone redondea las esquinas por su cuenta
  apple: `<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 100 100">${defs}<rect width="100" height="100" fill="url(#g)"/><g transform="translate(50 50) scale(.86) translate(-50 -50)">${motif(K, 'url(#g)')}</g></svg>`,
  // silueta blanca para la barra de estado y las notificaciones
  mono: `<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 100 100"><mask id="m"><rect width="100" height="100" fill="#fff"/><path d="${WAVE}" stroke="#000" stroke-width="16" stroke-linecap="round" fill="none"/></mask><g transform="translate(50 50) scale(.86) translate(-50 -50)"><circle cx="50" cy="50" r="30" fill="#fff" mask="url(#m)"/><path d="${WAVE}" stroke="#fff" stroke-width="7" stroke-linecap="round" fill="none"/></g></svg>`,
};
const jobs = [
  ['any', 192, 'icon-192.png'], ['any', 512, 'icon-512.png'],
  ['maskable', 512, 'icon-maskable-512.png'], ['apple', 180, 'apple-touch-icon.png'],
  ['mono', 192, 'icon-mono-192.png'], ['any', 64, 'favicon-64.png'],
];
(async () => {
  const b = await chromium.launch();
  const p = await b.newPage();
  for (const [k, size, name] of jobs) {
    await p.setViewportSize({ width: size, height: size });
    await p.setContent(`<html><body style="margin:0;background:transparent">${svgs[k].replace('<svg ', `<svg width="${size}" height="${size}" `)}</body></html>`);
    await p.screenshot({ path: path.join(OUT, name), omitBackground: true, clip: { x: 0, y: 0, width: size, height: size } });
  }
  fs.writeFileSync(path.join(OUT, 'logo.svg'), svgs.any);
  await b.close();
  console.log('iconos listos en', OUT);
})();

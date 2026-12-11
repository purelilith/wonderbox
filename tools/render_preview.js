// Рисует кадры настоящего engine.js в PNG, чтобы посмотреть фон без телефона.
// Нужен пакет:  npm install canvas   Запуск из корня репозитория:  node tools/render_preview.js
const fs = require('fs'), vm = require('vm');
fs.mkdirSync('preview', { recursive: true });
const { createCanvas } = require('canvas');
const code = fs.readFileSync(__dirname + '/../engine/engine.js', 'utf8');

function shot(spec, file, seconds, W = 420, H = 800, bot) {
  const canvas = createCanvas(W, H);
  const real = canvas.getContext('2d');
  let now = 0, cb = null; const listeners = {};
  canvas.addEventListener = (t, f) => { listeners[t] = f; };
  const win = { innerWidth: W, innerHeight: H, addEventListener() {}, Android: { onEnd() {} } };
  const box = { document: { getElementById: () => canvas }, window: win, console, performance: { now: () => now },
    location: { protocol: 'file:' }, requestAnimationFrame: f => { cb = f; return 1; }, cancelAnimationFrame() {},
    Image: function () { this.complete = false; this.naturalWidth = 0; } };
  vm.createContext(box);
  vm.runInContext(`Math.random = (function(){ let s = 42; return function(){ s = (s * 1664525 + 1013904223) % 4294967296; return s / 4294967296; }; })();`, box);
  vm.runInContext(code, box);
  win.startGame(spec);
  for (let i = 0; i < seconds * 60; i++) {
    now += 1000 / 60;
    if (bot) bot(i, listeners);
    const f = cb; cb = null; f(now);
  }
  fs.writeFileSync(file, canvas.toBuffer('image/png'));
}
const sweep = (i, l) => { if (l.pointermove) l.pointermove({ clientX: 60 + 300 * (0.5 + 0.5 * Math.sin(i / 35)) }); if (l.pointerdown && i % 55 === 0) l.pointerdown({ clientX: 200 }); };
const base = (o) => Object.assign({ title: 'Тест', background: '#87CEEB', goal: 50, lives: 9, template: 'collector',
  hero: { emoji: '🐱', size: 1.2, speed: 1 }, collectible: { emoji: '⭐', size: 0.9 }, enemy: { emoji: '👾', size: 1, speed: 1, count: 3 } }, o);
shot(base({ template: 'collector' }), 'preview/sky_collector.png', 6, 420, 800, sweep);
shot(base({ template: 'jumper', background: '#9CCC65', hero: { emoji: '🦖', size: 1.2, speed: 1 } }), 'preview/sky_jumper.png', 6, 420, 800, sweep);
shot(base({ template: 'flyer', background: '#4FC3F7', hero: { emoji: '🐙', size: 1.2, speed: 1 }, collectible: { emoji: '🐚', size: 0.9 }, enemy: { emoji: '🦀', size: 1, speed: 1, count: 3 } }), 'preview/water_flyer.png', 6, 420, 800, sweep);
shot(base({ template: 'dodger', background: '#0B1D3A', hero: { emoji: '🚀', size: 1.2, speed: 1 }, enemy: { emoji: '☄️', size: 1, speed: 1, count: 3 } }), 'preview/night_dodger.png', 6, 420, 800, sweep);
console.log('Готово: папка preview/');

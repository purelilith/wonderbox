// Проверка игрового движка без телефона: engine.js запускается в Node с "поддельным" холстом.
// Запуск из корня репозитория:  node tests/engine_check.js
const fs = require('fs');
const vm = require('vm');
const code = fs.readFileSync(__dirname + '/../engine/engine.js', 'utf8');

let failed = 0;
const ok = (name, cond) => { console.log((cond ? 'PASS ' : 'FAIL ') + name); if (!cond) failed++; };

function makeGame(spec, seed, demo) {
  const texts = [], ends = [], listeners = {}, styles = new Set(), calls = { arc: 0 };
  const ctx = new Proxy({}, {
    get: (t, p) => p === 'fillText' ? (s) => texts.push(String(s))
                 : p === 'measureText' ? (s) => ({ width: String(s).length * 10 })
                 : p === 'arc' ? () => { calls.arc++; }
                 : p === 'createLinearGradient' ? () => ({ addColorStop() {} })
                 : () => {},
    set: (t, p, v) => {
      if (p === 'fillStyle') styles.add(String(v));
      if (p === 'strokeStyle') styles.add('stroke:' + v);
      return true;
    },
  });
  const canvas = { getContext: () => ctx, addEventListener: (t, f) => { listeners[t] = f; }, width: 0, height: 0 };
  let now = 0, cb = null;
  const win = { innerWidth: 800, innerHeight: 600, addEventListener: () => {}, Android: { onEnd: (w) => ends.push(w) } };
  const box = {
    document: { getElementById: () => canvas }, window: win, console,
    performance: { now: () => now }, location: { protocol: 'file:' },
    requestAnimationFrame: (f) => { cb = f; return 1; }, cancelAnimationFrame: () => {},
    Image: function () { this.complete = false; this.naturalWidth = 0; },
  };
  vm.createContext(box);
  vm.runInContext(`Math.random = (function(){ let s = ${seed}; return function(){ s = (s * 1664525 + 1013904223) % 4294967296; return s / 4294967296; }; })();`, box);
  vm.runInContext(code, box);
  win[demo ? 'startDemo' : 'startGame'](spec);
  return {
    texts, ends, styles, calls,
    run(seconds, onFrame) { for (let i = 0; i < seconds * 60; i++) { now += 1000 / 60; if (onFrame) onFrame(i); const f = cb; cb = null; f(now); } },
    move(x) { listeners.pointermove && listeners.pointermove({ clientX: x }); },
    tap(x) { listeners.pointerdown && listeners.pointerdown({ clientX: x || 400 }); },
  };
}

const base = (o) => Object.assign({ title: 'Тест', background: '#87CEEB', goal: 5, lives: 3,
  hero: { emoji: '🐱', size: 1.2, speed: 1 }, collectible: { emoji: '⭐', size: 0.9 },
  enemy: { emoji: '👾', size: 1, speed: 1, count: 3 } }, o);

// 1. Все 4 шаблона работают минуту без ошибок и рисуют кадры
for (const template of ['collector', 'jumper', 'dodger', 'flyer']) {
  let error = null, game;
  try { game = makeGame(base({ template, lives: 9, goal: 50 }), 7); game.run(60, (i) => { if (i % 40 === 0) game.tap(100 + (i * 7) % 600); }); }
  catch (e) { error = e; }
  ok(`шаблон ${template}: 60 секунд без ошибок`, error === null && game.texts.length > 100);
}

// 2. Победа: "уворачивайся" на 3 секунды, жизней много -> уровень пройден ровно один раз
let g = makeGame(base({ template: 'dodger', goal: 3, lives: 9, enemy: { emoji: '👾', size: 1, speed: 1, count: 1 } }), 3);
g.run(10);
ok('победа: приложению сообщили won=true ровно один раз', g.ends.length === 1 && g.ends[0] === true);
ok('победа: на экране 🎉', g.texts.includes('🎉'));

// 3. Поражение: 1 жизнь, много врагов, герой стоит на месте
g = makeGame(base({ template: 'collector', goal: 50, lives: 1, enemy: { emoji: '👾', size: 1.5, speed: 2, count: 8 } }), 11);
g.run(120);
ok('поражение: приложению сообщили won=false ровно один раз', g.ends.length === 1 && g.ends[0] === false);
ok('поражение: на экране 😢', g.texts.includes('😢'));

// 4. После конца партии касание (не сразу) запускает её заново, и она снова может закончиться
g.run(1); g.tap(); g.run(120);
ok('перезапуск после поражения работает', g.ends.length === 2);

// 5. Мусор вместо описания игры не роняет движок
let crashed = false;
try { const bad = makeGame({ template: 'abc', goal: 'много', hero: 5, enemy: null, lives: -3 }, 1); bad.run(5); } catch (e) { crashed = true; }
ok('битое описание игры не роняет движок', !crashed);

// 6. «Сочность»: эффекты действительно запускаются
const bot = makeGame(base({ template: 'collector', goal: 50, lives: 9 }), 5);
bot.run(60, (i) => bot.move(100 + 600 * (0.5 + 0.5 * Math.sin(i / 40))));
ok('сбор предмета: всплывает +1', bot.texts.includes('+1'));
ok('удар: всплывает -1', bot.texts.includes('-1'));
ok('сбор и удар: появляются частицы', bot.calls.arc > 50);
ok('удар: красная вспышка', [...bot.styles].some(c => c.indexOf('rgba(255,50,50') === 0));
const CONFETTI = '#69F0AE';
const winGame = makeGame(base({ template: 'dodger', goal: 3, lives: 9 }), 3); winGame.run(8);
const loseGame = makeGame(base({ template: 'collector', goal: 50, lives: 1, enemy: { emoji: '👾', size: 1.5, speed: 2, count: 8 } }), 11); loseGame.run(120);
ok('победа: конфетти', winGame.styles.has(CONFETTI));
ok('поражение: без конфетти', !loseGame.styles.has(CONFETTI));

// 7. Фон: сцена выбирается по цвету и смайликам, земля «бегуна» подходит к сцене
const MOON = '#FFF4C2', BUBBLE = 'stroke:rgba(255,255,255,0.55)', CLOUD = 'rgba(255,255,255,0.7)';
const scene = (o) => { const gm = makeGame(base(o), 2); gm.run(2); return gm.styles; };
let st = scene({ template: 'collector', background: '#0B1D3A', hero: { emoji: '🚀', size: 1, speed: 1 } });
ok('тёмный фон: ночное небо со звёздами и месяцем', st.has(MOON) && !st.has(CLOUD));
st = scene({ template: 'collector', background: '#7E57C2', hero: { emoji: '🧙', size: 1, speed: 1 } });
ok('фиолетовый фон (магия): ночное небо', st.has(MOON));
st = scene({ template: 'collector', background: '#4FC3F7', hero: { emoji: '🐙', size: 1, speed: 1 } });
ok('смайлик-морж из моря: пузырьки', st.has(BUBBLE) && !st.has(MOON));
st = scene({ template: 'collector', background: '#87CEEB' });
ok('светлый фон: облака, без месяца', st.has(CLOUD) && !st.has(MOON) && !st.has(BUBBLE));
st = scene({ template: 'jumper', background: '#87CEEB' });
ok('«бегун» на светлом фоне: зелёная земля', st.has('#6BBF59'));
st = scene({ template: 'jumper', background: '#0B1D3A', hero: { emoji: '🚀', size: 1, speed: 1 } });
ok('«бегун» ночью: тёмная земля', st.has('#2B3A55') && !st.has('#6BBF59'));
let bad = false;
try { const odd = makeGame({ template: 'flyer', background: 'не цвет', hero: { emoji: '🐱' } }, 4); odd.run(5); } catch (e) { bad = true; }
ok('некорректный цвет фона не роняет движок', !bad);

// 8. Демо для ленты: бот играет сам, ничего не сообщает приложению и не падает ни на одном шаблоне
for (const template of ['collector', 'jumper', 'dodger', 'flyer']) {
  let error = null, game;
  try { game = makeGame(base({ template, lives: 3, goal: 6 }), 5, true); game.run(90); }
  catch (e) { error = e; }
  ok(`демо ${template}: 90 секунд без ошибок, приложению ничего не отправлено`, error === null && game.texts.length > 100 && game.ends.length === 0);
  ok(`демо ${template}: нет финального экрана 🎉/😢`, !game.texts.includes('🎉') && !game.texts.includes('😢'));
}

process.exit(failed ? 1 : 0);
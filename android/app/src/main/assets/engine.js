// Игровой движок v2: 4 шаблона + фон + «джус» + демо-режим для ленты
(function () {
  'use strict';

  const TEMPLATES = ['collector', 'jumper', 'dodger', 'flyer'];
  const canvas = document.getElementById('game');
  const ctx = canvas.getContext('2d');

  let W = 0, H = 0, unit = 0;
  let cfg = null, g = null, heroImg = null, enemyImg = null, itemImg = null, backImg = null, rafId = 0, last = 0, targetX = 0;
  let pal = null, bgGrad = null;
  let paused = false;   // пауза на время правок: игра стоит, касания не считаются

  // Картинка кнопки «ещё раз» после конца игры. Хочешь свою: замени файл btn_restart.png (рядом с engine.js).
  // Если файла нет, рисуется смайлик 🔁.
  const restartImg = new Image();
  restartImg.src = 'btn_restart.png';

  const clamp = (v, a, b) => Math.max(a, Math.min(b, v));

  function resize() {
    W = canvas.width = window.innerWidth;
    H = canvas.height = window.innerHeight;
    unit = Math.min(W, H) / 10;
    bgGrad = null;
  }
  const radius = (size) => unit * 0.6 * size;

  // ---------- подпись с заданием сверху ----------
  const CAPTION_SECONDS = 5;   // сколько секунд она видна

  // Переносит по словам, а слишком длинное слово режет, чтобы ничего не вылезло за экран
  function wrapText(text, maxWidth) {
    const lines = [];
    let line = '';
    for (const word of text.split(/\s+/).filter(Boolean)) {
      const joined = line ? line + ' ' + word : word;
      if (ctx.measureText(joined).width <= maxWidth) { line = joined; continue; }
      if (line) lines.push(line);
      line = '';
      for (const ch of word) {
        if (line && ctx.measureText(line + ch).width > maxWidth) { lines.push(line); line = ''; }
        line += ch;
      }
    }
    if (line) lines.push(line);
    return lines;
  }

  function drawCaption() {
    const size = Math.round(unit * 0.7), lineH = size * 1.25, pad = unit * 0.35;
    ctx.save();
    ctx.globalAlpha = Math.max(0, Math.min(1, CAPTION_SECONDS - g.t));   // в последнюю секунду тает
    ctx.font = 'bold ' + size + 'px Hero, sans-serif';
    ctx.textAlign = 'center';
    ctx.textBaseline = 'middle';
    const lines = wrapText(cfg.title, W - unit * 1.6);
    const boxW = Math.max(...lines.map((l) => ctx.measureText(l).width)) + pad * 2;
    const top = unit * 1.5;
    ctx.fillStyle = 'rgba(255,255,255,0.85)';
    ctx.fillRect((W - boxW) / 2, top, boxW, lines.length * lineH + pad * 2);
    ctx.fillStyle = '#222';
    lines.forEach((l, i) => ctx.fillText(l, W / 2, top + pad + lineH * (i + 0.5)));
    ctx.restore();
  }
  const groundY = () => H * 0.8;

  // ---------- 1. Проверка описания игры ----------
  function normalize(raw) {
    raw = raw || {};
    // рисунки ребёнка: принимаем только картинки, записанные прямо в данных
    const art = raw.art || {};
    const pic = (v) => (typeof v === 'string' && v.indexOf('data:image/') === 0) ? v : null;
    const hero = raw.hero || {}, item = raw.collectible || {}, enemy = raw.enemy || {};
    const num = (v, d, lo, hi) => { v = Number(v); if (!isFinite(v)) v = d; return clamp(v, lo, hi); };
    const str = (v, d) => (typeof v === 'string' && v.length ? v.slice(0, 40) : d);
    return {
      template: TEMPLATES.indexOf(raw.template) >= 0 ? raw.template : 'collector',
      title: str(raw.title, 'Моя игра'),
      caption: raw.caption !== false,   // приложение выключает подпись на 2-м и 3-м уровнях
      background: /^#[0-9a-fA-F]{6}$/.test(raw.background) ? raw.background : '#87CEEB',
      goal: Math.round(num(raw.goal, 10, 3, 50)),
      lives: Math.round(num(raw.lives, 3, 1, 9)),
      hero: {
        emoji: str(hero.emoji, '🐱'),
        sprite: pic(art.hero) || pic(hero.sprite),
        size: num(hero.size, 1, 0.5, 2.5),
        speed: num(hero.speed, 1, 0.3, 3)
      },
      backdrop: pic(art.background),
      collectible: { sprite: pic(art.item), emoji: str(item.emoji, '⭐'), size: num(item.size, 1, 0.5, 2.5) },
      enemy: {
        sprite: pic(art.enemy),
        emoji: str(enemy.emoji, '👾'),
        size: num(enemy.size, 1, 0.5, 2.5),
        speed: num(enemy.speed, 1, 0.3, 3),
        count: Math.round(num(enemy.count, 3, 1, 8))
      }
    };
  }

  // ---------- 2. Старт и перезапуск ----------
  function start(raw, demo) {
    if (document.fonts && document.fonts.load) { document.fonts.load('400 20px Hero'); document.fonts.load('600 20px Hero'); }
    cfg = normalize(raw);
    cfg.demo = !!demo;
    cfg.scene = pickScene(cfg);
    pal = palette(cfg.background, cfg.scene);
    const load = (src) => { if (!src) return null; const i = new Image(); i.src = src; return i; };
    heroImg = load(cfg.hero.sprite);
    enemyImg = load(cfg.enemy.sprite);
    itemImg = load(cfg.collectible.sprite);
    backImg = load(cfg.backdrop);
    resize();
    reset();
    cancelAnimationFrame(rafId);
    last = performance.now();
    rafId = requestAnimationFrame(loop);
  }

  function reset() {
    const side = cfg.template === 'jumper' || cfg.template === 'flyer';
    targetX = W / 2;
    g = {
      score: 0, lives: cfg.lives, over: false, won: false, overAt: 0,
      t: 0, hurt: 0, timer: 0.5, objs: [],
      amb: makeAmbient(cfg.scene),
      hero: { x: side ? W * 0.2 : W / 2, y: H / 2, h: 0, vy: 0 },
      heroPos: null,
      clock: 0,
      fx: [],
      pops: [],
      confetti: [],
      shake: 0,
      flash: 0,
      pulse: 0,
      squash: 0
    };
  }

  function finish(won) {
    if (g.over) return;
    g.over = true; g.won = won; g.overAt = performance.now();
    if (won) {
      const colors = ['#FF5252', '#FFD740', '#69F0AE', '#40C4FF', '#E040FB', '#FFFFFF'];
      for (let i = 0; i < 90; i++) {
        g.confetti.push({
          x: rnd(0, W), y: rnd(-H * 0.4, 0), vx: rnd(-1, 1) * unit, vy: rnd(3, 7) * unit,
          rot: rnd(0, 6.28), vr: rnd(-8, 8), w: rnd(0.2, 0.4) * unit, h: rnd(0.1, 0.2) * unit,
          color: colors[(Math.random() * colors.length) | 0], phase: rnd(0, 6.28)
        });
      }
    } else {
      g.shake = Math.max(g.shake, 0.6);
    }
    if (cfg.demo) return;
    sfx(won ? 'win' : 'lose');
    try {
      if (window.Android && window.Android.onStats) window.Android.onStats(g.lives | 0, g.score | 0);   // сколько жизней осталось
      if (window.Android && window.Android.onEnd) window.Android.onEnd(!!won);
    } catch (e) {}
  }

  // ---------- Звуки (рисуются прямо кодом, файлы не нужны) ----------
  const VOLUME = 0.18;   // общая громкость: 0 выключит звук
  // каждая нота: [частота в начале, частота в конце, задержка, длительность, форма волны]
  const SOUNDS = {
    item: [[880, 880, 0, 0.08, 'sine'], [1320, 1320, 0.07, 0.12, 'sine']],
    hurt: [[260, 90, 0, 0.25, 'sawtooth']],
    jump: [[300, 620, 0, 0.14, 'square']],
    flap: [[420, 560, 0, 0.08, 'triangle']],
    win:  [[523, 523, 0, 0.14, 'triangle'], [659, 659, 0.13, 0.14, 'triangle'],
           [784, 784, 0.26, 0.14, 'triangle'], [1047, 1047, 0.39, 0.4, 'triangle']],
    lose: [[392, 392, 0, 0.2, 'triangle'], [330, 330, 0.2, 0.2, 'triangle'], [262, 196, 0.4, 0.45, 'triangle']]
  };
  let audio = null;

  function sfx(name) {
    const Ctx = window.AudioContext || window.webkitAudioContext;
    if (!Ctx || cfg.demo || paused) return;   // превью в ленте молчит
    try {
      if (!audio) audio = new Ctx();
      if (audio.state === 'suspended') audio.resume();
      for (const [from, to, delay, length, type] of SOUNDS[name]) {
        const t = audio.currentTime + delay;
        const osc = audio.createOscillator(), gain = audio.createGain();
        osc.type = type;
        osc.frequency.setValueAtTime(from, t);
        osc.frequency.exponentialRampToValueAtTime(to, t + length);
        gain.gain.setValueAtTime(VOLUME, t);
        gain.gain.exponentialRampToValueAtTime(0.001, t + length);
        osc.connect(gain);
        gain.connect(audio.destination);
        osc.start(t);
        osc.stop(t + length);
      }
    } catch (e) {}   // без звука игра всё равно должна работать
  }

  // ---------- Эффекты (частицы, надписи) ----------
  function rnd(a, b) { return a + Math.random() * (b - a); }

  function burst(x, y, n, colors, speed, life) {
    for (let i = 0; i < n && g.fx.length < 160; i++) {
      const a = rnd(0, 6.28), v = rnd(0.4, 1) * speed;
      g.fx.push({
        x: x, y: y, vx: Math.cos(a) * v, vy: Math.sin(a) * v - speed * 0.3,
        life: life * rnd(0.7, 1), max: life, size: rnd(0.07, 0.16) * unit,
        color: colors[(Math.random() * colors.length) | 0]
      });
    }
  }

  function pop(text, x, y, color) {
    g.pops.push({ text: text, x: x, y: y, t: 0, color: color });
    if (g.pops.length > 12) g.pops.shift();
  }

  function updateFx(dt) {
    g.clock += dt;
    moveAmbient(dt);
    for (const p of g.fx) { p.vy += unit * 9 * dt; p.x += p.vx * dt; p.y += p.vy * dt; p.life -= dt; }
    g.fx = g.fx.filter(p => p.life > 0);
    for (const p of g.pops) p.t += dt;
    g.pops = g.pops.filter(p => p.t < 0.8);
    for (const c of g.confetti) {
      c.x += (c.vx + Math.sin(g.clock * 4 + c.phase) * unit * 0.8) * dt;
      c.y += c.vy * dt;
      c.rot += c.vr * dt;
    }
    g.confetti = g.confetti.filter(c => c.y < H + unit);
    g.shake = Math.max(0, g.shake - dt * 2.5);
    g.flash = Math.max(0, g.flash - dt * 2.5);
    g.pulse = Math.max(0, g.pulse - dt * 4);
    g.squash = Math.max(0, g.squash - dt * 5);
  }

  // ---------- 3. Появление предметов и врагов ----------
  function spawn(dt) {
    g.timer -= dt;
    if (g.timer > 0) return;
    const T = cfg.template;
    const enemiesNow = g.objs.filter(o => o.kind === 'enemy').length;

    let isEnemy;
    if (T === 'dodger') {
      if (enemiesNow >= cfg.enemy.count * 2) { g.timer = 0.2; return; }
      isEnemy = true;
    } else {
      isEnemy = enemiesNow < cfg.enemy.count && Math.random() < 0.4;
    }

    const spec = isEnemy ? cfg.enemy : cfg.collectible;
    const spd = isEnemy ? cfg.enemy.speed : 1;
    const r = radius(spec.size);
    const o = { kind: isEnemy ? 'enemy' : 'item', r: r, x: 0, y: 0, vx: 0, vy: 0, phase: Math.random() * 6.28 };

    if (T === 'collector' || T === 'dodger') {
      o.x = r + Math.random() * (W - 2 * r);
      o.y = -r;
      const faster = T === 'dodger' ? 1 + Math.min(g.t / 30, 1) : 1;
      o.vy = unit * 3 * spd * faster;
      g.timer = T === 'dodger' ? Math.max(0.3, 0.8 - g.t * 0.01) + Math.random() * 0.3
                               : 0.7 + Math.random() * 0.6;
    } else if (T === 'jumper') {
      o.x = W + r;
      o.vx = -unit * 5 * spd;
      o.y = isEnemy ? groundY() - r : groundY() - r - unit * (1.8 + Math.random() * 1.4);
      g.timer = 1.3 + Math.random() * 0.6;
    } else {
      o.x = W + r;
      o.vx = -unit * 4 * spd;
      o.y = unit * 1.5 + Math.random() * (H - unit * 3);
      g.timer = 1.0 + Math.random() * 0.6;
    }
    g.objs.push(o);
  }

  // ---------- 3б. «Бот» для ленты ----------
  function bot() {
    const T = cfg.template, hr = radius(cfg.hero.size);
    const hx = g.heroPos ? g.heroPos.x : g.hero.x, hy = g.heroPos ? g.heroPos.y : g.hero.y;
    if (T === 'collector' || T === 'dodger') {
      let tx = W / 2 + Math.sin(g.t * 1.3) * W * 0.25;
      const items = g.objs.filter(o => o.kind === 'item').sort((a, b) => b.y - a.y);
      if (T === 'collector' && items.length) tx = items[0].x;
      for (const o of g.objs) {
        if (o.kind === 'enemy' && o.y > H * 0.4 && o.y < hy && Math.abs(o.x - tx) < (o.r + hr) * 1.1) {
          tx = o.x + (o.x < W / 2 ? 1 : -1) * (o.r + hr) * 1.3;
        }
      }
      targetX = clamp(tx, hr, W - hr);
    } else if (T === 'jumper') {
      const danger = g.objs.some(o => o.kind === 'enemy' && o.x > hx && o.x - hx < unit * 3.2);
      const prize = g.objs.some(o => o.kind === 'item' && o.x - hx > unit * 1.5 && o.x - hx < unit * 2.6);
      if (g.hero.h === 0 && (danger || prize)) g.hero.vy = unit * 17;
    } else {
      let ty = H / 2;
      const ahead = g.objs.filter(o => o.x > hx).sort((a, b) => a.x - b.x);
      const item = ahead.find(o => o.kind === 'item');
      if (item) ty = item.y;
      const foe = ahead.find(o => o.kind === 'enemy' && o.x - hx < unit * 3 && Math.abs(o.y - hy) < hr + o.r);
      if (foe) ty = foe.y > hy ? foe.y - unit * 2.5 : foe.y + unit * 2.5;
      ty = clamp(ty, hr * 2, H - hr * 2);
      if (hy > ty + unit * 0.3 && g.hero.vy > -unit * 2) g.hero.vy = -unit * 10;
    }
  }

  // ---------- 4. Один шаг игры ----------
  function update(dt) {
    updateFx(dt);
    if (g.over) return;
    const T = cfg.template;
    g.t += dt;
    if (cfg.demo) bot();
    if (g.hurt > 0) g.hurt -= dt;

    const hr = radius(cfg.hero.size);
    let hx, hy;
    if (T === 'collector' || T === 'dodger') {
      g.hero.x += (targetX - g.hero.x) * Math.min(1, 8 * cfg.hero.speed * dt);
      g.hero.x = clamp(g.hero.x, hr, W - hr);
      hx = g.hero.x; hy = H - unit * 1.4;
    } else if (T === 'jumper') {
      const wasInAir = g.hero.h > 0;
      g.hero.vy -= unit * 40 * dt;
      g.hero.h += g.hero.vy * dt;
      if (g.hero.h <= 0) {
        g.hero.h = 0; g.hero.vy = 0;
        if (wasInAir) {
          g.squash = 1;
          burst(g.hero.x, groundY(), 6, ['rgba(255,255,255,0.85)'], unit * 2.5, 0.35);
        }
      }
      hx = g.hero.x; hy = groundY() - hr - g.hero.h;
    } else {
      g.hero.vy += unit * 22 * dt;
      g.hero.y += g.hero.vy * dt;
      if (g.hero.y < hr) { g.hero.y = hr; g.hero.vy = 0; }
      if (g.hero.y > H - hr) { g.hero.y = H - hr; g.hero.vy = 0; }
      hx = g.hero.x; hy = g.hero.y;
    }
    g.heroPos = { x: hx, y: hy, r: hr };

    spawn(dt);
    for (const o of g.objs) { o.x += o.vx * dt; o.y += o.vy * dt; }

    g.objs = g.objs.filter(o => {
      if (o.x < -o.r * 2 || o.y > H + o.r * 2) return false;
      const hit = Math.hypot(o.x - hx, o.y - hy) < (o.r + hr) * 0.8;
      if (!hit) return true;
      if (o.kind === 'item') {
        g.score++;
        sfx('item');
        g.pulse = 1;
        burst(o.x, o.y, 10, ['#FFD54F', '#FFF59D', '#FFFFFF'], unit * 5, 0.6);
        pop('+1', o.x, o.y - o.r, '#FFFFFF');
        if (g.score >= cfg.goal) finish(true);
        return false;
      }
      if (g.hurt <= 0) {
        g.lives--; g.hurt = 1;
        sfx('hurt');
        g.shake = 1; g.flash = 1;
        burst(hx, hy, 14, ['#FF5252', '#FF8A80', '#FFFFFF'], unit * 6, 0.5);
        pop('-1', hx, hy - hr, '#FF8A80');
        if (g.lives <= 0) finish(false);
      }
      return true;
    });

    if (T === 'dodger' && !g.over) {
      g.score = Math.floor(g.t);
      if (g.score >= cfg.goal) finish(true);
    }
  }

  // ---------- Фон: градиент, холмы, «погода», земля ----------
  const hexRgb = (c) => [parseInt(c.slice(1, 3), 16), parseInt(c.slice(3, 5), 16), parseInt(c.slice(5, 7), 16)];
  const toCss = (a) => 'rgb(' + a.map(v => Math.round(clamp(v, 0, 255))).join(',') + ')';
  const mix = (a, b, t) => a.map((v, i) => v + (b[i] - v) * t);
  const WHITE = [255, 255, 255], BLACK = [0, 0, 0];
  const WATER_EMOJI = ['🐙', '🐬', '🐠', '🐡', '🦀', '🐚', '🦈', '🐳', '🐟', '🦑', '🐋', '🌊'];
  const SPACE_EMOJI = ['🚀', '☄', '👽', '🛸', '🌙', '🪐', '🌌'];
  const GROUND = {
    sky:   { fill: '#6BBF59', top: '#8BD36F', mark: 'rgba(0,0,0,0.12)' },
    night: { fill: '#2B3A55', top: '#3F5173', mark: 'rgba(255,255,255,0.10)' },
    water: { fill: '#E8D5A3', top: '#F3E6BF', mark: 'rgba(0,0,0,0.10)' }
  };

  function pickScene(c) {
    const b = hexRgb(c.background);
    const light = (0.299 * b[0] + 0.587 * b[1] + 0.114 * b[2]) / 255;
    const e = [c.hero.emoji, c.collectible.emoji, c.enemy.emoji].join('');
    if (WATER_EMOJI.some(x => e.indexOf(x) >= 0)) return 'water';
    if (light < 0.45 || (light < 0.6 && SPACE_EMOJI.some(x => e.indexOf(x) >= 0))) return 'night';
    return 'sky';
  }

  function palette(bgHex, scene) {
    const b = hexRgb(bgHex);
    const night = scene === 'night', water = scene === 'water';
    return {
      base: b,
      top: mix(b, WHITE, 0.28),
      bottom: mix(b, BLACK, 0.12),
      layers: [
        { lift: 0.20, amp: 0.09, freq: 1.6, speed: 0.012,
          color: night ? mix(b, [70, 80, 150], 0.40) : water ? mix(b, [30, 100, 190], 0.45) : mix(b, WHITE, 0.30) },
        { lift: 0.11, amp: 0.07, freq: 2.4, speed: 0.025,
          color: night ? mix(b, [35, 45, 105], 0.50) : water ? mix(b, [20, 70, 160], 0.50) : mix(b, [30, 90, 60], 0.28) },
        { lift: 0.04, amp: 0.05, freq: 3.6, speed: 0.045,
          color: night ? mix(b, BLACK, 0.40) : water ? mix(b, [10, 40, 120], 0.55) : mix(b, [10, 50, 30], 0.40) }
      ]
    };
  }

  function makeAmbient(scene) {
    const list = [];
    const n = scene === 'night' ? 45 : scene === 'water' ? 24 : 5;
    for (let i = 0; i < n; i++) {
      if (scene === 'night') list.push({ x: rnd(0, 1), y: rnd(0, 0.7), s: rnd(0.03, 0.08), ph: rnd(0, 6.28) });
      else if (scene === 'water') list.push({ x: rnd(0, 1), y: rnd(0, 1), s: rnd(0.05, 0.14), v: rnd(0.04, 0.12), ph: rnd(0, 6.28) });
      else list.push({ x: rnd(0, 1.2), y: rnd(0.05, 0.4), s: rnd(0.8, 1.6), v: rnd(0.01, 0.03) });
    }
    return list;
  }

  function moveAmbient(dt) {
    const S = cfg.scene;
    for (const a of g.amb) {
      if (S === 'water') { a.y -= a.v * dt; if (a.y < -0.1) { a.y = 1.1; a.x = Math.random(); } }
      else if (S === 'sky') { a.x -= a.v * dt; if (a.x < -0.3) { a.x = 1.3; a.y = rnd(0.05, 0.4); } }
    }
  }

  function drawAmbient() {
    const S = cfg.scene;
    ctx.save();
    if (S === 'night') {
      ctx.fillStyle = '#fff';
      for (const s of g.amb) {
        ctx.globalAlpha = 0.35 + 0.65 * (0.5 + 0.5 * Math.sin(g.clock * 2 + s.ph));
        ctx.beginPath(); ctx.arc(s.x * W, s.y * H, s.s * unit, 0, 6.283); ctx.fill();
      }
      const mx = W * 0.85, my = H * 0.14;
      ctx.fillStyle = '#FFF4C2';
      ctx.globalAlpha = 0.10; ctx.beginPath(); ctx.arc(mx, my, unit * 1.7, 0, 6.283); ctx.fill();
      ctx.globalAlpha = 0.18; ctx.beginPath(); ctx.arc(mx, my, unit * 1.3, 0, 6.283); ctx.fill();
      ctx.globalAlpha = 1;    ctx.beginPath(); ctx.arc(mx, my, unit * 0.9, 0, 6.283); ctx.fill();
      ctx.fillStyle = 'rgba(160,140,90,0.25)';
      ctx.beginPath(); ctx.arc(mx - unit * 0.3, my - unit * 0.2, unit * 0.22, 0, 6.283); ctx.fill();
      ctx.beginPath(); ctx.arc(mx + unit * 0.25, my + unit * 0.25, unit * 0.15, 0, 6.283); ctx.fill();
    } else if (S === 'water') {
      ctx.strokeStyle = 'rgba(255,255,255,0.55)';
      ctx.fillStyle = 'rgba(255,255,255,0.12)';
      ctx.lineWidth = 2;
      for (const b of g.amb) {
        const x = (b.x + Math.sin(g.clock * 1.5 + b.ph) * 0.015) * W;
        ctx.beginPath(); ctx.arc(x, b.y * H, b.s * unit, 0, 6.283); ctx.fill(); ctx.stroke();
      }
    } else {
      ctx.fillStyle = 'rgba(255,255,255,0.7)';
      ctx.beginPath();
      for (const c of g.amb) {
        const x = c.x * W, y = c.y * H, r = c.s * unit * 0.6;
        ctx.moveTo(x + r, y); ctx.arc(x, y, r, 0, 6.283);
        ctx.moveTo(x + r * 1.8, y + r * 0.2); ctx.arc(x + r * 0.9, y + r * 0.2, r * 0.9, 0, 6.283);
        ctx.moveTo(x - r * 0.15, y + r * 0.25); ctx.arc(x - r * 0.9, y + r * 0.25, r * 0.75, 0, 6.283);
      }
      ctx.fill();
    }
    ctx.restore();
  }

  function drawHills() {
    const horizon = cfg.template === 'jumper' ? groundY() : H * 0.92;
    for (const L of pal.layers) {
      ctx.fillStyle = toCss(L.color);
      ctx.beginPath();
      ctx.moveTo(0, H);
      const off = g.clock * L.speed;
      for (let x = 0; x <= W + 10; x += 10) {
        const p = x / W * L.freq + off;
        const wave = (0.5 + 0.5 * Math.sin(p * 6.283) + 0.25 * Math.sin(p * 13.1 + 1.3)) / 1.25;
        ctx.lineTo(x, horizon - H * (L.lift + L.amp * wave));
      }
      ctx.lineTo(W + 10, H);
      ctx.closePath();
      ctx.fill();
    }
  }

  function drawGround() {
    const gy = groundY(), gr = GROUND[cfg.scene];
    ctx.fillStyle = gr.fill; ctx.fillRect(0, gy, W, H - gy);
    ctx.fillStyle = gr.top;  ctx.fillRect(0, gy, W, unit * 0.18);
    ctx.fillStyle = gr.mark;
    const sp = unit * 1.6, shift = (g.t * unit * 5) % sp;
    for (let x = -shift; x < W; x += sp) ctx.fillRect(x, gy + unit * 0.7, unit * 0.7, unit * 0.12);
    for (let x = sp / 2 - shift; x < W; x += sp) ctx.fillRect(x, gy + unit * 1.3, unit * 0.5, unit * 0.1);
  }

  function drawBackdrop() {
    // свой фон: растягиваем на весь экран без искажений (лишнее обрезается)
    if (backImg && backImg.complete && backImg.naturalWidth > 0) {
      const k = Math.max(W / backImg.naturalWidth, H / backImg.naturalHeight);
      const bw = backImg.naturalWidth * k, bh = backImg.naturalHeight * k;
      ctx.drawImage(backImg, (W - bw) / 2, (H - bh) / 2, bw, bh);
      if (cfg.template === 'jumper') drawGround();   // чтобы было видно, где пол
      return;
    }
    if (!bgGrad) {
      bgGrad = ctx.createLinearGradient(0, 0, 0, H);
      bgGrad.addColorStop(0, toCss(pal.top));
      bgGrad.addColorStop(1, toCss(pal.bottom));
    }
    ctx.fillStyle = bgGrad;
    ctx.fillRect(0, 0, W, H);
    drawAmbient();
    drawHills();
    if (cfg.template === 'jumper') drawGround();
  }

  // ---------- 5. Рисование ----------
  function drawSprite(emoji, img, x, y, r, o) {
    o = o || {};
    ctx.save();
    ctx.translate(x, y);
    if (o.rot) ctx.rotate(o.rot);
    ctx.scale(o.sx || 1, o.sy || 1);
    if (o.alpha != null) ctx.globalAlpha = o.alpha;
    if (img && img.complete && img.naturalWidth > 0) {
      ctx.drawImage(img, -r, -r, r * 2, r * 2);
    } else {
      ctx.font = Math.round(r * 1.8) + 'px Hero, sans-serif';
      ctx.fillStyle = '#333';
      ctx.fillText(emoji, 0, 0);
    }
    ctx.restore();
  }

  function shadow(x, y, r, k) {
    ctx.save();
    ctx.globalAlpha = 0.18 * (k == null ? 1 : k);
    ctx.fillStyle = '#000';
    ctx.beginPath();
    ctx.ellipse(x, y, r * 0.85, r * 0.22, 0, 0, 6.283);
    ctx.fill();
    ctx.restore();
  }

  function draw() {
    const T = cfg.template;
    drawBackdrop();
    ctx.textAlign = 'center';
    ctx.textBaseline = 'middle';

    ctx.save();
    if (g.shake > 0) ctx.translate(rnd(-1, 1) * g.shake * unit * 0.25, rnd(-1, 1) * g.shake * unit * 0.25);

    for (const o of g.objs) {
      const spec = o.kind === 'enemy' ? cfg.enemy : cfg.collectible;
      const k = Math.sin(g.clock * (o.kind === 'item' ? 6 : 4) + o.phase);
      shadow(o.x, o.y + o.r * 0.95, o.r, 0.8);
      drawSprite(spec.emoji, o.kind === 'enemy' ? enemyImg : itemImg, o.x, o.y, o.r, o.kind === 'item'
        ? { sx: 1 + 0.08 * k, sy: 1 - 0.08 * k, rot: k * 0.12 }
        : { rot: k * 0.15 });
    }

    if (g.heroPos) {
      const hp = g.heroPos;
      if (T === 'jumper') shadow(hp.x, groundY() + 2, hp.r, Math.max(0.3, 1 - g.hero.h / (unit * 6)));
      else shadow(hp.x, hp.y + hp.r * 0.95, hp.r);

      let sx = 1 + 0.03 * Math.sin(g.clock * 5), sy = 1 - 0.03 * Math.sin(g.clock * 5), rot = 0;
      sx += g.pulse * 0.25; sy += g.pulse * 0.25;
      if (T === 'jumper') {
        const stretch = clamp(g.hero.vy / (unit * 20), -0.2, 0.25) + g.squash * -0.25;
        sy += stretch; sx -= stretch;
      } else if (T === 'flyer') {
        rot = clamp(g.hero.vy / (unit * 15), -0.4, 0.5) * 0.6;
      } else {
        rot = clamp((targetX - g.hero.x) / (unit * 6), -1, 1) * 0.25;
      }
      const blink = g.hurt > 0 && Math.floor(g.t * 10) % 2 === 0;
      drawSprite(cfg.hero.emoji, heroImg, hp.x, hp.y, hp.r, { sx: sx, sy: sy, rot: rot, alpha: blink ? 0.35 : 1 });
    }

    for (const p of g.fx) {
      ctx.globalAlpha = clamp(p.life / p.max, 0, 1);
      ctx.fillStyle = p.color;
      ctx.beginPath();
      ctx.arc(p.x, p.y, p.size, 0, 6.283);
      ctx.fill();
    }
    ctx.globalAlpha = 1;

    ctx.font = 'bold ' + Math.round(unit * 0.75) + 'px Hero, sans-serif';
    ctx.lineWidth = Math.max(2, unit * 0.1);
    ctx.strokeStyle = 'rgba(0,0,0,0.45)';
    for (const p of g.pops) {
      ctx.globalAlpha = clamp(1 - p.t / 0.8, 0, 1);
      ctx.strokeText(p.text, p.x, p.y - p.t * unit * 1.5);
      ctx.fillStyle = p.color;
      ctx.fillText(p.text, p.x, p.y - p.t * unit * 1.5);
    }
    ctx.globalAlpha = 1;
    ctx.restore();

    if (g.flash > 0) {
      ctx.fillStyle = 'rgba(255,50,50,' + (g.flash * 0.3) + ')';
      ctx.fillRect(0, 0, W, H);
    }

    if (cfg.backdrop) {                 // на тёмном рисунке счёт должен остаться виден
      ctx.fillStyle = 'rgba(255,255,255,0.75)';
      ctx.fillRect(0, 0, W, unit * 1.3);
    }
    ctx.fillStyle = '#222';
    ctx.font = Math.round(unit * 0.7) + 'px Hero, sans-serif';
    ctx.textAlign = 'left';
    const icon = T === 'dodger' ? '⏱' : '⭐';
    ctx.fillText(icon + ' ' + g.score + '/' + cfg.goal, unit * 0.4, unit * 0.7);
    ctx.textAlign = 'right';
    ctx.fillText('❤️'.repeat(Math.max(0, g.lives)), W - unit * 0.4, unit * 0.7);

    if (cfg.caption && g.t < CAPTION_SECONDS && !g.over) drawCaption();

    if (g.over && !cfg.demo) {
      ctx.fillStyle = 'rgba(0,0,0,0.45)';
      ctx.fillRect(0, 0, W, H);
      ctx.textAlign = 'center';
      ctx.font = Math.round(unit * 3) + 'px Hero, sans-serif';
      ctx.fillText(g.won ? '🎉' : '😢', W / 2, H / 2 - unit);
      ctx.font = Math.round(unit * 1.5) + 'px Hero, sans-serif';
      if (restartImg.complete && restartImg.naturalWidth > 0) {
        ctx.drawImage(restartImg, W / 2 - unit * 1.2, H / 2 + unit * 0.8, unit * 2.4, unit * 2.4);
      } else {
        ctx.fillText('🔁', W / 2, H / 2 + unit * 2);
      }
    }

    for (const c of g.confetti) {
      ctx.save();
      ctx.translate(c.x, c.y);
      ctx.rotate(c.rot);
      ctx.fillStyle = c.color;
      ctx.fillRect(-c.w / 2, -c.h / 2, c.w, c.h);
      ctx.restore();
    }
  }

  function loop(now) {
    const dt = Math.min(0.05, (now - last) / 1000);
    last = now;
    if (cfg && cfg.demo && g && g.over && performance.now() - g.overAt > 1000) reset();
    if (!paused) update(dt);
    draw();
    rafId = requestAnimationFrame(loop);
  }

  // ---------- 6. Управление пальцем ----------
  canvas.addEventListener('pointerdown', function (e) {
    if (!g || paused) return;
    if (g.over) {
      if (performance.now() - g.overAt > 600) reset();
      return;
    }
    targetX = e.clientX;
    if (cfg.template === 'jumper' && g.hero.h === 0) { g.hero.vy = unit * 17; sfx('jump'); }
    if (cfg.template === 'flyer') { g.hero.vy = -unit * 10; sfx('flap'); }
  });
  canvas.addEventListener('pointermove', function (e) { if (!paused) targetX = e.clientX; });
  window.addEventListener('resize', resize);

  window.startGame = (raw) => start(raw, false);
  window.startDemo = (raw) => start(raw, true);
  window.stopGame = () => { cancelAnimationFrame(rafId); };
  window.pauseGame = () => { paused = true; };
  window.resumeGame = () => { paused = false; last = performance.now(); };

  if (location.protocol.indexOf('http') === 0) {
    const name = new URLSearchParams(location.search).get('game') || 'stub_game';
    const demo = new URLSearchParams(location.search).get('demo') === '1';
    fetch(name + '.json').then(r => r.json()).then(j => start(j, demo));
  }
})();

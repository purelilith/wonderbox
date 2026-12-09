// Игровой движок. Снаружи вызывается одна функция: startGame(описаниеИгры)
(function () {
  'use strict';

  const canvas = document.getElementById('game');
  const ctx = canvas.getContext('2d');

  let W = 0, H = 0, unit = 0;      // размеры экрана и "единица длины"
  let cfg = null;                  // проверенное описание игры
  let g = null;                    // состояние текущей партии
  let heroImg = null;              // картинка героя (если нарисована)
  let rafId = 0, last = 0;
  let targetX = 0;                 // куда палец тянет героя

  const clamp = (v, a, b) => Math.max(a, Math.min(b, v));

  function resize() {
    W = canvas.width = window.innerWidth;
    H = canvas.height = window.innerHeight;
    unit = Math.min(W, H) / 10;
  }
  const radius = (size) => unit * 0.6 * size;
  const groundY = () => H * 0.8;

  // ---------- 1. Проверка описания игры ----------
  function normalize(raw) {
    raw = raw || {};
    const hero = raw.hero || {}, item = raw.collectible || {}, enemy = raw.enemy || {};
    const num = (v, d, lo, hi) => { v = Number(v); if (!isFinite(v)) v = d; return clamp(v, lo, hi); };
    const str = (v, d) => (typeof v === 'string' && v.length ? v.slice(0, 40) : d);
    return {
      template: raw.template === 'jumper' ? 'jumper' : 'collector',
      title: str(raw.title, 'Моя игра'),
      background: /^#[0-9a-fA-F]{6}$/.test(raw.background) ? raw.background : '#87CEEB',
      goal: Math.round(num(raw.goal, 10, 3, 50)),
      lives: Math.round(num(raw.lives, 3, 1, 9)),
      hero: {
        emoji: str(hero.emoji, '🐱'),
        sprite: (typeof hero.sprite === 'string' && hero.sprite.indexOf('data:image/') === 0) ? hero.sprite : null,
        size: num(hero.size, 1, 0.5, 2.5),
        speed: num(hero.speed, 1, 0.3, 3)
      },
      collectible: { emoji: str(item.emoji, '⭐'), size: num(item.size, 1, 0.5, 2.5) },
      enemy: {
        emoji: str(enemy.emoji, '👾'),
        size: num(enemy.size, 1, 0.5, 2.5),
        speed: num(enemy.speed, 1, 0.3, 3),
        count: Math.round(num(enemy.count, 3, 1, 8))
      }
    };
  }

  // ---------- 2. Старт и перезапуск ----------
  function start(raw) {
    cfg = normalize(raw);
    heroImg = null;
    if (cfg.hero.sprite) { heroImg = new Image(); heroImg.src = cfg.hero.sprite; }
    resize();
    reset();
    cancelAnimationFrame(rafId);
    last = performance.now();
    rafId = requestAnimationFrame(loop);
  }

  function reset() {
    targetX = W / 2;
    g = {
      score: 0, lives: cfg.lives, over: false, won: false, overAt: 0,
      t: 0, hurt: 0, timer: 0.5, objs: [],
      hero: { x: cfg.template === 'jumper' ? W * 0.2 : W / 2, h: 0, vy: 0 }
    };
  }

  function finish(won) { g.over = true; g.won = won; g.overAt = performance.now(); }

  // ---------- 3. Появление предметов и врагов ----------
  function spawn(dt) {
    g.timer -= dt;
    if (g.timer > 0) return;
    const enemiesNow = g.objs.filter(o => o.kind === 'enemy').length;
    const isEnemy = enemiesNow < cfg.enemy.count && Math.random() < 0.4;
    const spec = isEnemy ? cfg.enemy : cfg.collectible;
    const spd = isEnemy ? cfg.enemy.speed : 1;
    const r = radius(spec.size);
    const o = { kind: isEnemy ? 'enemy' : 'item', r: r, x: 0, y: 0, vx: 0, vy: 0 };
    if (cfg.template === 'collector') {
      o.x = r + Math.random() * (W - 2 * r);
      o.y = -r;
      o.vy = unit * 3 * spd;
    } else {
      o.x = W + r;
      o.vx = -unit * 5 * spd;
      o.y = isEnemy ? groundY() - r : groundY() - r - unit * (1.8 + Math.random() * 1.4);
    }
    g.objs.push(o);
    g.timer = (cfg.template === 'collector' ? 0.7 : 1.3) + Math.random() * 0.6;
  }

  // ---------- 4. Один шаг игры ----------
  function update(dt) {
    if (g.over) return;
    g.t += dt;
    if (g.hurt > 0) g.hurt -= dt;

    const hr = radius(cfg.hero.size);
    let hx, hy;
    if (cfg.template === 'collector') {
      g.hero.x += (targetX - g.hero.x) * Math.min(1, 8 * cfg.hero.speed * dt);
      g.hero.x = clamp(g.hero.x, hr, W - hr);
      hx = g.hero.x; hy = H - unit * 1.4;
    } else {
      g.hero.vy -= unit * 40 * dt;          // притяжение вниз
      g.hero.h += g.hero.vy * dt;
      if (g.hero.h <= 0) { g.hero.h = 0; g.hero.vy = 0; }
      hx = g.hero.x; hy = groundY() - hr - g.hero.h;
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
        if (g.score >= cfg.goal) finish(true);
        return false;
      }
      if (g.hurt <= 0) {
        g.lives--; g.hurt = 1;
        if (g.lives <= 0) finish(false);
      }
      return true;
    });
  }

  // ---------- 5. Рисование ----------
  function drawSprite(emoji, img, x, y, r) {
    if (img && img.complete && img.naturalWidth > 0) {
      ctx.drawImage(img, x - r, y - r, r * 2, r * 2);
    } else {
      ctx.font = Math.round(r * 1.8) + 'px sans-serif';
      ctx.fillText(emoji, x, y);
    }
  }

  function draw() {
    ctx.fillStyle = cfg.background;
    ctx.fillRect(0, 0, W, H);
    ctx.textAlign = 'center';
    ctx.textBaseline = 'middle';

    if (cfg.template === 'jumper') {
      ctx.fillStyle = '#6BBF59';
      ctx.fillRect(0, groundY(), W, H - groundY());
    }

    for (const o of g.objs) {
      const spec = o.kind === 'enemy' ? cfg.enemy : cfg.collectible;
      drawSprite(spec.emoji, null, o.x, o.y, o.r);
    }

    if (g.heroPos) {
      const blink = g.hurt > 0 && Math.floor(g.t * 10) % 2 === 0;
      ctx.globalAlpha = blink ? 0.35 : 1;
      drawSprite(cfg.hero.emoji, heroImg, g.heroPos.x, g.heroPos.y, g.heroPos.r);
      ctx.globalAlpha = 1;
    }

    // Панель: звёзды слева, сердечки справа
    ctx.fillStyle = '#222';
    ctx.font = Math.round(unit * 0.7) + 'px sans-serif';
    ctx.textAlign = 'left';
    ctx.fillText('⭐ ' + g.score + '/' + cfg.goal, unit * 0.4, unit * 0.7);
    ctx.textAlign = 'right';
    ctx.fillText('❤️'.repeat(Math.max(0, g.lives)), W - unit * 0.4, unit * 0.7);

    if (g.t < 2 && !g.over) {
      ctx.textAlign = 'center';
      ctx.font = 'bold ' + Math.round(unit * 0.8) + 'px sans-serif';
      ctx.fillText(cfg.title, W / 2, unit * 2);
    }

    if (g.over) {
      ctx.fillStyle = 'rgba(0,0,0,0.45)';
      ctx.fillRect(0, 0, W, H);
      ctx.textAlign = 'center';
      ctx.font = Math.round(unit * 3) + 'px sans-serif';
      ctx.fillText(g.won ? '🎉' : '😢', W / 2, H / 2 - unit);
      ctx.font = Math.round(unit * 1.5) + 'px sans-serif';
      ctx.fillText('🔁', W / 2, H / 2 + unit * 2);
    }
  }

  function loop(now) {
    const dt = Math.min(0.05, (now - last) / 1000);
    last = now;
    update(dt);
    draw();
    rafId = requestAnimationFrame(loop);
  }

  // ---------- 6. Управление пальцем ----------
  canvas.addEventListener('pointerdown', function (e) {
    if (!g) return;
    if (g.over) {
      if (performance.now() - g.overAt > 600) reset();
      return;
    }
    targetX = e.clientX;
    if (cfg.template === 'jumper' && g.hero.h === 0) g.hero.vy = unit * 17;
  });
  canvas.addEventListener('pointermove', function (e) { targetX = e.clientX; });
  window.addEventListener('resize', resize);

  window.startGame = start;

  // Для проверки в обычном браузере: запускаем заглушку сами
  if (location.protocol.indexOf('http') === 0) {
    const name = new URLSearchParams(location.search).get('game') || 'stub_game';
    fetch(name + '.json').then(r => r.json()).then(start);
  }
})();

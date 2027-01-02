const THICK = 30;
let tower, slab, cut, camera, perfect, shake;
const colour = i => `hsl(${(200 + i * 9) % 360} 72% ${58 + Math.sin(i / 3) * 5}%)`;
function next() { const t = tower[tower.length - 1], left = tower.length % 2; slab = {x: left ? -t.w : W, w: t.w, v: (left ? 1 : -1) * Math.min(330, 150 + tower.length * 5)}; }
const level = i => H - 110 - i * THICK + camera;
play({
    id: 'stack', title: 'Stack Up', colour: '#2C9CDB', help: 'Tap, or press the down arrow, to drop the slab. Only what lies on the tower stays.',
    start() { tower = [{x: W / 2 - 85, w: 170}]; cut = []; camera = 0; perfect = 0; shake = 0; next(); },
    step(dt) {
        slab.x += slab.v * dt; shake -= dt;
        if (slab.x < -slab.w * .55 && slab.v < 0 || slab.x + slab.w > W + slab.w * .55 && slab.v > 0) slab.v *= -1;
        camera += (Math.max(0, tower.length * THICK - H * .42) - camera) * Math.min(1, dt * 6);
        for (const c of cut) { c.v += 900 * dt; c.y += c.v * dt; c.x += c.side * 60 * dt; }
        cut = cut.filter(c => c.y < H + 60);
    },
    draw(t) {
        const s = (200 + tower.length * 4) % 360;
        sky(`hsl(${s} 55% 26%)`, `hsl(${(s + 40) % 360} 60% 12%)`);
        for (let i = 0; i < 26; i++) { g.globalAlpha = .35 + .3 * Math.sin(t * 2 + i); ball(i * 83 % W, (i * 137 + camera * .2) % H, 1.5, '#fff'); } g.globalAlpha = 1;
        const slabAt = (x, y, w, i) => { box(x, y, w, THICK - 1, 4, colour(i)); box(x, y, w, 7, 4, 'rgba(255,255,255,.28)'); g.fillStyle = 'rgba(0,0,0,.14)'; g.fillRect(x, y + THICK - 8, w, 7); };
        g.fillStyle = 'rgba(0,0,0,.25)'; g.fillRect(tower[0].x + 10, level(0) + THICK, tower[0].w - 20, H);
        tower.forEach((k, i) => { const y = level(i); if (y < H + 20) slabAt(k.x, y, k.w, i); });
        if (state !== 'over') slabAt(slab.x, level(tower.length) - 6, slab.w, tower.length);
        for (const c of cut) slabAt(c.x, c.y, c.w, c.i);
        if (shake > 0) text(perfect > 1 ? 'Perfect x' + perfect : 'Perfect!', W / 2, level(tower.length) - 44, 24, `rgba(255,255,255,${clamp(shake * 2, 0, 1)})`);
    },
    down() {
        const t = tower[tower.length - 1], i = tower.length, y = level(i), off = slab.x - t.x;
        if (Math.abs(off) < 5) { perfect++; shake = .8; score += Math.min(5, perfect); const grow = perfect > 2 ? Math.min(12, 190 - t.w) : 0; tower.push({x: clamp(t.x - grow / 2, 4, W - t.w - grow - 4), w: t.w + grow}); burst(t.x, y + THICK, '#fff', 8); burst(t.x + t.w, y + THICK, '#fff', 8); }
        else {
            perfect = 0;
            const x = Math.max(slab.x, t.x), w = Math.min(slab.x, t.x) + t.w - x;
            if (w <= 0) { cut.push({x: slab.x, w: slab.w, y, v: 0, side: Math.sign(off), i}); over(score > 30 ? 'What a tower!' : 'Missed!'); return; }
            cut.push({x: off > 0 ? x + w : slab.x, w: Math.abs(off), y, v: 0, side: Math.sign(off), i});
            tower.push({x, w});
        }
        score++;
        next();
    },
    key(k) { if (k === 'down' || k === 'go') this.down(); }
});

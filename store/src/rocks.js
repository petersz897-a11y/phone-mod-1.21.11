let ship, goal, shots, rocks, gifts, reload, wait, time, shield, triple, safe, stars;
function rock(x, y, r, vx, vy) { const p = []; for (let i = 0; i < 9; i++) p.push(rnd(.78, 1.08)); return {x, y, r, vx, vy, p, a: rnd(0, 6), spin: rnd(-1.5, 1.5), hits: r > 30 ? 4 : r > 18 ? 2 : 1, flash: 0}; }
play({
    id: 'rocks', title: 'Space Rocks', colour: '#E0562F', help: 'Steer with your finger, the mouse or the arrow keys. Your ship shoots by itself.',
    start() { ship = goal = W / 2; shots = []; rocks = []; gifts = []; reload = 0; wait = .6; time = 0; shield = 3; triple = 0; safe = 0; stars = Array.from({length: 60}, () => [rnd(0, W), rnd(0, H), rnd(.3, 1)]); },
    step(dt) {
        time += dt; triple -= dt; safe -= dt;
        ship += (goal - ship) * Math.min(1, dt * 14);
        const sy = H - 78;
        if ((reload -= dt) <= 0) { reload = .17; for (const vx of triple > 0 ? [-110, 0, 110] : [0]) shots.push({x: ship, y: sy - 22, vx}); }
        if ((wait -= dt) <= 0) { wait = Math.max(.34, 1.15 - time * .011); rocks.push(rock(rnd(24, W - 24), -40, pick([14, 22, 22, 34]), rnd(-35, 35), rnd(75, 125) + Math.min(130, time * 1.4))); }
        for (const s of shots) { s.y -= 620 * dt; s.x += s.vx * dt; }
        for (const r of rocks) {
            r.x += r.vx * dt; r.y += r.vy * dt; r.a += r.spin * dt; r.flash -= dt;
            if (r.x < r.r && r.vx < 0 || r.x > W - r.r && r.vx > 0) r.vx *= -1;
            for (const s of shots) if (!s.hit && r.hits > 0 && Math.hypot(s.x - r.x, s.y - r.y) < r.r + 4) {
                s.hit = true; r.flash = .07;
                if (--r.hits > 0) continue;
                score += r.r > 30 ? 5 : r.r > 18 ? 3 : 2;
                burst(r.x, r.y, '#C9A38A', 12, 170);
                if (r.r > 30) for (const k of [-1, 1]) rocks.push(rock(r.x + k * 12, r.y, 17, k * rnd(40, 90), r.vy * .9));
                if (Math.random() < .07) gifts.push({x: r.x, y: r.y, kind: pick(['triple', 'shield'])});
            }
            if (r.hits > 0 && safe <= 0 && Math.hypot(ship - r.x, sy - r.y) < r.r + 13) { r.hits = 0; safe = 1.4; burst(ship, sy, '#FF8A4D', 22, 240); if (--shield <= 0) { over(score > 200 ? 'Star pilot!' : 'Crashed'); return; } }
        }
        for (const i of gifts) { i.y += 120 * dt; if (Math.hypot(ship - i.x, sy - i.y) < 30) { if (i.kind === 'triple') triple = 9; else shield = Math.min(5, shield + 1); burst(i.x, i.y, '#7CF0D0', 14); i.y = H + 99; } }
        shots = shots.filter(s => !s.hit && s.y > -20); rocks = rocks.filter(r => r.hits > 0 && r.y < H + 50); gifts = gifts.filter(i => i.y < H + 30);
    },
    draw(t) {
        sky('#0B1030', '#1F1238');
        for (const [x, y, z] of stars) { g.globalAlpha = z; ball(x, (y + time * 60 * z) % H, z * 1.7, '#fff'); } g.globalAlpha = 1;
        for (const s of shots) box(s.x - 2, s.y - 9, 4, 16, 2, '#7CF0D0');
        for (const r of rocks) { const p = [], q = []; r.p.forEach((k, i) => { const a = r.a + i * Math.PI * 2 / 9; p.push(r.x + Math.cos(a) * r.r * k, r.y + Math.sin(a) * r.r * k); q.push(r.x - r.r * .14 + Math.cos(a) * r.r * k * .72, r.y - r.r * .14 + Math.sin(a) * r.r * k * .72); }); shape(r.flash > 0 ? '#fff' : '#7A5B4C', ...p); shape(r.flash > 0 ? '#fff' : '#9A7560', ...q); ball(r.x + r.r * .2, r.y + r.r * .1, r.r * .17, '#6B4E41'); ball(r.x - r.r * .3, r.y - r.r * .25, r.r * .11, '#6B4E41'); }
        for (const i of gifts) { ball(i.x, i.y, 14, i.kind === 'triple' ? '#2FB8A0' : '#3D8BFF'); text(i.kind === 'triple' ? 'x3' : '+', i.x, i.y + 1, i.kind === 'triple' ? 13 : 20); }
        const y = H - 78, tilt = clamp((goal - ship) / 60, -1, 1);
        if (state !== 'over' && (safe <= 0 || Math.sin(t * 30) > 0)) {
            shape('#FF9A3D', ship - 6, y + 14, ship + 6, y + 14, ship, y + 27 + Math.sin(t * 40) * 5);
            shape('#C43E2A', ship - 21 + tilt * 3, y + 15, ship - 6, y - 4, ship - 5, y + 13); shape('#C43E2A', ship + 21 + tilt * 3, y + 15, ship + 6, y - 4, ship + 5, y + 13);
            shape('#F2F4FA', ship, y - 24, ship + 9, y + 2, ship + 7, y + 15, ship - 7, y + 15, ship - 9, y + 2); ball(ship, y - 3, 4.5, '#3D8BFF');
        }
        for (let i = 0; i < shield; i++) shape('#FF6B5E', W / 2 - 26 + i * 15, 31, W / 2 - 20 + i * 15, 19, W / 2 - 14 + i * 15, 31);
    },
    down(x) { goal = clamp(x, 18, W - 18); }, move(x) { goal = clamp(x, 18, W - 18); }, key(k) { if (k === 'left' || k === 'right') goal = clamp(goal + (k === 'left' ? -58 : 58), 18, W - 18); }
});

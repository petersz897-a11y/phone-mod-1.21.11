const GAP = 168, SPACE = 196, THICK = 58;
let y, vy, walls, way, flap, lamps;
function wall(x) { const room = H - 140 - GAP, before = walls[walls.length - 1]; const top = before ? clamp(before.top + rnd(-170, 170), 50, room + 50) : H / 2 - GAP / 2; return {x, top, passed: false, lamp: Math.random() < .5}; }
function rock(x, from, to, seed) { // a dripstone from the roof or the floor, its tip at "to"
    const d = Math.sign(to - from), w = THICK / 2;
    shape('#3B3150', x - w - 6, from, x - w, to - d * 46, x - w * .55, to - d * 16, x - 5, to, x + 5, to, x + w * .6, to - d * 20, x + w, to - d * 50, x + w + 6, from);
    shape('#55476F', x - w + 4, from, x - w + 8, to - d * 50, x - w * .4, to - d * 22, x - 4, to - d * 6, x - w * .2, to - d * 60, x - w * .3, from);
}
play({
    id: 'bat', title: 'Cave Bat', colour: '#8A5CF6', help: 'Tap, or press the up arrow, to flap. Fly between the stones.',
    start() { y = H * .45; vy = -330; way = 0; flap = 0; walls = []; for (let i = 0; i < 4; i++) walls.push(wall(W + 130 + i * SPACE)); },
    step(dt) {
        const speed = Math.min(235, 135 + score * 2);
        way += speed * dt; flap += dt;
        vy += 980 * dt; y += vy * dt;
        for (const w of walls) {
            w.x -= speed * dt;
            if (!w.passed && w.x < 96) { w.passed = true; score++; if (w.lamp) { score++; burst(w.x, w.top + GAP / 2, '#FFD76A', 10); } }
            if (Math.abs(w.x - 100) < THICK / 2 + 8 && (y < w.top + 9 || y > w.top + GAP - 9)) end();
        }
        if (walls[0].x < -60) { walls.shift(); walls.push(wall(walls[walls.length - 1].x + SPACE)); }
        if (y > H - 26 || y < 6) end();
    },
    draw(t) {
        sky('#1B1430', '#3A2350');
        for (let i = 0; i < 7; i++) { const x = ((i * 74 - way * .3) % 518 + 518) % 518 - 60, h = 60 + i * 37 % 90; shape('#2A1F42', x, H, x + 34, H - 130 - h, x + 68, H); shape('#2A1F42', x + 20, 0, x + 50, 60 + h, x + 80, 0); }
        for (const w of walls) {
            rock(w.x, 0, w.top); rock(w.x, H, w.top + GAP);
            if (w.lamp && !w.passed) { const ly = w.top + GAP / 2 + Math.sin(t * 3 + w.x) * 4; ball(w.x, ly, 15, 'rgba(255,215,106,.22)'); ball(w.x, ly, 8, '#FFD76A'); ball(w.x - 2, ly - 2, 3, '#FFF6D0'); }
        }
        g.fillStyle = '#241A38'; g.fillRect(0, H - 18, W, 18);
        const up = Math.cos(Math.min(1, flap * 4) * Math.PI) * 14;
        g.save(); g.translate(100, y); g.rotate(clamp(vy / 900, -.4, .7));
        for (const s of [-1, 1]) shape('#6D4BC4', s * 6, -3, s * 20, -8 - up, s * 33, -2 - up * .8, s * 27, 4 - up * .4, s * 20, 2 - up * .2, s * 14, 8, s * 6, 8);
        shape('#8D69E8', -9, -6, -8, -19, -1, -10); shape('#8D69E8', 9, -6, 8, -19, 1, -10);
        ball(0, 0, 12.5, '#8D69E8'); ball(4, -2, 3.6, '#fff'); ball(-5, -2, 3.6, '#fff'); ball(5, -2, 1.9, '#1A1030'); ball(-4, -2, 1.9, '#1A1030'); shape('#fff', -3, 5, 0, 5, -1.5, 9); shape('#fff', 1, 5, 4, 5, 2.5, 9);
        g.restore();
    },
    down() { vy = -330; flap = 0; }, key(k) { if (k === 'up' || k === 'go') this.down(); }
});
function end() { if (state !== 'play') return; burst(100, y, '#8D69E8', 20, 220); over(score > 20 ? 'Great flight!' : 'Bonk!'); }

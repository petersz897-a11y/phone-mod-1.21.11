const JUMP = 640, PULL = 1150;
let x, y, vx, vy, goal, steps, climbed, squash, highest;
function step(at) { const r = Math.random(), hard = Math.min(1, climbed / 9000), w = 74 - hard * 20; return {x: rnd(6, W - w - 6), y: at, w, kind: r < .12 + hard * .2 ? 'move' : r < .2 + hard * .34 ? 'weak' : r > .93 ? 'spring' : 'firm', vx: rnd(45, 90 + hard * 60) * (int(2) ? 1 : -1)}; }
function fill() { while (highest > -60) { highest -= rnd(52, 78 + Math.min(45, climbed / 160)); steps.push(step(highest)); } }
play({
    id: 'hop', title: 'Sky Hop', colour: '#F2789F', help: 'You hop by yourself. Steer with your finger, the mouse or the arrow keys. Higher!',
    start() { x = goal = W / 2; y = H - 120; vx = 0; vy = -JUMP; climbed = 0; squash = 0; highest = H - 50; steps = [{x: W / 2 - 50, y: H - 50, w: 100, kind: 'firm', vx: 0}]; fill(); },
    step(dt) {
        const before = x;
        x += (goal - x) * Math.min(1, dt * 9); vx = (x - before) / dt;
        vy += PULL * dt; y += vy * dt; squash -= dt;
        for (const s of steps) {
            if (s.kind === 'move') { s.x += s.vx * dt; if (s.x < 4 && s.vx < 0 || s.x + s.w > W - 4 && s.vx > 0) s.vx *= -1; }
            if (s.gone) { s.fall = (s.fall || 0) + 500 * dt; s.y += s.fall * dt; continue; }
            if (vy > 0 && y + 15 > s.y && y + 15 - vy * dt <= s.y + 6 && x > s.x - 9 && x < s.x + s.w + 9) {
                vy = s.kind === 'spring' ? -JUMP * 1.65 : -JUMP; y = s.y - 15; squash = .18;
                burst(x, s.y, s.kind === 'spring' ? '#FFE27A' : '#fff', s.kind === 'spring' ? 16 : 5, 90);
                if (s.kind === 'weak') s.gone = true;
            }
        }
        const line = H * .42;
        if (y < line) { const d = line - y; y = line; climbed += d; highest += d; for (const s of steps) s.y += d; for (const s of sparks) s.y += d; fill(); }
        steps = steps.filter(s => s.y < H + 30);
        score = Math.floor(climbed / 10);
        if (y > H + 30) over(score > 500 ? 'Sky high!' : 'You fell');
    },
    draw(t) {
        const k = Math.min(1, climbed / 12000), mix = (a, b) => a.map((v, i) => Math.round(v + (b[i] - v) * k));
        sky(`rgb(${mix([110, 196, 255], [22, 18, 62])})`, `rgb(${mix([255, 224, 236], [88, 52, 128])})`);
        for (let i = 0; i < 8; i++) { const cy = ((i * 131 + climbed * .25) % (H + 120)) - 60, cx = (i * 97) % W; g.globalAlpha = .5 - k * .25; for (const [dx, r] of [[-18, 12], [0, 18], [20, 13]]) ball(cx + dx, cy, r, '#fff'); g.globalAlpha = 1; }
        for (const s of steps) {
            box(s.x, s.y, s.w, 13, 6.5, {firm: '#4FBF6B', move: '#4D9BFF', weak: '#C79A6B', spring: '#4FBF6B'}[s.kind]); box(s.x + 5, s.y + 2, s.w - 10, 3.5, 2, 'rgba(255,255,255,.45)');
            if (s.kind === 'spring') { box(s.x + s.w / 2 - 11, s.y - 7, 22, 8, 3, '#FFC93D'); }
            if (s.kind === 'weak') { g.strokeStyle = '#8B6440'; g.lineWidth = 1.6; g.beginPath(); g.moveTo(s.x + s.w * .4, s.y); g.lineTo(s.x + s.w * .48, s.y + 7); g.lineTo(s.x + s.w * .42, s.y + 13); g.stroke(); }
        }
        const q = squash > 0 ? squash * 2.4 : 0, face = clamp(vx / 60, -3, 3);
        g.save(); g.translate(x, y + 15); g.scale(1 + q, 1 - q);
        for (const s of [-1, 1]) { g.save(); g.translate(s * 7, -28); g.rotate(s * .18 - face * .05); g.fillStyle = '#F2789F'; g.beginPath(); g.ellipse(0, -7, 4.5, 12, 0, 0, 7); g.fill(); g.restore(); }
        box(-15, -32, 30, 32, 14, '#F2789F'); box(-9, -14, 18, 12, 6, '#FFC4D6');
        for (const s of [-1, 1]) { ball(s * 6 + face, -20, 3.1, '#3A1426'); ball(s * 6 + face - 1, -21.2, 1, '#fff'); }
        g.restore();
    },
    down(px) { goal = clamp(px, 14, W - 14); }, move(px) { goal = clamp(px, 14, W - 14); }, key(k) { if (k === 'left' || k === 'right') goal = clamp(goal + (k === 'left' ? -62 : 62), 14, W - 14); }
});

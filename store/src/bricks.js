const COLOURS = ['#FF5D5D', '#FF9F43', '#FFD93D', '#5BD96A', '#4DA3FF', '#B47CFF'], BW = 48, BH = 18, TOP = 64;
let paddle, goal, wide, balls, bricks, gifts, lives, level;
const width = () => wide > 0 ? 112 : 74, floor = () => H - 64;
function serve() { balls = [{x: paddle, y: floor() - 12, vx: rnd(-90, 90), vy: -1, stuck: .7}]; }
function build() {
    bricks = [];
    const rows = Math.min(8, 4 + level);
    for (let y = 0; y < rows; y++) for (let x = 0; x < 7; x++) {
        if (level % 3 === 2 && (x + y) % 3 === 0 || level % 3 === 0 && x === 3) continue; // other patterns later
        bricks.push({x: 12 + x * BW, y: TOP + y * (BH + 4), colour: COLOURS[y % 6], hits: level > 1 && y === 0 ? 2 : 1});
    }
    gifts = []; wide = 0; serve();
}
play({
    id: 'bricks', title: 'Brick Bash', colour: '#4D7CFF', help: 'Move the bat with your finger, the mouse or the arrow keys. Clear the wall.',
    start() { paddle = goal = W / 2; lives = 3; level = 1; build(); },
    step(dt) {
        wide -= dt;
        paddle += (goal - paddle) * Math.min(1, dt * 22);
        const half = width() / 2, speed = Math.min(520, 290 + level * 22);
        for (const b of balls) {
            if (b.stuck > 0) { b.stuck -= dt; b.x = paddle; b.y = floor() - 12; continue; }
            const l = Math.hypot(b.vx, b.vy) || 1;
            b.vx *= speed / l; b.vy *= speed / l;
            for (let s = 0; s < 3; s++) { // small steps, so that it never jumps through a brick
                b.x += b.vx * dt / 3; b.y += b.vy * dt / 3;
                if (b.x < 8 && b.vx < 0 || b.x > W - 8 && b.vx > 0) b.vx *= -1;
                if (b.y < 52 && b.vy < 0) b.vy *= -1;
                if (b.vy > 0 && b.y > floor() - 8 && b.y < floor() + 10 && Math.abs(b.x - paddle) < half + 6) { const a = clamp((b.x - paddle) / half, -1, 1) * 1.05; b.vx = Math.sin(a) * speed; b.vy = -Math.cos(a) * speed; }
                const hit = bricks.find(k => b.x > k.x - 7 && b.x < k.x + BW - 4 + 7 && b.y > k.y - 7 && b.y < k.y + BH + 7);
                if (!hit) continue;
                const dx = Math.min(b.x - hit.x + 7, hit.x + BW + 3 - b.x), dy = Math.min(b.y - hit.y + 7, hit.y + BH + 7 - b.y);
                if (dx < dy) b.vx = Math.abs(b.vx) * (b.x < hit.x + BW / 2 ? -1 : 1); else b.vy = Math.abs(b.vy) * (b.y < hit.y + BH / 2 ? -1 : 1);
                if (--hit.hits > 0) continue;
                bricks.splice(bricks.indexOf(hit), 1);
                score += 10;
                burst(hit.x + BW / 2, hit.y + BH / 2, hit.colour, 7, 130);
                if (Math.random() < .11) gifts.push({x: hit.x + BW / 2, y: hit.y, kind: pick(['wide', 'ball', 'ball'])});
            }
            if (Math.abs(b.vy) < 60) b.vy = b.vy < 0 ? -60 : 60; // never for ever from side to side
        }
        balls = balls.filter(b => b.y < H + 20);
        for (const i of gifts) {
            i.y += 130 * dt;
            if (i.y > floor() - 10 && i.y < floor() + 14 && Math.abs(i.x - paddle) < half + 12) {
                i.y = H + 99; score += 5; burst(i.x, floor(), '#FFE27A', 12);
                if (i.kind === 'wide') wide = 12; else { const b = balls[0] || {x: paddle, y: floor() - 20}; balls.push({x: b.x, y: b.y, vx: -100, vy: -300}, {x: b.x, y: b.y, vx: 130, vy: -300}); }
            }
        }
        gifts = gifts.filter(i => i.y < H + 20);
        if (!bricks.length) { score += 50; level++; build(); }
        else if (!balls.length) { if (--lives) serve(); else over('The wall won'); }
    },
    draw() {
        sky('#1B2350', '#0D1029');
        for (const k of bricks) { box(k.x, k.y, BW - 4, BH, 5, k.hits > 1 ? '#C9CFDC' : k.colour); box(k.x + 3, k.y + 2, BW - 10, 4, 2, 'rgba(255,255,255,.35)'); }
        for (const i of gifts) { box(i.x - 15, i.y - 9, 30, 18, 9, i.kind === 'wide' ? '#35C6C0' : '#FF7AB8'); text(i.kind === 'wide' ? '<->' : '+2', i.x, i.y + 1, 12); }
        const half = width() / 2;
        box(paddle - half, floor(), half * 2, 13, 6.5, '#E9EEFF'); box(paddle - half + 8, floor() + 3, half * 2 - 16, 3, 1.5, '#9DB2FF');
        for (const b of balls) { ball(b.x, b.y, 7.5, '#fff'); ball(b.x - 2, b.y - 2, 2.5, '#BFD0FF'); }
        for (let i = 0; i < lives; i++) ball(W / 2 - 16 + i * 16, 26, 5, '#FF6B81');
        text('Level ' + level, W / 2, H - 22, 14, 'rgba(255,255,255,.55)', 'center', 600);
    },
    down(x) { goal = x; for (const b of balls) b.stuck = 0; }, move(x) { goal = clamp(x, 30, W - 30); },
    key(k) { if (k === 'left' || k === 'right') goal = clamp(goal + (k === 'left' ? -52 : 52), 30, W - 30); else for (const b of balls) b.stuck = 0; }
});

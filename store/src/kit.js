'use strict';
// What every game shares: a canvas 360 units wide, finger / mouse / arrow keys, score, best score, pause and the start page.
// A game calls play({id, title, colour, help, start, step(dt), draw, down, move, up, key, calm}) and uses g to draw.
const canvas = document.createElement('canvas'), g = canvas.getContext('2d');
document.body.append(canvas);
const W = 360;
let H = 700, game, state = 'ready', score = 0, best = 0, unit = 1, closedAt = -1000, note = '', sparks = [], newBest = false, kept = 0;

const rnd = (a, b) => a + Math.random() * (b - a), int = n => Math.floor(Math.random() * n), pick = a => a[int(a.length)];
const clamp = (v, a, b) => Math.max(a, Math.min(b, v));

function box(x, y, w, h, r, fill) { g.fillStyle = fill; g.beginPath(); g.roundRect(x, y, w, h, r); g.fill(); }
function ball(x, y, r, fill) { g.fillStyle = fill; g.beginPath(); g.arc(x, y, r, 0, 7); g.fill(); }
function shape(fill, ...p) { g.fillStyle = fill; g.beginPath(); for (let i = 0; i < p.length; i += 2) g.lineTo(p[i], p[i + 1]); g.closePath(); g.fill(); }
function text(s, x, y, size, fill = '#fff', align = 'center', weight = 700) { g.font = `${weight} ${size}px system-ui, "Segoe UI", sans-serif`; g.textAlign = align; g.textBaseline = 'middle'; g.fillStyle = fill; g.fillText(s, x, y); }
function sky(top, bottom) { const s = g.createLinearGradient(0, 0, 0, H); s.addColorStop(0, top); s.addColorStop(1, bottom); g.fillStyle = s; g.fillRect(0, 0, W, H); }
function burst(x, y, colour, n = 10, speed = 160) { for (let i = 0; i < n; i++) { const a = rnd(0, 6.3), v = rnd(.3, 1) * speed; sparks.push({x, y, vx: Math.cos(a) * v, vy: Math.sin(a) * v, t: rnd(.3, .6), r: rnd(2, 4.5), colour}); } }
function lines(s, x, y, size, width, fill) {
    let row = '';
    for (const word of s.split(' ')) {
        if (row && g.measureText(row + ' ' + word).width > width) { text(row, x, y, size, fill, 'center', 500); y += size * 1.4; row = word; }
        else row = row ? row + ' ' + word : word;
        g.font = `500 ${size}px system-ui, "Segoe UI", sans-serif`;
    }
    text(row, x, y, size, fill, 'center', 500);
}

function saved(key, value) { // keeps working where nothing can be stored
    try { if (value !== undefined) localStorage.setItem(game.id + '.' + key, value); return localStorage.getItem(game.id + '.' + key); } catch (e) { return null; }
}
function over(why) {
    state = 'over';
    note = why;
    closedAt = performance.now();
    newBest = score > best;
    if (newBest) saved('best', best = score);
}
function begin() { score = 0; sparks = []; state = 'play'; game.start(); }
/** Called by the phone when nobody is looking. */
function phonePause() { if (state === 'play' && !game.calm) state = 'pause'; }

function tapped() { // true when the tap belonged to one of the pages
    if (state === 'play') return false;
    if (state === 'pause') state = 'play';
    else if (performance.now() - closedAt > 500) begin();
    return true;
}
function at(e) { return [e.clientX / unit, e.clientY / unit]; }
let held = false;
canvas.addEventListener('pointerdown', e => { e.preventDefault(); if (tapped()) return; held = true; game.down?.(...at(e)); });
addEventListener('pointermove', e => { if (state === 'play') game.move?.(...at(e), held); });
for (const end of ['pointerup', 'pointercancel']) addEventListener(end, e => { if (held && state === 'play') game.up?.(...at(e)); held = false; });
addEventListener('contextmenu', e => e.preventDefault());
addEventListener('keydown', e => {
    const k = {ArrowLeft: 'left', ArrowRight: 'right', ArrowUp: 'up', ArrowDown: 'down', Enter: 'go'}[e.key];
    if (!k) return;
    e.preventDefault();
    if (!e.repeat && tapped()) return;
    if (state === 'play') game.key?.(k);
});
addEventListener('visibilitychange', () => { if (document.hidden) phonePause(); });

function fit() {
    const d = devicePixelRatio || 1;
    unit = Math.max(1, innerWidth) / W;
    H = Math.max(1, innerHeight) / unit;
    canvas.width = Math.round(innerWidth * d);
    canvas.height = Math.round(innerHeight * d);
    if (state === 'play' && game?.calm !== true) state = 'pause';
}
addEventListener('resize', fit);

function page(title, small, hint) {
    g.fillStyle = 'rgba(8,10,18,.62)';
    g.fillRect(0, 0, W, H);
    const y = H / 2 - 100;
    box(28, y, W - 56, 200, 26, 'rgba(24,28,42,.96)');
    text(title, W / 2, y + 44, 29);
    g.font = '500 15px system-ui, "Segoe UI", sans-serif';
    lines(small, W / 2, y + 80, 15, W - 104, '#B9C0D2');
    box(W / 2 - 84, y + 140, 168, 42, 21, game.colour);
    text(hint, W / 2, y + 162, 17, '#fff');
}
let last = 0;
function frame(t) {
    const dt = Math.min(.034, (t - last) / 1000);
    last = t;
    if (state === 'play') game.step(dt);
    if (score > Math.max(best, kept)) saved('best', kept = score); // at once: the phone may be closed in the middle of a round
    g.setTransform(canvas.width / W, 0, 0, canvas.width / W, 0, 0);
    game.draw(t / 1000);
    for (const s of sparks) { s.t -= dt; s.x += s.vx * dt; s.y += s.vy * dt; s.vy += 300 * dt; g.globalAlpha = clamp(s.t * 3, 0, 1); ball(s.x, s.y, s.r, s.colour); }
    g.globalAlpha = 1;
    sparks = sparks.filter(s => s.t > 0);
    box(10, 10, 26 + String(score).length * 12, 30, 15, 'rgba(0,0,0,.35)');
    text(score, 23, 26, 19, '#fff', 'left');
    text('Best ' + Math.max(best, score), W - 14, 26, 14, 'rgba(255,255,255,.85)', 'right', 600);
    if (state === 'ready') page(game.title, game.help, 'Tap to play');
    if (state === 'pause') page('Paused', 'Your game waited for you.', 'Go on');
    if (state === 'over') page(note, newBest ? `New best score: ${score}!` : `Score ${score}. Best ${best}.`, 'Play again');
    requestAnimationFrame(frame);
}
function play(it) {
    game = it;
    best = Number(saved('best')) || 0;
    fit();
    game.start();
    requestAnimationFrame(t => { last = t; frame(t); });
}

const COLS = 15, SIZE = 24, TOP = 52;
let rows, snake, old, dir, turns, food, star, wait, eaten, from;
const same = (a, b) => a && a[0] === b[0] && a[1] === b[1];
function free() { let c; do c = [int(COLS), int(rows)]; while (snake.some(s => same(s, c)) || same(food, c) || same(star, c)); return c; }
function turn(x, y) { const l = turns[turns.length - 1] || dir; if (turns.length < 3 && (x ? !l[0] : !l[1])) turns.push([x, y]); }
const mid = c => [c[0] * SIZE + SIZE / 2, TOP + c[1] * SIZE + SIZE / 2];
play({
    id: 'snake', title: 'Garden Snake', colour: '#2FA84F', help: 'Swipe or use the arrow keys. Eat apples, and not yourself.',
    start() {
        rows = Math.floor((H - TOP - 8) / SIZE);
        const y = Math.floor(rows / 2);
        snake = [[5, y], [4, y], [3, y]]; old = snake.map(s => [...s]); dir = [1, 0]; turns = []; food = star = null; food = free(); wait = 0; eaten = 0;
    },
    step(dt) {
        const pace = Math.max(.085, .17 - eaten * .0022);
        wait += dt / pace;
        if (wait < 1) return;
        wait -= 1;
        dir = turns.shift() || dir;
        const head = [snake[0][0] + dir[0], snake[0][1] + dir[1]];
        if (head[0] < 0 || head[1] < 0 || head[0] >= COLS || head[1] >= rows || snake.slice(0, -1).some(s => same(s, head))) { wait = 1; burst(...mid(snake[0]), '#FF6B5E', 18); over(snake.length > 20 ? 'What a snake!' : 'Ouch!'); return; }
        old = snake.map(s => [...s]);
        snake.unshift(head);
        if (same(food, head)) { score++; eaten++; burst(...mid(head), '#FF5A4D'); food = free(); if (eaten % 6 === 0) star = free(); old.push(old[old.length - 1]); }
        else { snake.pop(); if (same(star, head)) { score += 5; burst(...mid(head), '#FFD447', 20); star = null; } }
    },
    draw(t) {
        sky('#1E6B3A', '#124A2A');
        for (let y = 0; y < rows; y++) for (let x = 0; x < COLS; x++) if ((x + y) % 2) { g.fillStyle = 'rgba(255,255,255,.045)'; g.fillRect(x * SIZE, TOP + y * SIZE, SIZE, SIZE); }
        g.fillStyle = 'rgba(0,0,0,.25)'; g.fillRect(0, 0, W, TOP);
        if (food) { const [x, y] = mid(food), r = 8.5 + Math.sin(t * 5) * .8; ball(x, y + 1, r, '#F0443A'); ball(x - 3, y - 2, 2.5, '#FF9A8F'); g.strokeStyle = '#6B3A1E'; g.lineWidth = 2; g.beginPath(); g.moveTo(x, y - 7); g.lineTo(x + 2, y - 12); g.stroke(); shape('#8FE06B', x + 2, y - 11, x + 9, y - 14, x + 7, y - 8); }
        if (star) { const [x, y] = mid(star), p = []; for (let i = 0; i < 10; i++) { const a = i * Math.PI / 5 + t * 2, r = i % 2 ? 5 : 11; p.push(x + Math.sin(a) * r, y - Math.cos(a) * r); } shape('#FFD447', ...p); }
        const k = Math.min(1, wait), body = snake.map((s, i) => { const a = mid(old[i] || s), b = mid(s); return [a[0] + (b[0] - a[0]) * k, a[1] + (b[1] - a[1]) * k]; });
        g.lineCap = g.lineJoin = 'round';
        for (const [colour, width] of [['#0E3B20', 21], ['#8BE04E', 17], ['#B9F27C', 6]]) { g.strokeStyle = colour; g.lineWidth = width; g.beginPath(); body.forEach(p => g.lineTo(...p)); g.stroke(); }
        const [x, y] = body[0], [dx, dy] = dir;
        ball(x, y, 11.5, '#8BE04E');
        for (const s of [-1, 1]) { ball(x + dx * 4 - dy * 5 * s, y + dy * 4 + dx * 5 * s, 3.6, '#fff'); ball(x + dx * 5.5 - dy * 5 * s, y + dy * 5.5 + dx * 5 * s, 1.9, '#10240F'); }
    },
    down(x, y) { from = [x, y]; },
    move(x, y, held) {
        if (!held || !from) return;
        const dx = x - from[0], dy = y - from[1];
        if (Math.max(Math.abs(dx), Math.abs(dy)) < 20) return;
        if (Math.abs(dx) > Math.abs(dy)) turn(Math.sign(dx), 0); else turn(0, Math.sign(dy));
        from = [x, y];
    },
    key(k) { if (k === 'left' || k === 'right') turn(k === 'left' ? -1 : 1, 0); else if (k !== 'go') turn(0, k === 'up' ? -1 : 1); }
});

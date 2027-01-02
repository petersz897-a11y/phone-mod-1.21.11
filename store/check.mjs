// Plays every game with random fingers and keys, without a browser: node store/check.mjs
// Fails when a game throws, draws something that isn't a number, or can't be lost (gems and dig: can't be played on).
import {readdirSync, readFileSync} from 'node:fs';
import {createContext, runInContext} from 'node:vm';
import {dirname, join} from 'node:path';
import {fileURLToPath} from 'node:url';

const here = dirname(fileURLToPath(import.meta.url)), MINUTES = 6, FRAME = 1000 / 60;
// Random taps get nowhere in these two: when would a player tap?
const SKILL = {'bat.html': 'y > walls.find(w => w.x > 60).top + GAP * .62 && vy > 0', 'stack.html': 'Math.abs(slab.x - tower[tower.length - 1].x) < 9'};
let bad = 0;
for (const file of readdirSync(here).filter(f => f.endsWith('.html'))) {
    const on = {}, store = new Map();
    let next, now = 0;
    const finite = (name, args) => { for (const a of args) if (typeof a === 'number' && !Number.isFinite(a)) throw new Error(`${name}(${args})`); };
    const g = new Proxy({}, {get: (t, k) => k in t ? t[k] : (...a) => { finite(String(k), a); return k === 'createLinearGradient' ? {addColorStop() {}} : k === 'measureText' ? {width: String(a[0]).length * 7} : undefined; }, set: (t, k, v) => { t[k] = v; return true; }});
    const listen = (type, f) => (on[type] ??= []).push(f);
    const world = createContext({document: {createElement: () => ({getContext: () => g, addEventListener: listen}), body: {append() {}}, hidden: false}, localStorage: {getItem: k => store.get(k) ?? null, setItem: (k, v) => store.set(k, String(v))},
        addEventListener: listen, requestAnimationFrame: f => { next = f; }, performance: {now: () => now}, innerWidth: 384, innerHeight: 720, devicePixelRatio: 1});
    const fire = (type, e) => on[type]?.forEach(f => f({preventDefault() {}, ...e})), see = code => runInContext(code, world);
    const spot = () => ({clientX: Math.random() * 384, clientY: 60 + Math.random() * 650});
    try {
        runInContext(readFileSync(join(here, file), 'utf8').split('<script>')[1].split('</script>')[0], world);
        let games = 0, top = 0, last = 'ready';
        for (; now < MINUTES * 60000; now += FRAME) {
            next(now);
            if (SKILL[file] && see('state') === 'play' ? see(SKILL[file]) && Math.random() < .9 : Math.random() < .12) { const a = spot(); fire('pointerdown', a); fire('pointermove', Math.random() < .5 ? spot() : a); fire('pointerup', a); }
            if (!SKILL[file] && Math.random() < .05) fire('keydown', {key: ['ArrowLeft', 'ArrowRight', 'ArrowUp', 'ArrowDown', 'Enter'][Math.floor(Math.random() * 5)]});
            if (Math.random() < .0005) { see('phonePause()'); }
            const state = see('state');
            if (state === 'over' && last !== 'over') games++;
            last = state;
            top = Math.max(top, see('score'));
        }
        if (!games) throw new Error('never ended');
        next(now); // saves what the last tap brought
        if (top < 1 || Number(store.values().next().value) !== top) throw new Error(`best score not kept: ${top}`);
        console.log(file.padEnd(14), 'ok', `${games} games, best ${top}`);
    } catch (e) { bad++; console.log(file.padEnd(14), 'FAILED', e.stack.split('\n').slice(0, 4).join(' | ')); }
}
process.exit(bad ? 1 : 0);

// Moving between pages, and what every button does.
let busy = false, tw;
function frame() {
  const now = k => S.pg === k ? ' aria-current="page"' : '', hot = k => k === 'update' && S.updates ? `<span class="tag hot" aria-label="${many(S.updates, 'update')}">${S.updates}</span>` : '', all = NAV.map(([k, n]) => `<button data-a="go" data-v="${k}"${now(k)}>${ic(k)}${n}${hot(k)}</button>`).join('');
  $('side').innerHTML = `<b class="name"><svg class="logo" viewBox="0 0 28 28" aria-hidden="true"><rect width="28" height="28" rx="8" fill="#00735f"/><path fill="#fff" d="M7 5h7a2 2 0 012 2v8a2 2 0 01-2 2H7a2 2 0 01-2-2V7a2 2 0 012-2zM6.500 19H14.500a2 2 0 010 4H6.500a2 2 0 010-4z"/><path fill="#5fe0bf" d="M20 5h1a2 2 0 012 2v2a2 2 0 01-2 2h-1a2 2 0 01-2-2V7a2 2 0 012-2zM20 13h1a2 2 0 012 2v6a2 2 0 01-2 2h-1a2 2 0 01-2-2v-6a2 2 0 012-2z"/></svg>Footprint</b>${all}`; $('tabs').innerHTML = all; if ($('t-update')) $('t-update').textContent = upText();
}
const parts = () => Object.fromEntries([...document.querySelectorAll('#drv i')].map(i => [i.dataset.k, i.style.flexGrow]));
/// Lets the drive ease from how it was to how it is now.
function flow(old) { const l = [...document.querySelectorAll('#drv i')]; if (!Object.keys(old).length || !l.length) return; const to = l.map(i => i.style.flexGrow); l.forEach(i => i.style.flexGrow = old[i.dataset.k] ?? 0); $('drv').offsetWidth; l.forEach((i, n) => i.style.flexGrow = to[n]); }
const seen = new IntersectionObserver(l => document.querySelector('.dock')?.classList.toggle('on', !l[0].isIntersecting));
function draw(top) {
  const old = parts(), id = document.activeElement?.id, docked = document.querySelector('.dock.on');
  frame(); $('m').innerHTML = V[S.pg].draw(); if (top) { scrollTo(0, 0); $('m').scrollTop = 0; }
  flow(old); if (docked) document.querySelector('.dock')?.classList.add('on'); seen.disconnect(); const a = document.querySelector('.acts'); if (a) seen.observe(a);
  if (id && document.activeElement?.id !== id) $(id)?.focus({ preventScroll: true }); V[S.pg].after?.();
}
let asked = 0;
async function load(top) { const mine = ++asked; draw(top); try { const d = await V[S.pg].load(); if (mine === asked) { S.data = d; draw(); } } catch (e) { if (mine === asked) fail(e); } }
function go(pg) { if (busy) return toast('Let it finish first.'); clearTimeout(tick); $('toast').classList.remove('on'); Object.assign(S, { pg, data: null, f: '', view: 'clean', result: null, open: {} }); return load(true); }
const count = async () => { const d = await call('updates'); S.updates = d.apps.length + d.parts.filter(p => p.update && !p.hidden).length; frame(); };
const tickAll = f => { S.result = null; for (const x of S.data.items) x.on = (x.bytes || x.count) ? f(x) : false; draw(); };
const lines = l => `<ul>${l.map(([a, b, c]) => `<li><span><b class="wrap">${esc(a)}</b>${b ? `<br><span class="mut wrap">${esc(b)}</span>` : ''}</span>${c ? `<b>${c}</b>` : ''}</li>`).join('')}</ul>`;
/// Runs something long in the hero. While it runs, the rest of the page waits.
async function run(state, m, a) { S.result = null; S.run = state; busy = true; draw(true); try { S.result = await call(m, a); } finally { S.run = null; busy = false; await load(); } }
on.progress = d => {
  const r = S.run; if (!r) return;
  if (r.bytes) { const to = r.bytes.slice(d.done).reduce((a, x) => a + x, 0), from = r.left, t0 = performance.now(); r.left = to; if ($('pn') && d.name) $('pn').textContent = d.name;
    cancelAnimationFrame(tw); const step = t => { const k = Math.min(1, (t - t0) / 400); if ($('num')) $('num').textContent = size(Math.round(from + (to - from) * k)); if (k < 1 && S.run) tw = requestAnimationFrame(step); }; tw = requestAnimationFrame(step);
    const s = document.querySelector('#drv .k-sel'), f = document.querySelector('#drv .k-free'); if (s && f) { r.grow ??= [+s.style.flexGrow, +f.style.flexGrow]; const q = r.all ? to / r.all : 0; s.style.flexGrow = r.grow[0] * q; f.style.flexGrow = r.grow[1] + r.grow[0] * (1 - q); s.classList.add('tight'); }
  } else if (d.name) { Object.assign(r, { name: d.name, done: d.done }); draw(); }
};

/// The drive's parts are known now. What is selected stays selected.
on.measured = async () => {
  if (busy || !S.data || S.result || !(S.pg === 'cleanup' && S.view === 'clean' || S.pg === 'computer' || S.pg === 'apps')) return;
  const pg = S.pg, had = S.data, d = await V[pg].load(); if (S.data !== had || busy) return;
  if (pg === 'cleanup') for (const x of d.items) x.on = !!(x.bytes || x.count) && had.items.find(y => y.id === x.id).on;
  S.data = d; draw();
};
on.updates = async () => { await count(); if (S.pg === 'update' && S.data && !busy) await load(); };

const A = {
  minimize: () => call('minimize'), close_window: () => call('close'),
  go, all: () => tickAll(() => true), none: () => tickAll(x => x.safe), open(v) { S.open[v] = !S.open[v]; draw(); },
  async clean() {
    const l = S.data.items.filter(x => x.on), cost = l.filter(x => !x.safe), b = sum(l), safe = l.length - cost.length;
    // Safe things go in one press. Anything with a cost is named first.
    if (cost.length && !await sure(b ? `Clean ${size(b)}?` : 'Clean these?', `<p>These can’t be brought back:</p>${lines(cost.map(x => [x.name, x.lose, x.bytes ? size(x.bytes) : '']))}${safe ? `<p class="mut">And ${many(safe, 'safe thing')}.</p>` : ''}`, 'Delete for good', 'del')) return;
    await run({ bytes: l.map(x => x.bytes), left: b, all: b }, 'clean', { ids: l.map(x => x.id) });
  },
  close() { S.result = null; draw(); }, yes: () => { $('d').close(); sure.done(true); }, no: () => { $('d').close(); sure.done(false); },
  view: v => { if (busy) return; Object.assign(S, { view: v, data: null, result: null }); return load(); },
  copies() { const seen = {}; for (const x of [...S.data.files].sort((a, b) => new Date(a.at) - new Date(b.at))) { x.on = !!seen[x.group]; seen[x.group] = true; } draw(); }, nocopies() { for (const x of S.data.files) x.on = false; draw(); },
  where: v => call('showFile', { id: v }),
  async delbig() {
    const l = S.data.files.filter(x => x.on), gone = l.filter(x => !x.fits), keep = l.filter(x => x.fits), names = a => lines(a.map(x => [x.name, x.folder, size(x.bytes)]));
    if (!await sure(`Delete ${many(l.length, 'file')}?`, (gone.length ? `<h3>Gone for good</h3><p class="mut">Too big for the Recycle Bin, so ${gone.length > 1 ? 'these' : 'this one'} can’t be brought back.</p>${names(gone)}` : '') + (keep.length ? `<h3>Goes to the Recycle Bin</h3><p class="mut">You can bring ${keep.length > 1 ? 'these' : 'it'} back until you empty the bin.</p>${names(keep)}` : ''), gone.length ? 'Delete' : 'Move to Recycle Bin', 'del')) return;
    await call('deleteFiles', { ids: l.map(x => x.id), gone: gone.map(x => x.id) }); toast(`<b>${many(l.length, 'file')} deleted</b>${keep.length ? '<br>Empty the Recycle Bin under Clean to free the space.' : ''}`); return load();
  },
  upall: () => update(S.data.apps), upone: v => update(S.data.apps.filter(x => x.id === v)),
  by: v => { S.by = v; draw(); },
  async un(v) { const x = S.data.apps.find(q => q.id === v); if (!await sure(`Uninstall ${esc(x.name)}?`, `<p>Its own uninstaller opens and does the rest. This frees about ${size(x.bytes)}.</p>`, 'Open its uninstaller')) return; const gone = await call('uninstall', { id: v }); toast(gone ? `<b>${esc(x.name)} is uninstalled</b>` : `<b>${esc(x.name)} is still here</b><br>Its uninstaller was closed, or isn’t finished yet.`); await load(); return count(); },
  async check() { S.result = null; toast('Looking for updates…', 60000); await call('updateCheck'); await load(); await count(); toast(S.updates ? `<b>${many(S.updates, 'update')}</b>` : '<b>Everything is up to date</b>'); },
  async hide(v) { await call('driverHide', { id: v, on: true }); await load(); return count(); }, async unhide(v) { await call('driverHide', { id: v, on: false }); await load(); return count(); },
  wu: () => call('openWindowsUpdate'), maker: v => call('openMaker', { maker: v }),
};
async function update(l) {
  if (!await sure(l.length > 1 ? `Update ${l.length} apps?` : `Update ${esc(l[0].name)}?`, '<p>Save your work first. An update may close the app.</p>', 'Update')) return;
  await run({ name: l[0].name, done: 0, all: l.length }, 'appUpdate', { ids: l.map(x => x.id) }); return count();
}
document.addEventListener('click', async e => { const b = e.target.closest('[data-a]'); if (!b) return; try { await A[b.dataset.a](b.dataset.v); } catch (x) { fail(x); } });
document.addEventListener('change', async e => {
  const t = e.target, s = t.dataset, d = S.data; // the page may change before the answer comes
  try {
    if (s.c) { S.result = null; S.data.items[s.c].on = t.checked; draw(); } else if (s.b) { S.data.files[s.b].on = t.checked; draw(); }
    else if (s.auto) { await call('autoClean', { when: s.auto, on: t.checked }); d.auto[s.auto] = t.checked; }
    else if (s.s) { await call('startupTurn', { id: d[s.s].id, on: t.checked }); d[s.s].on = t.checked; if (S.data === d) draw(); } else if (t.id === 'weekly') { await call('weekly', { on: t.checked }); d.weekly = t.checked; }
  } catch (x) { fail(x); load(); }
});
document.addEventListener('input', e => { if (e.target.id === 'f') { S.f = e.target.value; $('al').innerHTML = appList(); } });
$('d').addEventListener('cancel', () => sure.done?.(false));
load(); count().catch(fail);

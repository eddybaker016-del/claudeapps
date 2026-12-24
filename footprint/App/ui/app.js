// Moving between pages, and what every button does.
function frame() {
  const cur = S.pg === 'program' ? 'programs' : S.pg, bad = k => k === 'alerts' && D.alerts.length ? `<span class="tag hot">${D.alerts.length}</span>` : '', now = b => b ? ' aria-current="page"' : '';
  $('side').innerHTML = `<b class="name">Footprint</b>${NAV.map(([t, l]) => (t ? `<h2>${t}</h2>` : '') + l.map(([k, n]) => `<button data-a="go" data-v="${k}"${now(cur === k)}>${ic(k)}${n}${bad(k)}</button>`).join('')).join('')}<p class="${D.problem ? 'off' : 'ok'}">${D.problem ? (D.problem === 'Starting' ? 'Starting…' : 'Not watching') : 'Watching'}</p>`;
  $('tabs').innerHTML = [['programs', 'Programs'], ['cleanup', 'Clean'], ['home', 'This PC'], ['more', 'More']].map(([k, n]) => `<button data-a="go" data-v="${k}"${now((['home', 'programs', 'cleanup'].includes(cur) ? cur : 'more') === k)}>${ic(k)}${n}</button>`).join('');
}
function draw(top) { frame(); $('m').innerHTML = V[S.pg].draw(); if (top) scrollTo(0, 0); V[S.pg].after?.(); }
async function load(top) {
  const mine = ++asked; draw(top);
  if (!V[S.pg].load) return;
  try { const d = await V[S.pg].load(); if (mine === asked) { S.data = d; draw(); } } catch (e) { if (mine === asked) fail(e); }
}
/// News from the app must not wipe what someone is typing or ticking.
async function refresh() { D = await call('state'); if (S.pg === 'cleanup' || ['f', 'q', 'w'].includes(document.activeElement?.id)) frame(); else { const y = scrollY; await load(); scrollTo(0, y); } }
/// Going back from a program keeps the search you came from.
function go(pg, id) { if (pg !== 'program' && S.pg !== 'program') S.q = ''; Object.assign(S, { big: false, part: 'files', dir: null, pg, id: id == null ? null : +id, kind: 'all', from: 'all', f: '', max: 200, data: null }); return load(true); }
let soon; on.notice = d => { if (/^(Installed|Updated|Install started|Gone|Windows dropped|.*could not be recorded)/.test(d.text)) toast(`<b>${esc(d.text)}</b>`, 8000); clearTimeout(soon); soon = setTimeout(() => refresh().catch(fail), 1200); };
on.watching = d => { D.problem = d.problem; if (S.pg === 'home' || (S.pg === 'programs' && document.activeElement?.id !== 'q')) draw(); else frame(); };

const A = {
  ...removalActions, ...windowsActions,
  go: v => go(v), open: v => go('program', v), max: () => { S.max += 1000; $('items').innerHTML = itemList(); }, x: () => { closeRemoval(); return refresh(); },
  big: () => { S.big = true; draw(); },
  from: v => { S.from = S.from === v ? 'all' : v; S.max = 200; draw(); }, show: v => call('show', { path: v }),
  async forget(v) { if (!await sure('Take it off the list?', 'Nothing on your PC changes. Footprint only forgets this record.', 'Take it off')) return; await call('forget', { id: +v }); D = await call('state'); return go('programs'); },
  async delBackup(v) { if (!await sure('Delete this copy?', 'You won’t be able to put these things back.')) return; await call('deleteBackup', { folder: v }); return load(); },
  async clean() {
    const l = S.data.filter(c => c.on);
    for (const c of l.filter(c => c.ask)) if (!await sure(`Empty the ${esc(c.name)}?`, `${size(c.bytes) || 'Everything'} in it is gone for good.`, 'Empty it')) return;
    toast('Cleaning…', 600000); const r = await call('clean', { ids: l.map(c => c.id) });
    toast(`<b>${r.freed ? 'Freed ' + size(r.freed) : 'Done'}</b>${r.problems.map(p => '<br>' + esc(p)).join('')}`, 9000); D = await call('state'); return load(true);
  },
  re: v => call('reinstall', { file: v }),
  async delInst(v) { if (!await sure('Delete this installer?', `${esc(v)} is deleted from this PC.`)) return; await call('deleteInstaller', { file: v }); return load(); },
  async pickInst() { await call('pickInstallers'); return load(); },
  async drive() {
    if (!await call('pickDrive', { find: true })) { if (!await sure('Choose your Google Drive folder', 'Footprint could not find it by itself. If you don’t have the Google Drive app yet, install it from google.com/drive first.', 'Choose folder')) return; if (!await call('pickDrive', { find: false })) return; }
    toast('<b>Copying to Google Drive</b>'); return load();
  },
  async driveOff() { await call('driveOff'); return load(); },
  async fix(v) { await call('alertFix', { id: +v }); toast('<b>Done</b><br>You can change it back in Startup or in Windows.'); return refresh(); },
  async ok(v) { await call('alertSeen', { id: +v }); return refresh(); },
  yes: () => { $('d').close(); sure.done(true); }, no: () => { $('d').close(); sure.done(false); },
};

document.addEventListener('click', async e => { const b = e.target.closest('[data-a]'); if (!b) return; try { await A[b.dataset.a](b.dataset.v); } catch (x) { fail(x); } });
document.addEventListener('change', async e => {
  const t = e.target, s = t.dataset;
  try {
    if (s.c) { S.data[s.c].on = t.checked; draw(); $('c' + s.c).focus(); }
    else if (s.g) { for (const x of inGroup(s.g)) x.on = t.checked; removal(); $(t.id).focus(); }
    else if (s.l) { R.plan[s.l].on = t.checked; const y = t.closest('.list').scrollTop; removal(); const n = $(t.id); n.closest('.list').scrollTop = y; n.focus(); }
    else if (s.s) await call('startupTurn', { id: S.data[s.s].id, on: t.checked });
    else if (t.id === 'keep') await call('keep', { on: t.checked });
    else if (t.id === 'sort') { S.sort = t.value; draw(); }
    else if (t.id === 'kind') { S.kind = t.value; S.max = 200; $('items').innerHTML = itemList(); }
    else if (t.id === 'cmp') { S.cmp = +t.value; S.data = null; await load(); }
  } catch (x) { fail(x); load(); }
});
let typing; document.addEventListener('input', e => { if (e.target.id === 'q') { S.q = e.target.value; clearTimeout(typing); typing = setTimeout(() => find().catch(fail), 200); } if (e.target.id === 'w') { S.f = e.target.value; S.max = 200; $('wl').innerHTML = winList(); } if (e.target.id === 'f') { S.f = e.target.value; S.max = 200; $('items').innerHTML = itemList(); } });
// Escape must not leave a half-done removal without a window.
$('d').addEventListener('cancel', e => { if (R && ['run', 'wipe'].includes(R.step)) return e.preventDefault(); if (R) R = null; else sure.done?.(false); });

draw(); refresh().catch(fail);

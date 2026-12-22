// The app's pages. Data comes from Api.cs through call(); everything from the PC is escaped before it is shown.
window.addEventListener('error', e => window.lastError = e.message);
window.addEventListener('unhandledrejection', e => window.lastError = String(e.reason?.message || e.reason));
const $ = i => document.getElementById(i), esc = s => String(s ?? '').replace(/[&<>"']/g, c => '&#' + c.charCodeAt() + ';');

// ---- talking to the app
const host = window.chrome?.webview ?? window.testHost, waiting = new Map(); let nextId = 1;
const call = (m, a = {}) => new Promise((ok, no) => { waiting.set(nextId, { ok, no }); host.postMessage({ id: nextId++, m, a }); });
host.addEventListener('message', e => {
  const d = e.data;
  if (d.ev === 'notice') return notice(d.text);
  const w = waiting.get(d.id); waiting.delete(d.id);
  if (w) d.error ? w.no(new Error(d.error)) : w.ok(d.r);
});

const IC = { home: 'M3 11l9-8 9 8M5 10v10h14V10', programs: 'M4 4h7v7H4zM13 4h7v7h-7zM4 13h7v7H4zM13 13h7v7h-7z', search: 'M11 4a7 7 0 100 14 7 7 0 000-14zM16 16l5 5', cleanup: 'M5 7h14M9 7V4h6v3M7 7l1 13h8l1-13', more: 'M4 7h16M4 12h16M4 17h16', installers: 'M12 3v11M8 10l4 4 4-4M4 17v4h16v-4', startup: 'M12 3v9M7 6a8 8 0 1010 0', downloads: 'M12 4v12M7 11l5 5 5-5M5 20h14', space: 'M3 5h18v14H3zM12 5v14M12 12h9', compare: 'M4 6h9M4 12h9M4 18h9M17 8l3-3 0 14', alerts: 'M12 4l9 16H3zM12 10v5M12 17.5v.01', unused: 'M12 4a8 8 0 100 16 8 8 0 000-16zM12 8v4l3 2', internet: 'M12 3a9 9 0 100 18 9 9 0 000-18zM3 12h18M12 3c5 6 5 12 0 18M12 3c-5 6-5 12 0 18', backups: 'M4 4h16v5H4zM6 9v11h12V9M10 13h4' };
const ic = n => `<svg class="i" viewBox="0 0 24 24" aria-hidden="true"><path d="${IC[n]}"/></svg>`;
const PG = [['home', 'Home'], ['programs', 'Programs'], ['search', 'Find a file'], ['cleanup', 'Cleanup'], ['installers', 'Saved installers'], ['startup', 'Startup'], ['downloads', 'Downloads'], ['space', 'Disk space'], ['compare', 'Before and after'], ['alerts', 'Alerts'], ['unused', 'Not used lately'], ['internet', 'Internet use'], ['backups', 'Undo a removal']];
const K = { File: 'Files', Dll: 'DLLs', Registry: 'Registry', Service: 'Services', Startup: 'Startup', Task: 'Scheduled tasks' };
const COLORS = ['#24507a', '#8a5a12', '#b5432a', '#2f6f4f', '#4a4fa8', '#a85200', '#6d3a5d', '#3d4a4d', '#0b6573', '#7a2f4a'];

let D = { programs: [], alerts: [], history: [] };           // what the app last told us
let S = { pg: 'home', id: null, k: 'all', q: '', f: '', sort: 'size', max: 200, cmp: null, data: null }, dlg = null, tm, asked = 0;

const size = b => b >= 1 << 30 ? (b / (1 << 30)).toFixed(1) + ' GB' : b >= 1 << 20 ? Math.round(b / (1 << 20)) + ' MB' : b >= 1024 ? Math.round(b / 1024) + ' KB' : b > 0 ? b + ' bytes' : '';
const num = n => n.toLocaleString('en-US'), many = (n, w) => `${num(n)} ${w}${n === 1 ? '' : 's'}`;
const day = t => new Date(t).toLocaleDateString(undefined, { month: 'short', day: 'numeric' }), when = t => new Date(t).toLocaleString(undefined, { month: 'short', day: 'numeric', hour: 'numeric', minute: '2-digit' });
const kids = id => D.programs.filter(p => p.parentId === id), tops = () => D.programs.filter(p => p.parentId == null), get = id => D.programs.find(p => p.id === +id);
const tot = (p, f = 'bytes') => p[f] + kids(p.id).reduce((a, c) => a + tot(c, f), 0);
const color = p => COLORS[[...p.name].reduce((a, c) => a + c.charCodeAt(), 0) % COLORS.length];
const logo = p => `<span class="logo" style="background:${color(p)}" aria-hidden="true">${esc(p.name[0]?.toUpperCase())}</span>`;
const B = (a, t, c = '', v = '') => `<button class="btn ${c}" data-a="${a}" data-v="${esc(v)}">${t}</button>`;
const head = (t, s = '') => `<h1>${t}</h1>${s ? `<p class="mut">${s}</p>` : ''}`, box = (t, s) => `<div class="note"><h3>${t}</h3><p>${s}</p></div>`;
const byTag = b => b === 'You' ? '<span class="tag u">Added by you</span>' : '';

function treemap(list) {
  const t = list.map(p => ({ p, v: Math.max(tot(p), 1) ** .6 })).sort((a, b) => b.v - a.v).slice(0, 24); let h = '';
  const sum = a => a.reduce((s, x) => s + x.v, 0);
  const go = (a, x, y, w, hh) => {
    if (a.length === 1) { const p = a[0].p; h += `<button data-a="open" data-v="${p.id}" aria-label="${esc(p.name)}, ${size(tot(p))}" title="${esc(p.name)}, ${size(tot(p))}" style="left:${x}%;top:${y}%;width:${w}%;height:${hh}%;background:${color(p)}">${w * hh > 380 && w > 12 ? `<b>${esc(p.name)}</b><span>${size(tot(p))}</span>` : ''}</button>`; return; }
    const s = sum(a); let i = 0, c = 0; while (i < a.length - 1 && (i === 0 || c + a[i].v / 2 < s / 2)) c += a[i++].v; const r = c / s;
    if (w * 1.1 >= hh) { go(a.slice(0, i), x, y, w * r, hh); go(a.slice(i), x + w * r, y, w * (1 - r), hh); } else { go(a.slice(0, i), x, y, w, hh * r); go(a.slice(i), x, y + hh * r, w, hh * (1 - r)); }
  };
  if (t.length) go(t, 0, 0, 100, 100); return `<div class="map">${h}</div>`;
}
const row = (p, sub) => `<li><button class="row" data-a="open" data-v="${p.id}">${logo(p)}<span><h3>${esc(p.name)}</h3><span class="sm mut">${sub ?? `${many(tot(p, 'count'), 'thing')} added, installed ${day(p.at)}`}</span></span><span class="r">${size(tot(p))}</span></button></li>`;
const item = x => `<li class="row"><span><button class="link path" data-a="show" data-v="${esc(x.path)}" title="Show in File Explorer">${esc(x.path)}</button><br><span class="sm mut">${K[x.kind]}, ${when(x.at)}, by ${esc(x.by)}</span> ${byTag(x.by)}${x.keep ? `<span class="tag p">${esc(x.keep)}</span>` : ''}</span></li>`;
const nested = p => kids(p.id).map(c => `<li><div class="row"><span><h3>${esc(c.name)}</h3><span class="sm mut">${c.kind}, ${size(tot(c)) || 'empty'}</span><br>${byTag(c.addedBy) || `<span class="tag">Added by ${esc(c.addedBy)}</span>`}</span>${B('open', 'Details', 'alt', c.id)}${B('un', 'Remove', 'alt', c.id)}</div>${kids(c.id).length ? `<ul class="list kid">${nested(c)}</ul>` : ''}</li>`).join('');
const empty = () => box('No programs recorded yet', 'Install something and it shows up here by itself. Programs that were on this PC before Footprint are not listed, because nobody saw what they added.');

// ---- pages. A page with load() asks the app for its data first; the answer lands in S.data.
const V = {
  home: { draw() {
    const t = tops(), n = D.programs.reduce((a, p) => a + p.count, 0);
    return head('Your PC, by program', `Watching for installs in the background. ${t.length ? `${many(t.length, 'program')} added ${num(n)} files, keys and services.` : ''}`)
      + (t.length ? treemap(t) + '<p class="sm mut">Bigger block, more disk space. Click one to see everything it added.</p>' : empty())
      + (D.alerts.length ? `<div class="note h"><h3>${many(D.alerts.length, 'alert')} to look at</h3><p>${alertText(D.alerts[0])}.</p><p>${B('go', 'See alerts', '', 'alerts')}</p></div>` : '')
      + `<h2>What changed lately</h2>${D.history.length ? `<ul class="list">${D.history.map(h => `<li class="row"><span><h3>${esc(h.program)}</h3><span class="sm mut">${esc(h.what)}</span></span><span class="r sm mut">${when(h.at)}</span></li>`).join('')}</ul>` : '<p class="mut">Nothing yet.</p>'}`;
  } },
  programs: { draw() {
    const s = [...tops()].sort(S.sort === 'size' ? (a, b) => tot(b) - tot(a) : S.sort === 'new' ? (a, b) => b.at.localeCompare(a.at) : (a, b) => a.name.localeCompare(b.name));
    return head('Programs', 'Click a program to see every file, DLL and registry key it added.') + (s.length ? `<div class="bar"><label for="sort">Sort by</label><select id="sort">${[['size', 'Size'], ['name', 'Name'], ['new', 'Newest']].map(([v, n]) => `<option value="${v}"${S.sort === v ? ' selected' : ''}>${n}</option>`).join('')}</select></div><ul class="list">${s.map(p => row(p)).join('')}</ul>` : empty());
  } },
  program: { load: () => call('items', { id: +S.id }), draw() {
    const p = get(S.id); if (!p) return V.programs.draw();
    const l = S.data ?? [], ks = Object.keys(K).filter(k => l.some(x => x.kind === k)), up = p.parentId != null ? get(p.parentId) : null;
    const used = p.used ? `Last opened ${when(p.used)}.` : 'Not opened since it was installed.';
    return `${up ? B('open', 'Back to ' + esc(up.name), 'alt', up.id) : B('go', 'Back to programs', 'alt', 'programs')}<div class="bar">${logo(p)}<h1 style="margin:0">${esc(p.name)}</h1></div>
<p class="mut">${p.kind === 'Program' ? `Installed ${when(p.at)}. ${used}` : `${p.kind} added ${when(p.at)} by ${esc(p.addedBy)}.`}</p>${p.complete ? '' : '<div class="note h"><p>This list may have gaps, because Footprint was not watching the whole time.</p></div>'}
<div class="fig"><div><b>${size(tot(p)) || '0'}</b>disk space</div><div><b>${num(tot(p, 'count'))}</b>things added</div><div><b>${num(tot(p, 'dlls'))}</b>DLLs</div></div>${B('un', p.kind === 'Program' ? 'Uninstall completely' : 'Remove', 'del', p.id)}
${kids(p.id).length ? `<h2>Inside ${esc(p.name)}</h2><ul class="list">${nested(p)}</ul>` : ''}
<h2>Everything it added</h2><div class="chips"><button data-a="k" data-v="all" aria-pressed="${S.k === 'all'}">All ${num(l.length)}</button>${ks.map(k => `<button data-a="k" data-v="${k}" aria-pressed="${S.k === k}">${K[k]} ${num(l.filter(x => x.kind === k).length)}</button>`).join('')}</div>
<label for="f" class="sm">Filter this list</label><input id="f" type="text" value="${esc(S.f)}" autocomplete="off"><div id="items" style="margin-top:12px">${itemList()}</div>`;
  } },
  search: { draw: () => head('Find a file', 'Type any file, DLL or folder name to see which program made it.') + `<label for="q" class="sm">File, DLL, registry key or folder</label><input id="q" type="search" value="${esc(S.q)}" placeholder="ffmpeg.dll" autocomplete="off"><div id="res" style="margin-top:14px"></div>`, after: find },
  cleanup: { load: () => call('cleanScan'), draw() {
    const l = S.data; if (!l) return head('Cleanup') + '<p>Adding up sizes…</p>';
    return head('Cleanup', 'Tick what you want gone. History and cookies are never ticked for you. Cleaning can’t be undone.') + `<ul class="list">${l.map((c, i) => `<li><label class="row"><input class="ck" type="checkbox" id="c${i}" data-c="${i}"${c.on ? ' checked' : ''}><span><h3>${esc(c.name)}</h3><span class="sm mut">${esc(c.note)}</span></span><span class="r">${size(c.bytes)}</span></label></li>`).join('')}</ul><div class="bar"><button class="btn del" data-a="clean"${l.some(c => c.on) ? '' : ' disabled'}>Clean ${size(l.filter(c => c.on).reduce((a, c) => a + c.bytes, 0)) || 'selected'}</button></div>`;
  } },
  installers: { load: () => call('installers'), draw() {
    const d = S.data; if (!d) return head('Saved installers');
    return head('Saved installers', 'Each setup file is copied here when you run it, so you can reinstall later without searching for it.') + `<div class="note"><div class="row" style="padding:0"><span><h3>Keep every installer</h3><span class="path">${esc(d.folder)}</span></span><input class="sw" type="checkbox" id="keep" aria-label="Keep every installer"${d.keep ? ' checked' : ''}></div><div class="bar">${B('pickInst', 'Change folder', 'alt')}</div></div>
<div class="note"><h3>${d.drive ? 'Backed up to Google Drive' : 'Back up to Google Drive'}</h3><p>${d.drive ? `Copies go to <span class="path">${esc(d.drive)}</span>. New installers are added by themselves.` : 'Keep a copy online, so your installers survive the next time you refresh Windows. This uses the free Google Drive app for Windows, where you are signed in already.'}</p><div class="bar">${d.drive ? B('driveOff', 'Stop backing up', 'alt') : B('drive', 'Use Google Drive')}</div></div>
<h2>${many(d.files.length, 'installer')}${d.files.length ? ', ' + size(d.files.reduce((a, x) => a + x.bytes, 0)) : ''}</h2><ul class="list">${d.files.map(x => `<li class="row"><span><h3>${esc(x.program ?? x.file)}</h3><span class="path">${esc(x.file)}</span><br><span class="sm mut">${size(x.bytes)}, saved ${day(x.at)}${x.backedUp ? ', in Google Drive' : ''}</span></span>${B('re', x.program ? 'Run again' : 'Install', x.program ? 'alt' : '', x.file)}${B('delInst', 'Delete', 'alt', x.file)}</li>`).join('')}</ul>`;
  } },
  startup: { load: () => call('startup'), draw: () => head('Startup', 'These programs open by themselves when Windows starts. Turn off what you don’t need.') + `<ul class="list">${(S.data ?? []).map((s, i) => `<li><label class="row"><span><h3>${esc(s.name)}</h3><span class="path mut">${esc(s.command)}</span></span><input class="sw" type="checkbox" id="s${i}" data-s="${i}"${s.on ? ' checked' : ''}></label></li>`).join('')}</ul>` + (S.data?.length === 0 ? box('Nothing starts with Windows', 'Programs that add themselves will show up here.') : '') },
  downloads: { load: () => call('downloads'), draw: () => head('Downloads', 'Files from your Downloads folder and the website each one came from. Files you delete stay in this list.') + `<ul class="list">${(S.data ?? []).map(x => `<li class="row"><span>${x.there ? `<button class="link path" data-a="show" data-v="${esc(x.path)}">${esc(x.file)}</button>` : `<span class="path">${esc(x.file)}</span>`}<br><span class="sm mut">${x.site ? 'From ' + esc(x.site) : 'Website not recorded'}, ${when(x.at)}${x.there ? '' : ', deleted'}</span></span><span class="r">${size(x.bytes)}</span></li>`).join('')}</ul>` + (S.data?.length === 0 ? box('No downloads yet', 'They show up here as you download them.') : '') },
  space: { draw() { const l = [...D.programs].filter(p => p.bytes).sort((a, b) => b.bytes - a.bytes).slice(0, 25), mx = l[0]?.bytes || 1; return head('Disk space', 'Programs, games, mods and addons by size.') + (l.length ? treemap(tops()) + `<h2>Biggest first</h2><ul class="list">${l.map(p => `<li><button class="row" data-a="open" data-v="${p.id}">${logo(p)}<span><h3>${esc(p.name)}</h3><span class="hb" style="display:block"><i style="width:${Math.max(p.bytes / mx * 100, 1)}%"></i></span></span><span class="r">${size(p.bytes)}</span></button></li>`).join('')}</ul>` : empty()); } },
  compare: { load: async () => { const p = get(S.cmp) ?? [...tops()].sort((a, b) => b.at.localeCompare(a.at))[0]; S.cmp = p?.id; return p ? call('items', { id: p.id }) : []; }, draw() {
    const p = get(S.cmp); if (!p) return head('Before and after') + empty(); const l = S.data ?? [], auto = l.filter(x => ['Service', 'Startup', 'Task'].includes(x.kind)), show = [...auto, ...l.filter(x => !auto.includes(x))].slice(0, 300);
    return head('Before and after', 'What your PC has now that it didn’t have the minute before a program was installed.') + `<div class="bar"><label for="cmp">Install to compare</label><select id="cmp">${[...tops()].sort((a, b) => b.at.localeCompare(a.at)).map(x => `<option value="${x.id}"${x === p ? ' selected' : ''}>${esc(x.name)}, ${day(x.at)}</option>`).join('')}</select></div><div class="fig"><div><b>+${num(l.length)}</b>new things</div><div><b>+${size(p.bytes) || '0'}</b>disk space used</div><div><b>+${auto.length}</b>run by themselves</div></div><ul class="list">${show.map(x => `<li class="row"><b style="color:var(--act)">+</b><span><span class="path">${esc(x.path)}</span></span><span class="r sm">${K[x.kind]}</span></li>`).join('')}</ul>${l.length > 300 ? `<p class="mut">And ${num(l.length - 300)} more. ${B('open', 'See them all', 'alt', p.id)}</p>` : ''}`;
  } },
  alerts: { draw: () => head('Alerts', 'You get one when a program adds something that runs by itself: a startup entry, a service or a scheduled task.') + (D.alerts.length ? D.alerts.map(a => `<div class="note h"><h3>${alertText(a)}</h3><p class="sm">${esc(a.name)}, ${when(a.at)}</p><div class="bar">${B('fix', { Startup: 'Turn it off', Service: 'Only run when needed', Task: 'Turn it off' }[a.kind], '', a.id)}${B('ok', 'It’s fine', 'alt', a.id)}</div></div>`).join('') : box('No alerts', 'Nothing sensitive has changed since you last looked.')) },
  unused: { draw() { const u = tops().filter(p => p.kind === 'Program' && Date.now() - new Date(p.used ?? p.at) > 30 * 864e5); return head('Not used lately', 'Programs you haven’t opened for 30 days or more.') + (u.length ? `<ul class="list">${u.map(p => `<li class="row">${logo(p)}<span><h3>${esc(p.name)}</h3><span class="sm mut">${p.used ? 'Last opened ' + day(p.used) : 'Never opened'}, ${size(tot(p))}</span></span>${B('un', 'Remove', 'alt', p.id)}</li>`).join('')}</ul>` : box('Nothing to show', 'No recorded program has been unused for that long.')); } },
  internet: { load: () => call('traffic'), draw() { const l = S.data ?? [], mx = l[0]?.bytes || 1; return head('Internet use', 'How much each program sent and received this month while Footprint was watching.') + `<ul class="list">${l.map(p => `<li class="row">${logo(p)}<span><h3>${esc(p.name)}</h3><span class="hb" style="display:block"><i style="width:${p.bytes / mx * 100}%"></i></span></span><span class="r">${size(p.bytes)}</span></li>`).join('')}</ul>` + (S.data?.length === 0 ? box('Nothing counted yet', 'Numbers show up after about a minute.') : ''); } },
  backups: { load: () => call('backups'), draw: () => head('Undo a removal', 'Everything you remove is backed up first. Delete a backup when you are sure, to free its space.') + `<ul class="list">${(S.data ?? []).map(b => `<li class="row"><span><h3>${esc(b.name)}</h3><span class="sm mut">${many(b.count, 'thing')}, ${size(b.bytes)}, removed ${when(b.at)}</span></span>${B('undo', 'Put it back', '', b.folder)}${B('delBackup', 'Delete', 'alt', b.folder)}</li>`).join('')}</ul>` + (S.data?.length === 0 ? box('Nothing removed yet', 'Leftovers you delete with Uninstall completely can be put back from here.') : '') },
  more: { draw: () => head('More') + `<ul class="list">${PG.slice(4).map(([k, n]) => `<li><button class="row" data-a="go" data-v="${k}">${ic(k)}<span><h3>${n}</h3></span>${k === 'alerts' && D.alerts.length ? `<span class="r tag h">${D.alerts.length}</span>` : ''}</button></li>`).join('')}</ul>` },
};
const alertText = a => `${esc(a.program)} ${{ Startup: 'now starts with Windows', Service: 'installed a background service', Task: 'added a scheduled task' }[a.kind]}`;
function itemList() {
  const q = S.f.toLowerCase(), l = (S.data ?? []).filter(x => (S.k === 'all' || x.kind === S.k) && x.path.toLowerCase().includes(q));
  return `<ul class="list">${l.slice(0, S.max).map(item).join('')}</ul>${l.length > S.max ? `<p>${B('max', `Show more (${num(l.length - S.max)} left)`, 'alt')}</p>` : ''}`;
}
async function find() {
  const q = S.q.trim(); if (q.length < 2) { $('res').innerHTML = '<p class="mut">Type at least two letters.</p>'; return; }
  const mine = ++asked, l = await call('find', { q }); if (mine !== asked || !$('res')) return;
  $('res').innerHTML = l.length ? `<p class="sm mut">${l.length === 500 ? 'First 500' : num(l.length) + ' found'}</p><ul class="list">${l.map(o => `<li class="row"><span><button class="link path" data-a="show" data-v="${esc(o.item.path)}">${esc(o.item.path)}</button><br><span class="sm">Belongs to <b>${esc(o.program)}</b>, added by ${esc(o.item.by)}, ${when(o.item.at)}</span></span>${B('open', 'Open', 'alt', o.id)}</li>`).join('')}</ul>` : box(`Nothing recorded for “${esc(S.q)}”`, 'It was there before Footprint, belongs to Windows, or was made by a program Footprint has not seen installed.');
}

// ---- drawing
function frame() {
  const cur = S.pg === 'program' ? 'programs' : S.pg, bad = k => k === 'alerts' && D.alerts.length ? `<i>${D.alerts.length}</i>` : '';
  $('side').innerHTML = `<b>${ic('programs')}Footprint</b>` + PG.map(([k, n]) => `<button data-a="go" data-v="${k}"${cur === k ? ' aria-current="page"' : ''}>${ic(k)}${n}${bad(k)}</button>`).join('');
  $('tabs').innerHTML = [['home', 'Home'], ['programs', 'Programs'], ['search', 'Find'], ['cleanup', 'Clean'], ['more', 'More']].map(([k, n]) => `<button data-a="go" data-v="${k}"${(['home', 'programs', 'search', 'cleanup'].includes(cur) ? cur : 'more') === k ? ' aria-current="page"' : ''}>${ic(k)}${n}</button>`).join('');
}
function draw(top) { frame(); $('m').innerHTML = V[S.pg].draw(); if (top) scrollTo(0, 0); V[S.pg].after?.(); }
async function load(top) {
  const mine = ++asked; draw(top);
  if (!V[S.pg].load) return;
  try { const d = await V[S.pg].load(); if (mine === asked) { S.data = d; draw(); } } catch (e) { if (mine === asked) fail(e); }
}
async function refresh() { D = await call('state'); if (!['cleanup', 'search'].includes(S.pg)) await load(); else frame(); }
function go(pg, id) { Object.assign(S, { pg, id: id ?? null, k: 'all', f: '', max: 200, data: null }); return load(true); }
function toast(h, ms = 6000) { clearTimeout(tm); $('toast').innerHTML = h; $('toast').classList.add('on'); tm = setTimeout(() => $('toast').classList.remove('on'), ms); }
function fail(e) { window.lastError = e.message; toast(`<b>That didn’t work</b><br>${esc(e.message)}`, 10000); }
let soon; function notice(t) { if (/^(Installed|Updated|Install started|.*could not)/.test(t)) toast(`<b>${esc(t)}</b>`, 8000); clearTimeout(soon); soon = setTimeout(() => refresh().catch(fail), 1200); }

// ---- complete uninstall
function dl() {
  const d = $('d'), { p, s, plan } = dlg, own = p.kind === 'Program'; let h = '';
  if (s === 'start') h = `<h2 style="margin-top:0">Remove ${esc(p.name)} completely?</h2><p>${own ? `First ${esc(p.name)}’s own uninstaller runs. Then you` : 'You'} see the full list of what would be deleted before anything goes.</p><p>What Footprint deletes is backed up first, so you can put it back.${own ? ' What the program’s own uninstaller deletes is not. To get that back, reinstall it from Saved installers.' : ''}</p><div class="bar">${B('run', 'Continue', 'del')}${B('x', 'Cancel', 'alt')}</div>`;
  if (s === 'run') h = `<h2 style="margin-top:0">${own ? 'Running its own uninstaller' : 'Finding its files'}</h2><p>${own ? 'Follow its window if it asks you something. Footprint then checks what it left behind.' : ''}</p>`;
  if (s === 'review') {
    const on = plan.filter(x => x.on);
    h = `<h2 style="margin-top:0">${plan.length ? own ? 'Its uninstaller left these behind' : 'This will be deleted' : 'Nothing was left behind'}</h2>${plan.length ? `<ul class="list">${plan.slice(0, 400).map((x, i) => `<li><label class="row"><input class="ck" type="checkbox" id="l${i}" data-l="${i}"${x.on ? ' checked' : ''}${x.keep ? ' disabled' : ''}><span><span class="path">${esc(x.path)}</span><br><span class="sm mut">${K[x.kind]}</span> ${x.keep ? `<span class="tag p">Kept: ${esc(x.keep)}</span>` : byTag(x.by)}</span></label></li>`).join('')}</ul>${plan.length > 400 ? `<p class="sm mut">And ${num(plan.length - 400)} more like these.</p>` : ''}` : ''}<div class="bar">${on.length ? B('wipe', `Back up and delete ${num(on.length)}`, 'del') : B('wipe', 'Finish')}${plan.length ? B('x', 'Keep everything', 'alt') : ''}</div>`;
  }
  if (s === 'wipe') h = '<h2 style="margin-top:0">Backing up, then deleting</h2><p>This can take a while for a big program.</p>';
  if (s === 'done') h = `<h2 style="margin-top:0">${esc(p.name)} is gone</h2><p>${dlg.r.count ? `${many(dlg.r.count, 'leftover')} deleted.` : 'Nothing else needed deleting.'}</p>${dlg.r.failed.length ? `<div class="note h"><p>${many(dlg.r.failed.length, 'thing')} could not be deleted, often because it is in use. Restart Windows and try again.</p><p class="path">${dlg.r.failed.slice(0, 5).map(esc).join('<br>')}</p></div>` : ''}<div class="bar">${B('x', 'Done')}${dlg.r.backup ? B('undo', 'Put it back', 'alt', dlg.r.backup) : ''}</div>`;
  d.innerHTML = h; if (!d.open) d.showModal();
}
const close = () => { dlg = null; if ($('d').open) $('d').close(); };

const A = {
  go: v => go(v), open: v => go('program', v), k: v => { S.k = v; S.max = 200; draw(); }, max: () => { S.max += 500; $('items').innerHTML = itemList(); }, x: () => { close(); return refresh(); },
  show: v => /^[A-Z]:\\/i.test(v) ? call('show', { path: v }) : toast('This is not a file, so there is no folder to open.'),
  un: v => { dlg = { p: get(v), s: 'start' }; dl(); },
  async run() {
    const d = dlg; d.s = 'run'; dl();
    if (d.p.kind === 'Program' && !await call('ownUninstall', { id: d.p.id })) { close(); toast('<b>Nothing was deleted</b><br>Its own uninstaller was cancelled or did not finish.', 9000); return; }
    // The tracker may have cleared it already, when its uninstaller left nothing.
    D = await call('state'); if (!get(d.p.id)) { d.r = { count: 0, failed: [] }; d.s = 'done'; dl(); return; }
    d.plan = (await call('plan', { id: d.p.id })).map(x => ({ ...x, on: !x.keep && (x.by !== 'You' || d.p.addedBy === 'You' && d.p.kind !== 'Program') })); d.s = 'review'; dl();
  },
  async wipe() { const d = dlg; d.s = 'wipe'; dl(); d.r = await call('remove', { id: d.p.id, paths: d.plan.filter(x => x.on).map(x => x.path) }); d.s = 'done'; dl(); if (S.pg === 'program') go('programs'); },
  async undo(v) { close(); toast('Putting it back…', 60000); const bad = await call('restore', { folder: v }); toast(bad.length ? `<b>${many(bad.length, 'thing')} could not be put back</b><br>${esc(bad[0])}` : '<b>Everything is back</b>'); return refresh(); },
  async delBackup(v) { if (!await sure('Delete this backup?', 'You won’t be able to put this program’s leftovers back.')) return; await call('deleteBackup', { folder: v }); return load(); },
  async clean() { const ids = S.data.filter(c => c.on).map(c => c.id); toast('Cleaning…', 60000); const r = await call('clean', { ids }); toast(`<b>${r.freed ? 'Freed ' + size(r.freed) : 'Done'}</b>${r.problems.map(p => '<br>' + esc(p)).join('')}`, 9000); D = await call('state'); return load(true); },
  re: v => call('reinstall', { file: v }),
  async delInst(v) { if (!await sure('Delete this installer?', `${esc(v)} will be deleted from this PC.`)) return; await call('deleteInstaller', { file: v }); return load(); },
  async pickInst() { await call('pickInstallers'); return load(); },
  async drive() {
    if (!await call('pickDrive', { find: true })) { if (!await sure('Choose your Google Drive folder', 'Footprint could not find it by itself. If you don’t have the Google Drive app yet, install it from google.com/drive first.', 'Choose folder')) return; if (!await call('pickDrive', { find: false })) return; }
    toast('<b>Backing up to Google Drive</b>'); return load();
  },
  async driveOff() { await call('driveOff'); return load(); },
  async fix(v) { await call('alertFix', { id: +v }); toast('<b>Done</b><br>You can change it back in Startup or in Windows.'); return refresh(); },
  async ok(v) { await call('alertSeen', { id: +v }); return refresh(); },
  yes: () => { const f = sure.done; $('d').close(); f(true); }, no: () => { const f = sure.done; $('d').close(); f(false); },
};
function sure(t, s, yes = 'Delete') { $('d').innerHTML = `<h2 style="margin-top:0">${t}</h2><p>${s}</p><div class="bar">${B('yes', yes, yes === 'Delete' ? 'del' : '')}${B('no', 'Cancel', 'alt')}</div>`; $('d').showModal(); return new Promise(r => sure.done = r); }

document.addEventListener('click', async e => { const b = e.target.closest('[data-a]'); if (!b) return; try { await A[b.dataset.a](b.dataset.v); } catch (x) { close(); fail(x); } });
document.addEventListener('change', async e => {
  const t = e.target, s = t.dataset;
  try {
    if (s.c) { S.data[s.c].on = t.checked; draw(); $('c' + s.c).focus(); }
    else if (s.l) { dlg.plan[s.l].on = t.checked; const y = $('d').querySelector('.list').scrollTop; dl(); $('d').querySelector('.list').scrollTop = y; $('l' + s.l).focus(); }
    else if (s.s) await call('startupTurn', { id: S.data[s.s].id, on: t.checked });
    else if (t.id === 'keep') await call('keep', { on: t.checked });
    else if (t.id === 'sort') { S.sort = t.value; draw(); }
    else if (t.id === 'cmp') { S.cmp = +t.value; S.data = null; await load(); }
  } catch (x) { fail(x); load(); }
});
let typing; document.addEventListener('input', e => { if (e.target.id === 'q') { S.q = e.target.value; clearTimeout(typing); typing = setTimeout(() => find().catch(fail), 200); } if (e.target.id === 'f') { S.f = e.target.value; S.max = 200; $('items').innerHTML = itemList(); } });
// Escape must not leave a half-done removal without a window.
$('d').addEventListener('cancel', e => { if (dlg && ['run', 'wipe'].includes(dlg.s)) e.preventDefault(); else if (sure.done && !dlg) sure.done(false); else dlg = null; });

draw(); refresh().catch(fail);

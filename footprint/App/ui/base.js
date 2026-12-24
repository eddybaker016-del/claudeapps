// Talking to the app, and the small pieces every page is made of.
// Everything that comes from the PC goes through esc() before it is shown.
window.addEventListener('error', e => window.lastError = e.message);
window.addEventListener('unhandledrejection', e => window.lastError = String(e.reason?.message || e.reason));
const $ = i => document.getElementById(i), esc = s => String(s ?? '').replace(/[&<>"']/g, c => '&#' + c.charCodeAt() + ';');

const host = window.chrome?.webview ?? window.testHost, waiting = new Map(), on = {}; let nextId = 1;
const call = (m, a = {}) => new Promise((ok, no) => { waiting.set(nextId, { ok, no }); host.postMessage({ id: nextId++, m, a }); });
host.addEventListener('message', e => {
  const d = e.data;
  if (d.ev) return on[d.ev]?.(d);
  const w = waiting.get(d.id); waiting.delete(d.id);
  if (w) d.error ? w.no(new Error(d.error)) : w.ok(d.r);
});

let D = { programs: [], alerts: [], history: [], problem: null }; // what the app last told us
let S = { pg: 'home', id: null, kind: 'all', from: 'all', q: '', f: '', sort: 'new', max: 200, cmp: null, data: null };

const IC = { home: 'M4 5h9v7H4zM15 5h5v7h-5zM4 14h5v5H4zM11 14h9v5h-9z', programs: 'M5 6h14M5 12h14M5 18h9', search: 'M11 4a7 7 0 100 14 7 7 0 000-14zM16 16l5 5', cleanup: 'M5 7h14M9 7V4h6v3M7 7l1 13h8l1-13', more: 'M5 12h.01M12 12h.01M19 12h.01', installers: 'M12 3v11M8 10l4 4 4-4M4 17v4h16v-4', startup: 'M12 3v9M7 6a8 8 0 1010 0', downloads: 'M12 4v12M7 11l5 5 5-5M5 20h14', space: 'M12 4a8 8 0 108 8h-8z', compare: 'M4 7h10M4 12h10M4 17h10M19 9v6M16 12h6', alerts: 'M12 4l9 16H3zM12 10v5M12 17.5v.01', unused: 'M12 4a8 8 0 100 16 8 8 0 000-16zM12 8v4l3 2', internet: 'M12 3a9 9 0 100 18 9 9 0 000-18zM3 12h18M12 3c5 6 5 12 0 18M12 3c-5 6-5 12 0 18', backups: 'M9 7L4 12l5 5M4 12h10a5 5 0 010 10h-2' };
const ic = n => `<svg class="i" viewBox="0 0 24 24" aria-hidden="true"><path d="${IC[n]}"/></svg>`;
const NAV = [['', [['home', 'This PC'], ['programs', 'Programs'], ['search', 'Find a file'], ['cleanup', 'Cleanup'], ['backups', 'Undo a removal']]],
  ['Watch', [['alerts', 'Alerts'], ['startup', 'Startup'], ['internet', 'Internet use'], ['unused', 'Not used lately']]],
  ['Look back', [['compare', 'Before and after'], ['downloads', 'Downloads'], ['installers', 'Saved installers'], ['space', 'Disk space']]]];
const KIND = { File: 'Files', Dll: 'DLLs', Registry: 'Registry', Service: 'Services', Startup: 'Startup', Task: 'Scheduled tasks' };
// How Footprint knows who a thing belongs to. The same five marks are used on every page.
const FROM = { Setup: ['Its setup made it', 'made by the setup'], Program: ['Made while using it', 'made later'], You: ['Added by you', 'added by you'], Other: ['Added by other programs', 'added by other programs'], Unsure: ['Not sure', 'not sure'] };

const size = b => b >= 1 << 30 ? (b / (1 << 30)).toFixed(1) + ' GB' : b >= 1 << 20 ? Math.round(b / (1 << 20)) + ' MB' : b >= 1024 ? Math.round(b / 1024) + ' KB' : b > 0 ? b + ' bytes' : '';
const num = n => n.toLocaleString('en-US'), many = (n, w) => `${num(n)} ${w}${n === 1 ? '' : 's'}`;
const day = t => new Date(t).toLocaleDateString(undefined, { month: 'short', day: 'numeric' }), when = t => new Date(t).toLocaleString(undefined, { month: 'short', day: 'numeric', hour: 'numeric', minute: '2-digit' });
const kids = id => D.programs.filter(p => p.parentId === id), tops = () => D.programs.filter(p => p.parentId == null), get = id => D.programs.find(p => p.id === +id);
const tot = (p, f = 'bytes') => p[f] + kids(p.id).reduce((a, c) => a + tot(c, f), 0);

const B = (a, t, c = '', v = '') => `<button class="btn ${c}" data-a="${a}" data-v="${esc(v)}">${t}</button>`;
const head = (t, s = '') => `<header><h1>${t}</h1>${s ? `<p>${s}</p>` : ''}</header>`, box = (t, s, c = '') => `<div class="note ${c}"><h3>${t}</h3><p>${s}</p></div>`;
const list = (rows, c = '') => `<ul class="list ${c}">${rows.join('')}</ul>`;
/// The file name is what you look for, so it leads and the folder follows quietly.
const path = p => { const i = p.lastIndexOf('\\'); return `<span class="path"><b>${esc(p.slice(i + 1) || p)}</b>${i > 0 ? `<span>${esc(p.slice(0, i))}</span>` : ''}</span>`; };
const pathLink = p => /^[A-Z]:\\/i.test(p) ? `<button class="link" data-a="show" data-v="${esc(p)}" title="Show in File Explorer">${path(p)}</button>` : path(p);
const mark = o => `<i class="mk ${o}" aria-hidden="true"></i>`;

/// A program's footprint: one band, split by who made its things.
function trace(o, big) {
  const all = Object.keys(FROM).filter(k => o[k]), sum = all.reduce((a, k) => a + o[k], 0); if (!sum) return '';
  const label = all.map(k => `${num(o[k])} ${FROM[k][1]}`).join(', ');
  return `<span class="trace${big ? ' big' : ''}" role="img" aria-label="${label}" title="${label}">${all.map(k => `<i class="${k}" style="flex:${Math.max(o[k] / sum, .02)}"></i>`).join('')}</span>`;
}
const origins = p => { const o = { ...p.origins }; for (const c of kids(p.id)) for (const [k, n] of Object.entries(origins(c))) o[k] = (o[k] || 0) + n; return o; };

/// Blocks by size. A fresh install is a deep print, an old one has nearly filled with snow.
function treemap(items) {
  const t = items.map(p => ({ p, v: Math.max(tot(p), 1) ** .6 })).sort((a, b) => b.v - a.v).slice(0, 24); let h = '';
  const sum = a => a.reduce((s, x) => s + x.v, 0);
  const go = (a, x, y, w, hh) => {
    if (a.length === 1) {
      const p = a[0].p, age = Math.max(0, (Date.now() - new Date(p.at)) / 864e5), deep = Math.round(100 - 72 * Math.min(1, Math.log1p(age) / Math.log1p(120)));
      h += `<button data-a="open" data-v="${p.id}" class="${deep > 58 ? 'deep' : ''}" title="${esc(p.name)}, ${size(tot(p))}, installed ${day(p.at)}" aria-label="${esc(p.name)}, ${size(tot(p))}" style="left:${x}%;top:${y}%;width:${w}%;height:${hh}%;--deep:${deep}%">${w * hh > 260 && w > 11 ? `<b>${esc(p.name)}</b><span>${size(tot(p))}</span>` : ''}</button>`; return;
    }
    const s = sum(a); let i = 0, c = 0; while (i < a.length - 1 && (i === 0 || c + a[i].v / 2 < s / 2)) c += a[i++].v; const r = c / s;
    if (w * 1.6 >= hh) { go(a.slice(0, i), x, y, w * r, hh); go(a.slice(i), x + w * r, y, w * (1 - r), hh); } else { go(a.slice(0, i), x, y, w, hh * r); go(a.slice(i), x, y + hh * r, w, hh * (1 - r)); }
  };
  if (t.length) go(t, 0, 0, 100, 100); return `<div class="map">${h}</div>`;
}

let tm; function toast(h, ms = 6000) { clearTimeout(tm); $('toast').innerHTML = h; $('toast').classList.add('on'); tm = setTimeout(() => $('toast').classList.remove('on'), ms); }
function fail(e) { window.lastError = e.message; toast(`<b>That didn’t work</b><br>${esc(e.message)}`, 12000); }
/// A yes or no question. Resolves to true or false.
function sure(t, s, yes = 'Delete') { $('d').innerHTML = `<h2>${t}</h2><p>${s}</p><div class="bar">${B('yes', yes, yes === 'Delete' || yes === 'Empty it' ? 'del' : '')}${B('no', 'Cancel', 'alt')}</div>`; if (!$('d').open) $('d').showModal(); return new Promise(r => sure.done = r); }

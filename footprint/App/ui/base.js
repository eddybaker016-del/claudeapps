// Talking to the app, and the small pieces every page is made of. What comes from the PC goes through esc() before it is shown.
window.addEventListener('error', e => window.lastError = e.message);
window.addEventListener('unhandledrejection', e => window.lastError = String(e.reason?.message || e.reason));
const $ = i => document.getElementById(i), esc = s => String(s ?? '').replace(/[&<>"']/g, c => '&#' + c.charCodeAt() + ';');
const host = window.chrome?.webview ?? window.testHost, waiting = new Map(), on = {}; let nextId = 1;
const call = (m, a = {}) => new Promise((ok, no) => { waiting.set(nextId, { ok, no }); host.postMessage({ id: nextId++, m, a }); });
host.addEventListener('message', e => {
  const d = e.data; if (d.ev) return on[d.ev]?.(d); // news, not an answer
  const w = waiting.get(d.id); waiting.delete(d.id); if (w) d.error ? w.no(new Error(d.error)) : w.ok(d.r);
});
let S = { pg: 'cleanup', data: null, f: '', by: 'space', view: 'clean', updates: null, open: {}, run: null, result: null };
const IC = { cleanup: 'M12 3s6.5 7 6.5 11.5a6.5 6.5 0 01-13 0C5.5 10 12 3 12 3zM9 15a3 3 0 003 3', update: 'M4 12a8 8 0 0114-5.3L20 9M20 4v5h-5M20 12a8 8 0 01-14 5.3L4 15M4 20v-5h5', computer: 'M3 5h18v11H3zM9 20h6M12 16v4', apps: 'M4 4h7v7H4zM13 4h7v7h-7zM4 13h7v7H4zM13 13h7v7h-7z', startup: 'M12 3v9M7 6a8 8 0 1010 0', down: 'M6 9l6 6 6-6', back: 'M14 6l-6 6 6 6', big: 'M6 3h8l4 4v14H6zM14 3v4h4M9 13h6M9 17h6', twice: 'M8 8h12v12H8zM4 16V4h12', done: 'M5 12.5l4.5 4.5L19 7.5', folder: 'M3 6h6l2 2h10v11H3z', web: 'M14 4h6v6M20 4l-9 9M18 14v6H4V6h6' };
const NAV = [['cleanup', 'Cleanup'], ['update', 'Update'], ['computer', 'Computer'], ['apps', 'Apps'], ['startup', 'Startup']];
const ic = n => `<svg class="i" viewBox="0 0 24 24" aria-hidden="true"><path d="${IC[n]}"/></svg>`;
const T = 2 ** 40, GB = 2 ** 30, MB = 2 ** 20;
const size = b => b >= T ? (b / T).toFixed(1) + ' TB' : b >= GB ? (b / GB).toFixed(b >= 100 * GB ? 0 : 1) + ' GB' : b >= MB ? Math.round(b / MB) + ' MB' : b >= 1024 ? Math.round(b / 1024) + ' KB' : b > 0 ? b + ' bytes' : '0 MB';
const num = n => n.toLocaleString('en-US'), many = (n, w) => `${num(n)} ${n === 1 ? w : w.endsWith('y') && !/[aeo]y$/.test(w) ? w.slice(0, -1) + 'ies' : w + 's'}`;
const day = t => new Date(t).toLocaleDateString(undefined, { month: 'short', day: 'numeric', year: new Date(t).getFullYear() === new Date().getFullYear() ? undefined : 'numeric' });
const ago = t => { if (!t) return 'never'; const d = Math.floor((Date.now() - new Date(t)) / 864e5); return d < 1 ? 'today' : d === 1 ? 'yesterday' : d < 60 ? `${d} days ago` : d < 730 ? `${Math.floor(d / 30)} months ago` : `${Math.floor(d / 365)} years ago`; };
const B = (a, t, c = '', v = '', off = false) => `<button class="btn ${c}" data-a="${a}" data-v="${esc(v)}"${off ? ' disabled' : ''}>${t}</button>`;
const link = (a, t, v = '') => `<button class="link" data-a="${a}" data-v="${esc(v)}">${t}</button>`;
/// Only web addresses, and always in the normal browser.
const site = (u, name) => /^https:\/\//.test(u ?? '') ? `<a class="btn alt ico" href="${esc(u)}" target="_blank" rel="noopener noreferrer" title="Official website" aria-label="Official website of ${esc(name)}">${ic('web')}</a>` : '';
/// The top of a page: what it has to say, its buttons, and sometimes a picture.
const hero = (h, sub = '', { top = '', acts = '', body = '', mark = '' } = {}) => `<header class="hero${mark ? ' status' : ''}"><div class="in">${top}<div class="lead">${mark ? `<span class="mark ${mark}" aria-hidden="true">${ic(mark === 'done' ? 'done' : 'cleanup')}</span>` : ''}<div class="say"><h1>${h}</h1>${sub ? `<p role="status">${sub}</p>` : ''}</div>${acts ? `<div class="acts">${acts}</div>` : ''}</div>${body}</div></header>`;
const sheet = h => `<div class="sheet">${h}</div>`, sec = (t, x = '', p = '') => `<div class="sec"><h2>${t}</h2>${x}</div>${p ? `<p class="mut">${p}</p>` : ''}`;
const list = (rows, c = '') => `<ul class="list ${c}">${rows.join('')}</ul>`, none = (h, p) => `<div class="none"><h2>${h}</h2><p>${p}</p></div>`;
const seg = (a, now, o, label) => `<div class="seg" role="group" aria-label="${label}">${o.map(([v, t]) => `<button data-a="${a}" data-v="${v}" aria-pressed="${now === v}">${t}</button>`).join('')}</div>`;
const check = (id, at, on, off) => `<input class="ck" type="checkbox" id="${id}" ${at}${on ? ' checked' : ''}${off ? ' disabled' : ''}>`, turn = (id, at, on) => `<input class="sw" type="checkbox" role="switch" id="${id}" ${at}${on ? ' checked' : ''}>`;
let tm; function toast(h, ms = 6000) { clearTimeout(tm); $('toast').innerHTML = h; $('toast').classList.add('on'); tm = setTimeout(() => $('toast').classList.remove('on'), ms); }
function fail(e) { window.lastError = e.message; toast(`<b>That didn’t work</b><br>${esc(e.message)}`, 12000); }
/// A yes or no question. Resolves to true or false.
function sure(t, s, yes, c = '') { $('d').innerHTML = `<h2>${t}</h2><div class="body">${s}</div><div class="ends">${B('no', 'Cancel', 'alt')}${B('yes', yes, c)}</div>`; $('d').showModal(); return new Promise(r => sure.done = r); }
/// A drive, split by what fills it. The amounts ease from the old ones to the new ones (flow, in app.js).
const FILL = { windows: 'Windows', apps: 'Apps', yours: 'Your files', used: 'Used', keep: 'Can go too', clean: 'Can be cleaned', sel: 'Selected', free: 'Free' };
const drive = (d, at = '') => { const k = Object.keys(FILL).filter(k => d[k] > 0 || k === 'sel' && k in d), all = k.reduce((a, x) => a + d[x], 0);
  return `<div class="drive" ${at} role="img" aria-label="${k.map(x => `${FILL[x]} ${size(d[x])}`).join(', ')}">${k.map(x => `<i class="k-${x}${d[x] / all < .1 ? ' tight' : ''}" data-k="${x}" style="flex-grow:${(d[x] / all * 100).toFixed(3)}"><span>${FILL[x]}</span><b>${size(d[x])}</b></i>`).join('')}</div><p class="key">${k.map(x => `<span><i class="k-${x}"></i>${FILL[x]} <b>${size(d[x])}</b></span>`).join('')}</p>`; };

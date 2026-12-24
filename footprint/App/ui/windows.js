// The Windows page: everything Windows itself has on this PC. Only for looking, nothing here can be deleted.
const PARTS = { files: ['Folders', 'Open a folder to see what is inside. The biggest come first.'],
  check: ['Security check', 'Looks for files that were tampered with. It uses the checks built into Windows, and never repairs or deletes anything.'],
  apps: ['Apps', 'Apps that came with Windows, and the parts they need.'], features: ['Features', 'Extras of Windows that are on or off. You change them in Windows, under Turn Windows features on or off.'],
  services: ['Services', 'Parts of Windows that work in the background.'], startup: ['Startup', 'What Windows itself opens when you sign in.'], tasks: ['Tasks', 'Jobs that Windows runs by itself, on a schedule or when something happens.'], updates: ['Updates', 'Updates that Windows lists as installed.'] };
// What a folder or file is for. Keys are the path without the drive.
const ABOUT = { 'windows': 'Windows itself', 'windows.old': 'The Windows you had before the last big upgrade', 'recovery': 'Repairs Windows when it can’t start', 'program files\\windowsapps': 'Apps from the Microsoft Store and from Windows', 'programdata\\microsoft': 'Settings and data of Windows for everyone on this PC',
  'hiberfil.sys': 'Holds your open work while the PC hibernates', 'pagefile.sys': 'Extra room for when memory is full', 'swapfile.sys': 'Extra room for Store apps',
  'windows\\system32': 'The core of Windows: its programs, DLLs and drivers', 'windows\\syswow64': 'The same parts again, for older 32-bit programs', 'windows\\winsxs': 'Spare copies of Windows parts, for updates and repairs. Most are shared with other folders, so it really takes less space than shown', 'windows\\installer': 'What programs need to repair or uninstall themselves', 'windows\\softwaredistribution': 'Downloaded Windows updates',
  'windows\\systemapps': 'Start menu, search and other built-in apps', 'windows\\assembly': 'Parts of .NET that many programs use', 'windows\\microsoft.net': '.NET, which many programs need', 'windows\\fonts': 'Your fonts', 'windows\\temp': 'Temporary files. Cleanup can empty this', 'windows\\logs': 'Notes Windows keeps about updates and problems', 'windows\\servicing': 'Installs updates and features',
  'windows\\web': 'Wallpapers and lock screen pictures', 'windows\\media': 'Windows sounds', 'windows\\prefetch': 'Helps programs open faster', 'windows\\inf': 'Descriptions of drivers', 'windows\\boot': 'Starts Windows', 'windows\\cursors': 'Mouse pointers', 'windows\\ime': 'Typing in languages such as Japanese and Chinese', 'windows\\resources': 'Themes', 'windows\\globalization': 'Languages, dates and number formats', 'windows\\explorer.exe': 'The desktop, taskbar and File Explorer', 'windows\\panther': 'Notes from when Windows was installed',
  'windows\\system32\\driverstore': 'Copies of every driver, so devices work right away', 'windows\\system32\\drivers': 'Drivers that are in use', 'windows\\system32\\config': 'The registry, where settings are kept', 'windows\\system32\\tasks': 'The scheduled tasks', 'windows\\system32\\winevt': 'The event log' };
const about = p => ABOUT[p.slice(3).toLowerCase()];
let again;

V.windows = { load: () => call('windows', { part: S.part, dir: S.dir }), draw() {
  const d = S.data, [, note] = PARTS[S.part];
  return head('Windows', 'Everything Windows itself has on this PC. This page is only for looking: Footprint never deletes any of it.')
    + `<div class="seg" role="group" aria-label="Part of Windows">${Object.entries(PARTS).map(([k, [t]]) => `<button data-a="part" data-v="${k}" aria-pressed="${S.part === k}">${t}</button>`).join('')}</div><p class="mut">${note}</p>`
    + (!d ? '<p class="mut">Loading…</p>' : S.part === 'files' ? winFiles(d) : S.part === 'check' ? winCheck(d.jobs) : `<input type="search" id="w" placeholder="Filter by name" aria-label="Filter by name" value="${esc(S.f)}"><div id="wl">${winList()}</div>`);
}, after() { clearTimeout(again); if (S.data?.busy || Object.values(S.data?.jobs ?? {}).some(j => j.state === 'busy')) again = setTimeout(() => S.pg === 'windows' && load().catch(fail), 1500); } };

function winFiles(d) {
  const mx = Math.max(1, ...d.rows.map(r => r.bytes)), name = p => p.slice(p.lastIndexOf('\\') + 1);
  const steps = d.dir ? [...d.up, d.dir] : [];
  return (steps.length ? `<p class="crumb"><button class="link" data-a="dir" data-v="">All of Windows</button>${steps.map((p, i) => ' › ' + (i === steps.length - 1 ? `<b>${esc(name(p))}</b>` : `<button class="link" data-a="dir" data-v="${esc(p)}">${esc(name(p))}</button>`)).join('')}</p>` : '')
    + `<p class="sum">${d.dir ? '' : 'Together '}${size(d.bytes) || 'Empty'}${d.files ? `, ${many(d.files, 'file')}` : ''}</p>${d.busy ? `<p class="mut" role="status">Still adding up sizes, so these numbers grow.</p>` : ''}${d.dir ? `<p>${B('show', 'Open in File Explorer', 'alt', d.dir + '\\')}</p>` : ''}`
    + list(d.rows.map(r => {
      const what = about(r.path), inner = `<span class="grow"><h3>${esc(d.dir ? name(r.path) : r.path)}</h3>${what ? `<span class="mut">${what}</span>` : ''}<span class="hb"><i style="width:${Math.max(r.bytes / mx * 100, .5)}%"></i></span></span><span class="r"><b>${size(r.bytes) || 'Empty'}</b>${r.folder ? `<span>${many(r.files, 'file')}</span>` : ''}</span>`;
      return r.folder ? `<li><button class="row" data-a="dir" data-v="${esc(r.path)}">${inner}</button></li>` : `<li class="row">${inner}</li>`;
    })) + (d.more ? `<p class="mut">And ${num(d.more)} smaller files.</p>` : '');
}
function winList() {
  const q = S.f.toLowerCase(), l = S.data.rows.filter(r => `${r.name} ${r.id} ${r.note}`.toLowerCase().includes(q));
  return `<p class="mut">${num(l.length)} ${S.f ? 'found' : 'in total'}</p>` + (l.length ? list(l.slice(0, S.max).map(r => `<li class="row"><span class="grow"><h3>${esc(r.name)}</h3>${r.note ? `<span class="mut wrap">${esc(r.note)}</span>` : ''}${r.id && r.id !== r.name ? `<span class="mut wrap">${esc(r.id)}</span>` : ''}</span>${r.tag ? `<span class="tag">${esc(r.tag)}</span>` : ''}</li>`)) + (l.length > S.max ? `<p>${B('winMax', `Show more (${num(l.length - S.max)} left)`, 'alt')}</p>` : '') : '');
}
const CHECKS = {
  windows: ['Windows files', 'Checks the signature on the programs, DLLs and drivers of Windows. A signature breaks when a file is changed afterwards. Takes a few minutes.', 'Check Windows files'],
  programs: ['Your programs', 'The same check for the programs, games and DLLs on your Programs page.', 'Check your programs'],
  deep: ['Full Windows check', 'Windows compares its own protected files with the originals. Takes 10 to 30 minutes, and you can keep using the PC.', 'Start the full check'],
  file: ['One file you’re not sure about', 'Microsoft Defender scans a file you choose. Defender follows your own Windows Security settings, which can include sending samples to Microsoft.', 'Choose a file'] };
function winCheck(jobs) {
  const files = (l, t, s, c) => l.length ? `<div class="found ${c}"><h3>${t}</h3><p>${s}</p>${list(l.slice(0, 100).map(x => `<li class="row"><span class="grow">${pathLink(x.path)}${x.who ? `<span class="mut">${esc(x.who)}</span>` : ''}</span>${B('scan', 'Scan it', 'alt', x.path)}</li>`))}${l.length > 100 ? `<p class="mut">And ${num(l.length - 100)} more.</p>` : ''}</div>` : '';
  const result = (k, j) => j.state === 'stopped' ? '<p>Stopped before it was finished.</p>' : j.state === 'failed' ? `<p><b>This check could not finish.</b> ${esc(j.why)}</p>`
    : k === 'file' ? `<p><b>${j.bad.length ? 'Defender found a threat in this file' : 'Defender found nothing wrong'}</b></p><p>${esc(j.file)}</p>${j.bad.length ? '<p>Don’t open it. Open Windows Security to remove it.</p>' : ''}`
    : k === 'deep' ? `<p><b>${j.damaged ? 'Some Windows files are changed, damaged or missing' : 'All protected Windows files are as they should be'}</b></p>${j.damaged ? '<p>It isn’t always tampering: a stopped update or a damaged disk can cause it too. Windows can repair them: open Terminal as administrator and run <b>sfc /scannow</b>.</p>' : ''}` + files(j.bad, 'These files', '', 'hot')
    : `<p><b>${j.bad.length ? `${many(j.bad.length, 'file')} changed after being signed` : 'No changed files found'}</b></p><p>${num(j.good)} of ${many(j.all, 'file')} ${j.good === 1 ? 'has' : 'have'} a good signature.</p>`
      + files(j.bad, 'Changed after being signed', 'Worth a look. It can be tampering, but also a mod or a patch you put there. Let Defender scan it.', 'hot')
      + files(j.unknown ?? [], 'Say they are part of Windows, but Windows doesn’t know them', 'Worth a look. A changed Windows file shows up here, but so do a few files that tools for making programs add. Let Defender scan it, or run the full Windows check below.', 'hot')
      + files(j.unsigned, 'No signature, or one Windows can’t confirm', 'This alone is no reason to worry. Many good programs, games and older drivers have none, and neither does Footprint.', '');
  return Object.entries(CHECKS).map(([k, [t, s, go]]) => { const j = jobs[k];
    return `<section class="note"><h3>${t}</h3><p>${s}</p>${j.state === 'busy' ? (j.all ? `<progress max="${j.all}" value="${j.done}" aria-label="${t}"></progress>` : '<progress></progress>') + `<p class="mut">${k === 'deep' ? `${num(j.done)}% done` : j.all ? `${num(j.done)} of ${many(j.all, 'file')}` : 'Working…'}</p>${B('checkStop', 'Stop', 'alt', k)}` : (j.state === 'none' ? '' : `<div class="result">${result(k, j)}${j.at ? `<p class="mut">Checked ${when(j.at)}</p>` : ''}</div>`) + B('checkStart', j.state === 'none' ? go : k === 'file' ? 'Choose another file' : 'Check again', j.state === 'none' ? '' : 'alt', k)}</section>`; }).join('');
}
const windowsActions = {
  async checkStart(v) { await call('checkStart', { what: v }); return load(); }, async checkStop(v) { await call('checkStop', { what: v }); return load(); },
  async scan(v) { await call('checkStart', { what: 'file', path: v }); await load(); $('m').lastElementChild.scrollIntoView({ block: 'center' }); },
  part(v) { Object.assign(S, { part: v, dir: null, f: '', max: 200, data: null }); return load(); },
  dir(v) { Object.assign(S, { dir: v || null, data: null }); return load(true); },
  winMax() { S.max += 1000; $('wl').innerHTML = winList(); },
};

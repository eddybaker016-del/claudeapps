// Uninstall completely: its own uninstaller, then the list of what is left, then backup and delete.
let R = null; // the removal that is open: { p, step, plan, shown, done, all, r }
const GROUPS = [['Setup', 'Its setup made these', 'Footprint saw it happen, so these are ticked.'], ['Program', 'Made while you used it', 'Settings, caches and other things it wrote later. Look before you tick: your own work inside the program can be here too.'],
  ['You', 'Added by you', 'Files you put there yourself.'], ['Other', 'Made by another program', ''], ['Unsure', 'Not sure', 'Footprint could not tell which install made these.'], ['keep', 'Always kept', 'Footprint never deletes these.']];
const inGroup = g => R.plan.filter(x => (x.keep ? 'keep' : x.origin) === g);

function removal() {
  const d = $('d'), { p, step } = R, own = p.kind === 'Program', n = esc(p.name);
  const pages = {
    steam: () => `<h2>Remove ${n} in Steam</h2><p>Steam keeps its own record of this game and has to remove it itself. Afterwards Footprint shows what is still left.</p><div class="bar">${B('steamGo', 'Remove it in Steam')}${B('un', 'It’s done, check what’s left', 'alt', p.id)}${B('x', 'Cancel', 'alt')}</div>`,
    start: () => `<h2>Uninstall ${n} completely?</h2><ol><li>${own ? 'Its own uninstaller runs first.' : 'Footprint looks up everything that belongs to it.'}</li><li>You see what is left and choose.</li><li>Footprint copies what you chose, then deletes it. You can put that back later.</li></ol>${own ? '<p class="mut">What its own uninstaller deletes can’t be put back by Footprint. You would install it again.</p>' : ''}<div class="bar">${B('run', 'Continue', 'del')}${B('x', 'Cancel', 'alt')}</div>`,
    run: () => `<h2>${own ? 'Its own uninstaller is running' : 'Looking for its files'}</h2><p>${own ? 'Follow its window if it asks you something. It may be behind this one.' : ''}</p>${own ? `<div class="bar">${B('stopWait', 'Stop waiting', 'alt')}</div>` : ''}`,
    stuck: () => `<h2>Its own uninstaller did not finish</h2><p>It was cancelled, or it needs a restart or another try. Nothing was deleted by Footprint.</p><p>If it is broken or gone, Footprint can delete what its setup made instead. You see the list first.</p><div class="bar">${B('run', 'Try it again')}${B('left', 'Show what’s left', 'alt')}${B('x', 'Cancel', 'alt')}</div>`,
    review: () => {
      const c = R.plan.filter(x => x.on), b = c.reduce((a, x) => a + x.bytes, 0);
      return `<h2>${R.plan.length ? 'What is left of ' + n : 'Nothing was left behind'}</h2><div class="groups">${GROUPS.filter(([g]) => inGroup(g).length).map(([g, t, s]) => {
        const l = inGroup(g), k = l.filter(x => x.on).length, open = R.shown[g];
        return `<section><div class="row">${g === 'keep' ? mark('lock') : `<input class="ck" type="checkbox" id="g-${g}" data-g="${g}" aria-label="${t}"${k === l.length ? ' checked' : ''}${k && k < l.length ? ' data-some' : ''}>`}<span class="grow"><h3>${t}</h3><span class="mut">${k && k < l.length ? `${num(k)} of ` : ''}${many(l.length, 'thing')}${s ? '. ' + s : ''}</span></span>${B('open' + 'Group', open ? 'Hide' : 'See them', 'alt', g)}</div>${open ? list(l.slice(0, open).map(x => { const i = R.plan.indexOf(x); return `<li><label class="row">${g === 'keep' ? '' : `<input class="ck" type="checkbox" id="l${i}" data-l="${i}"${x.on ? ' checked' : ''}>`}<span class="grow">${path(x.path)}<span class="mut">${KIND[x.kind]}${x.program !== p.name ? ' of ' + esc(x.program) : ''}${x.keep ? '. ' + esc(x.keep) : ''}</span></span><span class="r"><span>${size(x.bytes)}</span></span></label></li>`; })) + (l.length > open ? `<p>${B('moreGroup', `Show more (${num(l.length - open)} left)`, 'alt', g)}</p>` : '') : ''}</section>`;
      }).join('')}</div><div class="bar">${c.length ? B('wipe', `Delete ${num(c.length)}${b ? ', ' + size(b) : ''}`, 'del') : B('wipe', R.plan.length ? 'Delete nothing' : 'Finish')}${R.plan.length ? B('x', 'Cancel', 'alt') : ''}</div>`;
    },
    wipe: () => `<h2>${R.done * 2 > R.all ? 'Deleting' : 'Copying first, in case you want it back'}</h2><progress max="${R.all || 1}" value="${R.done}"></progress><p class="mut">You can’t close this until it is done.</p>`,
    done: () => {
      const r = R.r, few = l => list(l.slice(0, 50).map(k => `<li class="row"><span class="grow">${path(k.path)}<span class="mut">${esc(k.why)}</span></span></li>`));
      return `<h2>${r.failed.length ? 'Almost everything is gone' : r.stillListed ? n + ' stays on the list' : n + ' is gone'}</h2><p>${r.deleted ? `${many(r.deleted, 'thing')} deleted.` : 'Nothing was deleted.'}${r.stillListed && !r.failed.length ? ' Some of what its setup made is still here.' : ''}</p>${r.failed.length ? `<div class="note hot"><h3>${many(r.failed.length, 'thing')} could not be deleted</h3><p>Often because it is in use. Restart Windows and try again.</p></div>${few(r.failed)}` : ''}${r.kept.length ? `<details><summary>${many(r.kept.length, 'thing')} kept</summary>${few(r.kept)}${r.kept.length > 50 ? `<p class="mut">And ${num(r.kept.length - 50)} more.</p>` : ''}</details>` : ''}<div class="bar">${B('x', 'Done')}${r.backup ? B('undo', 'Put it back', 'alt', r.backup) : ''}</div>`;
    },
  };
  const y = d.scrollTop; d.innerHTML = pages[step](); if (!d.open) d.showModal(); d.scrollTop = y;
  d.querySelectorAll('[data-some]').forEach(c => c.indeterminate = true);
}
const closeRemoval = () => { R = null; if ($('d').open) $('d').close(); };
on.progress = d => { if (R?.step === 'wipe') { Object.assign(R, d); const g = $('d').querySelector('progress'); if (g && (R.done * 2 > R.all) === ($('d').querySelector('h2').textContent === 'Deleting')) { g.max = R.all; g.value = R.done; } else removal(); } };

const removalActions = {
  async un(v) { const p = get(v); R = { p, step: p.kind === 'Game' && await call('steam', { id: p.id }) ? 'steam' : 'start', shown: {}, done: 0, all: 1 }; removal(); },
  async steamGo() { await call('steamRemove', { id: R.p.id }); toast('Steam asks you to confirm. Come back here afterwards.'); },
  stopWait: () => call('stopWaiting'),
  async run() {
    const { p } = R; R.step = 'run'; removal();
    if (p.kind === 'Program' && !await call('ownUninstall', { id: p.id })) { R.step = 'stuck'; return removal(); }
    return removalActions.left();
  },
  async left() {
    const { p } = R;
    // Footprint may have cleared it already, when its uninstaller left nothing.
    D = await call('state'); if (!get(p.id)) { R.r = { deleted: 0, failed: [], kept: [], backup: null, stillListed: false }; R.step = 'done'; return removal(); }
    R.plan = await call('plan', { id: p.id }); R.step = 'review'; removal();
  },
  openGroup(g) { R.shown[g] = R.shown[g] ? 0 : 200; removal(); }, moreGroup(g) { R.shown[g] += 1000; removal(); },
  async wipe() { const c = R.plan.filter(x => x.on).map(x => x.path); R.step = 'wipe'; R.done = 0; R.all = c.length * 2; removal(); try { R.r = await call('remove', { id: R.p.id, paths: c }); } catch (e) { R.step = 'review'; removal(); throw e; } R.step = 'done'; removal(); if (S.pg === 'program') go('programs'); },
  async undo(v) { closeRemoval(); toast('Putting it back…', 600000); const bad = await call('restore', { folder: v }); toast(bad.length ? `<b>${many(bad.length, 'thing')} could not be put back</b><br>${esc(bad[0].path)}: ${esc(bad[0].why)}` : '<b>Everything is back</b>', 9000); return refresh(); },
};

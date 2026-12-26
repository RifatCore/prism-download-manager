const { invoke } = window.__TAURI__.core;
const active = ['queued','connecting','downloading','retrying','processing'];
const mb = n => (n / 1048576).toFixed(1) + ' MB';
const say = m => e.textContent = String(m);
function button(text, cmd, id) {
  const b = document.createElement('button');
  b.textContent = text;
  b.onclick = () => invoke(cmd, { id }).then(refresh, say);
  return b;
}
let last = '';
async function refresh() {
  const items = await invoke('list');
  const now = JSON.stringify(items);
  if (now === last) return;
  last = now;
  l.replaceChildren(...items.map(i => {
    const li = document.createElement('li');
    const name = document.createElement('b');
    name.textContent = i.fileName;
    const info = document.createElement('small');
    const pct = i.fraction != null ? i.fraction * 100 : i.size ? i.downloaded / i.size * 100 : null;
    info.textContent = [i.detail || i.status,
      mb(i.downloaded) + (i.size ? ' / ' + mb(i.size) : ''),
      pct != null && i.status !== 'completed' ? pct.toFixed(0) + '%' : '',
      i.speed ? (i.speed < 1048576 ? Math.round(i.speed / 1024) + ' KB/s' : mb(i.speed) + '/s') : '',
      i.liveConnections ? i.liveConnections + ' conn' : '',
      i.eta != null ? Math.floor(i.eta / 60) + 'm ' + i.eta % 60 + 's left' : '',
      i.error || ''].filter(Boolean).join(' · ');
    const bar = document.createElement('progress');
    bar.max = i.size || 1;
    bar.value = i.status === 'completed' ? bar.max : i.fraction != null ? i.fraction * bar.max : i.downloaded;
    li.append(name, info, bar);
    if (active.includes(i.status)) li.append(button('Pause', 'pause', i.id));
    else if (i.status !== 'completed') li.append(button('Resume', 'start', i.id));
    if (active.includes(i.status)) {
      const s = document.createElement('button');
      s.textContent = 'Conn speeds';
      s.onclick = () => openSpeeds(i);
      li.append(s);
    }
    li.append(button('Remove', 'remove', i.id));
    return li;
  }));
}
// Pages on these sites hold a video, not a file: GET shows the qualities instead.
const videoSite = /(^|\.)(youtube\.com|youtu\.be|vimeo\.com|dailymotion\.com|facebook\.com|fb\.watch|instagram\.com|tiktok\.com|twitter\.com|x\.com|twitch\.tv|reddit\.com)$/;
const isVideo = url => { try { return videoSite.test(new URL(url).hostname); } catch { return false; } };
f.onsubmit = ev => {
  ev.preventDefault();
  const url = u.value.trim();
  if (isVideo(url)) return vb.onclick();
  v.replaceChildren();
  invoke('add', { url }).then(() => { u.value = ''; refresh(); }, say);
};
vb.onclick = async () => {
  const url = u.value.trim();
  if (!url) return say('Paste a video page link first');
  vb.disabled = true;
  v.textContent = 'Reading video…';
  try {
    const p = await invoke('probe_video', { url });
    if (p.kind !== 'video') throw 'Playlists are not supported yet';
    const title = document.createElement('b');
    title.textContent = p.title;
    v.replaceChildren(title, ...p.choices.map(choice => {
      const b = document.createElement('button');
      b.type = 'button';
      b.textContent = choice.label;
      b.onclick = () => invoke('confirm_video', { decision: {
        pageUrl: url, choice, title: p.title, thumbnail: p.thumbnail,
        duration: p.duration, mode: { type: 'now' } } })
        .then(() => { v.replaceChildren(); u.value = ''; refresh(); }, say);
      return b;
    }));
  } catch (err) { v.textContent = String(err); }
  vb.disabled = false;
};
const setConnections = () => invoke('set_connections', { count: Number(c.value) }).catch(say);
try { c.value = localStorage.getItem('connections') || '16'; } catch { c.value = '16'; }
c.onchange = () => {
  try { localStorage.setItem('connections', c.value); } catch {}
  setConnections();
};
setConnections();
const speed = n => n < 1048576 ? Math.round(n / 1024) + ' KB/s' : mb(n) + '/s';
// A line graph scaled to its own highest value.
function graph(values, height) {
  const top = Math.max(1, ...values);
  const step = 100 / Math.max(1, values.length - 1);
  const points = values.map((n, k) => (k * step).toFixed(1) + ',' + (height - n / top * (height - 2) - 1).toFixed(1));
  return `<svg viewBox="0 0 100 ${height}" preserveAspectRatio="none" style="height:${height}px"><polyline points="${points.join(' ')}"/></svg>`;
}
let watched = null, timer = null;
const history = new Map(); // connection (by first byte) -> recent speeds
async function drawSpeeds() {
  const id = watched;
  const x = await invoke('details', { id });
  if (id !== watched) return;
  const open = x ? x.segments.filter(s => s.state !== 'done') : [];
  const past = x ? x.speedHistory.slice(-60) : [];
  dt.textContent = 'Total ' + speed(x?.progress?.speed || 0) + ' · peak ' + speed(Math.max(0, ...past)) + ' · ' + open.filter(s => s.state === 'active').length + ' active';
  dg.innerHTML = past.length > 1 ? graph(past, 90) : '';
  dr.replaceChildren(...open.map((s, k) => {
    const values = history.get(s.start) || [];
    values.push(s.speed);
    history.set(s.start, values.slice(-30));
    const row = document.createElement('div');
    const label = document.createElement('small');
    const end = s.end < 1e15 ? mb(s.end) : '?';
    label.textContent = '#' + (k + 1) + ' · ' + speed(s.speed) + ' · ' + s.state + ' · ' + mb(s.pos) + ' → ' + end;
    row.append(label);
    row.insertAdjacentHTML('beforeend', graph(history.get(s.start), 24));
    return row;
  }));
  if (!open.length) dr.textContent = 'No separate connections to show for this download.';
}
function openSpeeds(item) {
  watched = item.id;
  history.clear();
  dn.textContent = item.fileName;
  dt.textContent = dg.innerHTML = dr.textContent = '';
  d.showModal();
  drawSpeeds().catch(say);
  timer = setInterval(() => drawSpeeds().catch(say), 1000);
}
dx.onclick = () => d.close();
d.onclick = ev => { if (ev.target === d) d.close(); };
d.onclose = () => { clearInterval(timer); watched = null; };
setInterval(() => refresh().catch(say), 700);

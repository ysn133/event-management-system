const $ = id => document.getElementById(id);
const labels = { budget:'Budget', events:'Events', rooms:'Rooms', providers:'Providers', auth:'Auth', guests:'Guests' };
let mode, data, edge = '', after = 0, chosen, auth, busy = false;
const signInPage = location.pathname === '/sign-in';
function el(tag, text, className) {
  const node = document.createElement(tag);
  if (text !== undefined) node.textContent = text;
  if (className) node.className = className;
  return node;
}
function button(text, action, pressed = false) {
  const node = el('button', text);
  node.type = 'button';
  node.setAttribute('aria-pressed', pressed);
  node.onclick = action;
  return node;
}
const direction = name => name.split('-').map(part => labels[part]).join(' → ');
const failed = row => row.status === null || row.status >= 400;
const duration = row => row.durationMs === null ? '—' : row.durationMs + ' ms';
function render() {
  if (!data) return;
  const rows = data[mode].filter(row => mode !== 'live' || row.id > after);
  const counts = new Map();
  for (const row of rows) counts.set(row.edge, (counts.get(row.edge) || 0) + 1);
  $('coverage').textContent = counts.size + ' / ' + data.edges.length;
  $('traffic').textContent = rows.length;
  $('errors').textContent = rows.filter(failed).length;
  $('live').disabled = !data.proxyEnabled;
  $('baseline').disabled = mode !== 'live';
  for (const name of ['recorded','live']) $(name).setAttribute('aria-pressed', name === mode);
  $('caption').textContent = mode === 'live'
    ? 'Observing live traffic. Timing shows when each call started, not which requests share a parent.'
    : 'Replay of the integration campaign. Some failures were deliberately injected; the saved logs do not contain message bodies.';
  const connections = document.createDocumentFragment(), groups = new Map();
  for (const name of data.edges) {
    const [from,to] = name.split('-');
    if (!groups.has(from)) {
      const row = el('div', undefined, 'flow');
      row.append(el('strong', labels[from] + ' →'));
      connections.append(row); groups.set(from,row);
    }
    const count = counts.get(name) || 0;
    const item = button(labels[to] + ' · ' + count, () => { edge = edge === name ? '' : name; chosen = null; render(); }, edge === name);
    item.dataset.seen = count > 0;
    groups.get(from).append(item);
  }
  $('connections').replaceChildren(connections);
  $('filter').replaceChildren(edge ? button('Clear: ' + direction(edge), () => { edge = ''; chosen = null; render(); }, true) : '');
  const query = $('search').value.trim().toLowerCase();
  const selected = rows.filter(row => (!edge || row.edge === edge) &&
    [direction(row.edge), row.method, row.path, row.status ?? 'interrupted'].join(' ').toLowerCase().includes(query))
    .sort((a,b) => b.date.localeCompare(a.date) || b.id-a.id);
  $('count').textContent = selected.length > 100 ? 'latest 100 of ' + selected.length : selected.length + ' found';
  const calls = document.createDocumentFragment();
  if (!selected.length) calls.append(el('p', 'No matching calls yet.'));
  const active = selected.find(r => r.id === chosen) ?? selected[0];
  for (const row of selected.slice(0,100)) {
    const item = button('', () => { chosen = row.id; render(); }, active?.id === row.id);
    item.className = 'call';
    item.append(el('strong', direction(row.edge)),
      el('span', String(row.status ?? 'Interrupted') + ' · ' + duration(row), failed(row) ? 'bad' : 'ok'),
      el('code', row.method + ' ' + row.path));
    calls.append(item);
  }
  // Preserve list scrolling during polling or inspection.
  const position = $('calls').scrollTop;
  $('calls').replaceChildren(calls);
  $('calls').scrollTop = position;
  inspect(active);
}
function inspect(row) {
  const area = $('inspector');
  if (!row) { area.replaceChildren(el('p','Choose a call to examine what crossed the service boundary.')); return; }
  const title = el('h3', direction(row.edge));
  const route = el('code', row.method + ' ' + row.path, 'route');
  const meta = el('p', (row.status ?? 'Interrupted') + ' · ' + duration(row) + ' · ' + row.date
    + (row.injected ? ' · injected test failure' : ''), 'hint');
  const body = el('div', undefined, 'detail');
  for (const [heading,value,fallback] of [
    ['Request JSON',row.request,row.method === 'GET' ? 'GET has no request JSON in these integrations.' : 'No request body captured.'],
    ['Response JSON',row.response,mode === 'recorded' ? 'Historic recording contains metadata only.' : 'No fields captured for this response.'],
  ]) {
    const block = el('div');
    block.append(el('h3',heading), value === undefined ? el('p',fallback,'hint') : el('pre',JSON.stringify(value,null,2)));
    body.append(block);
  }
  area.replaceChildren(title,route,meta,body,el('p','JSON is drawn from the real HTTP exchange. Only selected fields are retained.','hint'));
}
for (const name of ['live','recorded']) $(name).onclick = () => { mode = name; edge = ''; chosen = null; render(); };
$('baseline').onclick = () => { after = data.live.at(-1)?.id ?? 0; edge = ''; chosen = null; render(); };
$('search').oninput = () => { chosen = null; render(); };

async function update(force = false) {
  if (busy || (signInPage && !auth)) return;
  busy = true;
  try {
    const response = await fetch('/api/observations', auth ? { headers: { Authorization: auth }, credentials: 'omit' } : {});
    if (response.status === 401 && signInPage) {
      auth = undefined; $('login-panel').hidden = false; $('dashboard').hidden = true;
      $('login-message').textContent = 'The observer rejected that username or password.';
      return;
    }
    if (!response.ok) throw new Error('Observer unavailable');
    const next = await response.json();
    mode ??= next.proxyEnabled ? 'live' : 'recorded';
    $('login-panel').hidden = true; $('dashboard').hidden = false;
    if (force || !data || next.live.at(-1)?.id !== data.live.at(-1)?.id) {
      if (data && next.live.length === 0) after = 0;
      data = next; render();
    }
  } catch {
    const message = 'Could not load observations. Check the observer connection and try again.';
    $(signInPage && $('dashboard').hidden ? 'login-message' : 'caption').textContent = message;
  } finally { busy = false; }
}
if (signInPage) $('login-panel').hidden = false;
$('login-form').onsubmit = async event => {
  event.preventDefault();
  if (busy) return;
  auth = 'Basic ' + btoa(String.fromCharCode(...new TextEncoder().encode($('username').value + ':' + $('password').value)));
  $('password').value = '';
  $('login-message').textContent = 'Checking…';
  await update(true);
};
update();
setInterval(update,1500);

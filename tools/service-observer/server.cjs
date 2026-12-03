const http = require('node:http');
const fs = require('node:fs');
const path = require('node:path');
const { performance } = require('node:perf_hooks');

const edges = {
  'budget-events': [9011, 'evenement-service', 5001],
  'budget-rooms': [9012, 'salles-service', 5242],
  'budget-providers': [9013, 'prestataires-service', 5002],
  'rooms-auth': [9021, 'auth-service', 5005],
  'rooms-events': [9022, 'evenement-service', 5001],
  'rooms-budget': [9023, 'budget-service', 5004],
  'rooms-guests': [9024, 'invites-service', 5003],
  'providers-auth': [9031, 'auth-service', 5005],
  'providers-events': [9032, 'evenement-service', 5001],
  'providers-budget': [9033, 'budget-service', 5004],
  'guests-events': [9041, 'evenement-service', 5001],
  'guests-rooms': [9042, 'salles-service', 5242],
};
const routePatterns = {
  'budget-events': /^\/api\/evenements\/\d+$/,
  'budget-rooms': /^\/api\/reservations\/evenement\/\d+$/,
  'budget-providers': /^\/api\/contrats-prestataire\/evenement\/\d+$/,
  'rooms-auth': /^\/api\/auth\/me$/,
  'rooms-events': /^\/api\/evenements\/\d+$/,
  'rooms-budget': /^\/api\/budgets\/evenement\/\d+\/reservations-salle\/\d+$/,
  'rooms-guests': /^\/api\/v1\/evenements\/\d+\/occupation$/,
  'providers-auth': /^\/api\/auth\/me$/,
  'providers-events': /^\/api\/evenements\/\d+$/,
  'providers-budget': /^\/api\/budgets\/evenement\/\d+\/contrats-prestataire\/\d+$/,
  'guests-events': /^\/api\/evenements\/\d+$/,
  'guests-rooms': /^\/api\/(salles\/\d+|reservations\/evenement\/\d+)$/,
};
const verifiedRoute = (edge, url) => {
  const pathname = typeof url === 'string' ? url.split('?')[0] : '';
  return routePatterns[edge]?.test(pathname) ? pathname : '(route omitted)';
};
const methods = new Set(['GET', 'PUT']);
const live = [];
let sequence = 0;
const maxRows = 1500;
const push = entry => {
  live.push({ id: ++sequence, ...entry });
  if (live.length > maxRows) live.shift();
};
const financialPath = (edge, method, url) =>
  method === 'PUT' && ['rooms-budget', 'providers-budget'].includes(edge)
  && verifiedRoute(edge, url) !== '(route omitted)';
const readFields = {
  events: ['id', 'statut'],
  rooms: ['id','salleId','evenementId','prix','capacite','statut','budgetVersion','budgetSyncState','budgetApproved'],
  providers: ['id','prestataireId','evenementId','montant','statut','budgetSyncState','budgetSyncVersion'],
  guests: ['evenement_id','places_occupees'],
};
const enumValues = {
  statut: ['PLANIFIE','EN_COURS','EN_ATTENTE','CONFIRMEE','CONFIRME','TERMINE','ANNULE','ANNULEE','PAYEE'],
  budgetSyncState: ['PENDING','BLOCKED','SYNCED'],
  categorie: ['Salle','Prestataire'],
  code: ['RESOURCE_NOT_FOUND','BUDGET_CLOSED','BUDGET_EXCEEDED','INVALID_REQUEST','VALIDATION_ERROR'],
};

// Buffer a small copy while forwarding the original stream untouched.
function sample(stream) {
  let bytes = 0;
  const chunks = [];
  stream.on('data', chunk => {
    bytes += chunk.length;
    if (bytes <= 65536) chunks.push(chunk);
    else chunks.length = 0;
  });
  return () => {
    if (!chunks.length) return null;
    try { return JSON.parse(Buffer.concat(chunks)); } catch { return null; }
  };
}

function safeFields(data, names) {
  if (!data || typeof data !== 'object' || Array.isArray(data)) return undefined;
  const result = {};
  for (const key of names) {
    const value = data[key];
    if (typeof value === 'number' && Number.isFinite(value)) result[key] = value;
    if (enumValues[key]?.includes(value)) result[key] = value;
    if (['budgetApproved','sourceCancelled','sourceMissing'].includes(key) && typeof value === 'boolean') result[key] = value;
    if (['reservationSalleId','contratPrestataireId'].includes(key) && value === null) result[key] = null;
    if (key === 'dateDepense' && typeof value === 'string' && /^\d{4}-\d{2}-\d{2}$/.test(value)) result[key] = value;
  }
  return Object.keys(result).length ? result : undefined;
}

function responsePreview(data, fields, status) {
  if (status >= 400) return safeFields(data?.error ?? data, ['code']);
  if (!fields) return undefined;
  if (Array.isArray(data)) return { items: data.slice(0,20).map(row => safeFields(row,fields) ?? {}), totalItems: data.length };
  return safeFields(data, fields);
}

const hop = new Set(['connection','keep-alive','proxy-authenticate','proxy-authorization','te','trailer','transfer-encoding','upgrade']);
function forwardHeaders(headers) {
  const blocked = new Set([...hop, ...String(headers.connection || '').toLowerCase().split(',').map(v => v.trim())]);
  return Object.fromEntries(Object.entries(headers).filter(([key]) => !blocked.has(key)));
}

function proxy(edge, port, host, targetPort) {
  return http.createServer((req, res) => {
    const start = performance.now(), date = new Date().toISOString();
    const capture = financialPath(edge, req.method, req.url);
    const responseFields = capture
      ? ['id','budgetId','montant','dateDepense','statut','categorie','reservationSalleId','contratPrestataireId','sourceCancelled','sourceMissing']
      : req.method === 'GET' && verifiedRoute(edge,req.url) !== '(route omitted)' ? readFields[edge.split('-')[1]] : undefined;
    const requestBody = capture ? sample(req) : () => null;
    let recorded = false, status, responseBody = () => null;
    function record() {
      if (recorded) return;
      recorded = true;
      push({ edge, date, method: methods.has(req.method) ? req.method : 'OTHER',
        path: verifiedRoute(edge, req.url), status: res.writableFinished ? (status ?? res.statusCode) : null,
        durationMs: Math.round(performance.now() - start),
        request: safeFields(requestBody(), ['montant','dateDepense','statut','version']),
        response: responsePreview(responseBody(), responseFields, status),
      });
    }
    res.on('finish', record);
    res.on('close', record);
    const headers = forwardHeaders(req.headers);
    headers.host = host + ':' + targetPort;
    const upstream = http.request({ hostname: host, port: targetPort, path: req.url, method: req.method, headers }, incoming => {
      status = incoming.statusCode;
      if (responseFields && /application\/json/i.test(incoming.headers['content-type'] ?? '') && !incoming.headers['content-encoding'])
        responseBody = sample(incoming);
      res.writeHead(status, forwardHeaders(incoming.headers));
      incoming.on('error', () => res.destroy());
      incoming.pipe(res);
    });
    upstream.setTimeout(30000, () => upstream.destroy());
    upstream.on('error', () => {
      if (res.headersSent) res.destroy();
      else {
        res.writeHead(502, { 'Content-Type': 'application/json' });
        res.end('{"message":"Observer could not reach the upstream service"}');
      }
    });
    res.on('close', () => { if (!res.writableFinished) upstream.destroy(); });
    req.on('error', () => upstream.destroy());
    req.pipe(upstream);
  }).listen(port, process.env.OBSERVER_PROXY === '1' ? '0.0.0.0' : '127.0.0.1');
}

function replay(file) {
  if (!fs.existsSync(file)) return [];
  return fs.readFileSync(file, 'utf8').split('\n').flatMap((line, i) => {
    let row;
    try { row = JSON.parse(line); } catch { return []; }
    if (!Object.hasOwn(edges, row.edge) || !methods.has(row.method) || !Number.isInteger(row.status)
      || !Number.isFinite(Date.parse(row.date))) return [];
    return [{ id: i + 1, date: new Date(row.date).toISOString(), edge: row.edge, method: row.method,
      path: verifiedRoute(row.edge, row.path), status: row.status,
      durationMs: Number.isFinite(row.durationMs) ? row.durationMs : null,
      injected: row.fault === 'unavailable' || row.fault === 'drop-response' }];
  }).slice(-maxRows);
}

module.exports = { proxy, replay, live, edges };
if (require.main === module) {
const recorded = replay(process.env.OBSERVER_REPLAY || path.resolve(__dirname, '../../docs/tests-integration/evidence/expanded-interservice-trace.jsonl'));
const assets = { '/': ['index.html','text/html'], '/sign-in': ['index.html','text/html'], '/viewer.js': ['viewer.js','text/javascript'], '/style.css': ['style.css','text/css'] };
const proxyEnabled = process.env.OBSERVER_PROXY === '1';
if (proxyEnabled) for (const [edge, args] of Object.entries(edges)) proxy(edge, ...args);
http.createServer((req, res) => {
  res.setHeader('Cache-Control', 'no-store');
  res.setHeader('X-Content-Type-Options', 'nosniff');
  res.setHeader('Content-Security-Policy', "default-src 'self'; frame-ancestors 'none'");
  if (req.method !== 'GET') { res.writeHead(405); return res.end(); }
  if (req.url === '/api/observations') {
    res.setHeader('Content-Type', 'application/json');
    return res.end(JSON.stringify({ edges: Object.keys(edges), proxyEnabled, live, recorded }));
  }
  const asset = Object.hasOwn(assets, req.url) ? assets[req.url] : null;
  if (!asset) { res.writeHead(404); return res.end(); }
  res.setHeader('Content-Type', asset[1] + '; charset=utf-8');
  res.end(fs.readFileSync(path.join(__dirname, asset[0])));
}).listen(Number(process.env.OBSERVER_PORT || 7461), proxyEnabled ? '0.0.0.0' : '127.0.0.1',
  () => console.log('EventFlow observer ready (' + (proxyEnabled ? 'live + replay' : 'replay only') + ')'));
}

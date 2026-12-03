const { test } = require('node:test');
const assert = require('node:assert/strict');
const http = require('node:http');
const { once } = require('node:events');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');
const { proxy, replay, live, edges } = require('./server.cjs');

test('replay accepts configured links without exposing original headers', t => {
  const directory = fs.mkdtempSync(path.join(os.tmpdir(), 'eventflow-observer-test-'));
  const input = path.join(directory, 'trace.jsonl');
  fs.writeFileSync(input, Object.keys(edges).map(edge => JSON.stringify({
    edge, date: '2026-01-01T10:00:00Z', method: 'GET', path: '/unclassified?private=fixture',
    status: 200, hasBearer: true, hasServiceKey: true,
  })).join('\n'));
  t.after(() => { fs.unlinkSync(input); fs.rmdirSync(directory); });
  const rows = replay(input);
  assert.deepEqual([...new Set(rows.map(row => row.edge))].sort(), Object.keys(edges).sort());
  assert.ok(rows.every(row => !('hasBearer' in row) && !('hasServiceKey' in row)));
});

test('live forwarding preserves request and response; observation stores only allowed fields', async t => {
  const stub = http.createServer(async (req, res) => {
    const chunks = [];
    for await (const chunk of req) chunks.push(chunk);
    const data = JSON.parse(Buffer.concat(chunks));
    res.writeHead(200, { 'Content-Type': 'application/json' });
    res.end(JSON.stringify({ montant: data.montant, statut: 'EN_ATTENTE', id: 93,
      commentaire: 'response-secret', credentialsArrived: req.headers['x-service-key'] === 'key-secret' &&
      req.headers.authorization === 'Bearer token-secret' }));
  }).listen(0,'127.0.0.1');
  t.after(() => stub.close());
  await once(stub, 'listening');
  const observer = proxy('rooms-budget', 0, '127.0.0.1', stub.address().port);
  t.after(() => observer.close());
  await once(observer, 'listening');
  const response = await fetch('http://127.0.0.1:' + observer.address().port +
    '/api/budgets/evenement/1/reservations-salle/4?unused=query-secret', {
    method: 'PUT',
    headers: { 'Content-Type':'application/json', Authorization:'Bearer token-secret', 'X-Service-Key':'key-secret' },
    body: JSON.stringify({ montant: 3000, version: 1, statut: 'EN_ATTENTE', description: 'request-secret' }),
  });
  assert.equal(response.status, 200);
  assert.equal((await response.json()).credentialsArrived, true);
  const row = live.at(-1);
  assert.equal(row.path, '/api/budgets/evenement/1/reservations-salle/4');
  assert.deepEqual(row.request, { montant: 3000, statut: 'EN_ATTENTE', version: 1 });
  assert.deepEqual(row.response, { id: 93, montant: 3000, statut: 'EN_ATTENTE' });
  assert.doesNotMatch(JSON.stringify(row), /secret/);
});

test('reservation reads retain summaries while account reads never retain JSON', async t => {
  const stub = http.createServer((req,res) => {
    res.writeHead(200, { 'Content-Type':'application/json' });
    res.end(req.url === '/api/auth/me'
      ? '{"id":1,"email":"private@example.test"}'
      : '[{"id":42,"prix":3000,"nomSalle":"private room","budgetApproved":true,"budgetSyncState":"SYNCED"}]');
  }).listen(0,'127.0.0.1');
  t.after(() => stub.close());
  await once(stub, 'listening');
  for (const [edge, route] of [['budget-rooms','/api/reservations/evenement/1'],['rooms-auth','/api/auth/me']]) {
    const observer = proxy(edge, 0, '127.0.0.1', stub.address().port);
    t.after(() => observer.close());
    await once(observer, 'listening');
    const response = await fetch('http://127.0.0.1:' + observer.address().port + route);
    assert.equal(response.status, 200);
    await response.text();
    assert.deepEqual(live.at(-1).response, edge === 'rooms-auth' ? undefined :
      { items:[{id:42,prix:3000,budgetSyncState:'SYNCED',budgetApproved:true}],totalItems:1 });
  }
});

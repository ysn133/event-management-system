# EventFlow Service Observer

A separate, local-only viewer. EventFlow's app and production configuration are unchanged.

## Open the recorded demo first

From the repository root (Node.js 22):

```sh
node tools/service-observer/server.cjs
```

Open **http://127.0.0.1:7461**. This mode needs no Docker. It replays the local integration campaign's HTTP observations if `docs/tests-integration/evidence/expanded-interservice-trace.jsonl` exists, or if you supply a trace file with `OBSERVER_REPLAY`. Local evidence is not bundled with the tool; without a trace, use live mode below. Recorded rows contain metadata, not JSON bodies.

Click a target in the connection map to filter requests. Select a request to see its metadata and any retained JSON in the inspector. A dash-bordered connection has not been observed in the current view; it is still configured.

## Observe live calls in an isolated demo stack

Do **not** add the overlay on the VPS or run it against the production Compose project. Run it locally with a separate Compose project and database. No app ports or proxy listener ports are published except the local Gateway and viewer. Stop the standalone viewer first so its port is free.

1. Copy `deploy/production.env.example` to `/tmp/eventflow-observer.env` and fill in **local-only** demo secrets and bootstrap credentials. Set `PUBLIC_ORIGIN=http://127.0.0.1:43871`, `GATEWAY_PORT=43871`. Use a different free Gateway port in both values if needed. Do not reuse live credentials.
2. From the repository root:

```sh
docker compose -p eventflow-observer-demo --env-file /tmp/eventflow-observer.env \
  -f compose.production.yaml -f tools/service-observer/compose.yaml up -d --build
```

   If your installation uses `docker-compose`, substitute that executable. The explicit `-p` selects a separate network and database volume. A new database starts without existing business/demo records; create a test event, room, budget, provider and guests before the walkthrough.
3. Open the app at **http://127.0.0.1:43871** and the observer at **http://127.0.0.1:7461**. Select **Live traffic**, then **Start a new live view** just before the action you want to show. Resetting the view only changes the viewer's filter; it does not delete records or change EventFlow data.
4. When finished, run the same Compose command with `down` instead of `up -d --build`. This leaves the isolated database volume intact.

| Action | Calls to look for |
|---|---|
| Create a budget for a prepared event | Budget → Events |
| Create a room reservation | Rooms → Auth / Events / Budget; Budget → Rooms |
| Create or revise a provider contract | Providers → Auth / Events / Budget |
| Open expense reconciliation | Budget → Rooms / Providers |
| Associate an invitee with a room-backed event | Guests → Events / Rooms |
| Try to reduce the capacity of a room used by an event with guests | Rooms → Guests |

## What it captures

The overlay routes each of the twelve outgoing HTTP client links through a dedicated forwarding port. Each port identifies the caller and recipient. The observer forwards the request and response, then keeps method, allowlisted route without its query string, HTTP status and elapsed time. The financial PUTs retain selected fields from the actual request and response. Known reads can expose response summaries (IDs, statuses, capacity and amounts); GET requests here have no JSON body. Auth responses are metadata-only. JSON capture is skipped for oversized or encoded responses; lists show up to 20 entries. It never stores Authorization, service keys, arbitrary text or full request/response bodies. Live rows stay in memory (last 1,500), and are discarded when the observer stops.

This is a **link observer**, not distributed tracing: it does not record the browser's top-level request and cannot prove which calls share a parent. Use a quiet stack and a fresh live view to explain one action. The saved campaign is a fallback for demonstrating all twelve links. The observer adds an extra network hop, so don't use its timings as a production benchmark.

## HTTPS deployment: explicit sign-in form

If the browser's native Basic Auth dialog doesn't appear, there is a separate **`/sign-in`** page. Keep Basic Auth enabled on `/api/observations` (and the existing default location). In the observer's HTTPS vhost only, add this **sibling** location to expose just the static form and its assets:

```nginx
location ~ ^/(sign-in|viewer\.js|style\.css)$ {
    auth_basic off;
    proxy_pass http://127.0.0.1:7461;
    proxy_set_header Host $host;
    proxy_set_header Authorization "";
}
```

The form sends the credentials to the same HTTPS origin in the request Authorization header; NGINX still checks the password before proxying the data endpoint. The form keeps the header in the current page's memory only. A reload requires signing in again. The unauthenticated page has no observation data. After a config test and reload, verify that unauthenticated `/sign-in` returns **200** and unauthenticated `/api/observations` returns **401**. Disable caching on this hostname if a proxy rule overrides the origin's `no-store`.

## Checks

```sh
node --test tools/service-observer/test.cjs
```

import cors from "cors";
import express from "express";
import path from "node:path";
import { fileURLToPath } from "node:url";
import pg from "pg";

const { Pool } = pg;
const __dirname = path.dirname(fileURLToPath(import.meta.url));
const webDist = path.resolve(__dirname, "../web/dist");

const app = express();
app.use(cors({ origin: /^http:\/\/localhost(:\d+)?$/ }));
app.use(express.json());

const connection = {
  host: process.env.PGHOST ?? "localhost",
  port: Number(process.env.PGPORT ?? 5432),
  user: process.env.PGUSER ?? "workshop",
  password: process.env.PGPASSWORD ?? "workshop"
};

const pool = new Pool({
  ...connection,
  database: process.env.PGDATABASE ?? "workshop"
});

const inventoryPool = new Pool({
  ...connection,
  database: process.env.PGINVENTORYDATABASE ?? "workshop_inventory"
});

const tempoUrl = process.env.TEMPO_URL ?? "http://127.0.0.1:3200";
const tempoTimeoutMs = Number(process.env.TEMPO_TIMEOUT_MS ?? 5000);

function fetchTempo(path) {
  return fetch(`${tempoUrl}${path}`, { signal: AbortSignal.timeout(tempoTimeoutMs) });
}

app.get("/api/health", async (_req, res) => {
  const checks = { ordersDb: false, inventoryDb: false, tempo: false };
  try {
    await pool.query("select 1");
    checks.ordersDb = true;
  } catch {
    // reported in the response
  }
  try {
    await inventoryPool.query("select 1");
    checks.inventoryDb = true;
  } catch {
    // reported in the response
  }
  try {
    const tempoHealth = await fetchTempo("/ready");
    checks.tempo = tempoHealth.ok;
  } catch {
    // reported in the response
  }
  const healthy = Object.values(checks).every(Boolean);
  res.status(healthy ? 200 : 503).json({ status: healthy ? "UP" : "DEGRADED", checks });
});

app.get("/api/stock", async (_req, res) => {
  const result = await inventoryPool.query(
    `select coalesce(sum(available_quantity), 0)::int as total,
            count(*)::int as products
       from stock_disponible`
  );
  res.json({
    totalStock: result.rows[0].total,
    products: result.rows[0].products
  });
});

app.get("/api/orders", async (req, res) => {
  const limit = Math.min(100, Math.max(1, Number(req.query.limit ?? 30)));
  const result = await pool.query(
    `select o.id,
            o.customer_email,
            o.status,
            o.created_at,
            (select x.traceparent
               from outbox x
              where x.order_id = o.id
                and x.traceparent is not null
              order by x.id desc
              limit 1) as traceparent
       from orders o
      order by o.id desc
      limit $1`,
    [limit]
  );

  res.json(result.rows.map((row) => ({
    id: Number(row.id),
    customerEmail: row.customer_email,
    status: row.status,
    createdAt: row.created_at,
    hasTrace: Boolean(row.traceparent)
  })));
});

app.get("/api/orders/:id/trace", async (req, res) => {
  const orderId = Number(req.params.id);
  const result = await pool.query(
    `select traceparent
       from outbox
      where order_id = $1
        and traceparent is not null
      order by id desc
      limit 1`,
    [orderId]
  );

  if (result.rowCount === 0) {
    return res.status(404).json({ error: "No trace for this order" });
  }

  const parts = result.rows[0].traceparent.split("-");
  const traceId = parts[1];
  const tempoResponse = await fetchTempo(`/api/traces/${traceId}`);
  if (!tempoResponse.ok) {
    return res.status(404).json({ error: "Trace not found in Tempo" });
  }

  const trace = await tempoResponse.json();
  const spans = [];
  for (const batch of trace.batches ?? []) {
    const serviceAttr = (batch.resource?.attributes ?? []).find((a) => a.key === "service.name");
    const service = serviceAttr?.value?.stringValue ?? "unknown-service";
    for (const scopeSpan of batch.scopeSpans ?? []) {
      for (const span of scopeSpan.spans ?? []) {
        spans.push({
          service,
          name: span.name,
          spanId: span.spanId,
          parentSpanId: span.parentSpanId ?? null,
          startNano: span.startTimeUnixNano,
          endNano: span.endTimeUnixNano
        });
      }
    }
  }

  if (spans.length === 0) {
    return res.status(404).json({ error: "Tempo returned no spans" });
  }

  const minStart = spans.reduce((min, span) => span.startNano < min ? span.startNano : min, spans[0].startNano);
  const maxEnd = spans.reduce((max, span) => span.endNano > max ? span.endNano : max, spans[0].endNano);
  const minBig = BigInt(minStart);
  const maxBig = BigInt(maxEnd);
  const totalMs = Number(maxBig - minBig) / 1e6;

  res.json({
    traceId,
    totalMs,
    spans: spans.map((span) => ({
      service: span.service,
      name: span.name,
      spanId: span.spanId,
      parentSpanId: span.parentSpanId,
      startMs: Number(BigInt(span.startNano) - minBig) / 1e6,
      durationMs: Number(BigInt(span.endNano) - BigInt(span.startNano)) / 1e6
    }))
  });
});

if (process.env.NODE_ENV === "production") {
  app.use(express.static(webDist));
  app.get(/.*/, (_req, res) => res.sendFile(path.join(webDist, "index.html")));
}

const port = Number(process.env.PORT ?? 7070);
app.listen(port, "127.0.0.1", () => {
  console.log(`Observatory API listening on http://127.0.0.1:${port}`);
});

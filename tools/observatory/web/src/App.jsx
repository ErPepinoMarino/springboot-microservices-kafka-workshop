import { useEffect, useRef, useState } from "react";
import {
  Activity,
  Boxes,
  CheckCircle2,
  Clock3,
  Database,
  GitBranch,
  Loader2,
  Package,
  Radio,
  RefreshCw,
  Server,
  ShoppingCart,
  Wifi,
  XCircle
} from "lucide-react";

const statusStyles = {
  DRAFT: "bg-slate-500/20 text-slate-300 border-slate-500/40",
  PENDING: "bg-amber-500/15 text-amber-300 border-amber-500/40",
  CONFIRMED: "bg-emerald-500/15 text-emerald-300 border-emerald-500/40",
  REJECTED: "bg-rose-500/15 text-rose-300 border-rose-500/40",
  CANCELLING: "bg-orange-500/15 text-orange-300 border-orange-500/40",
  CANCELLED: "bg-zinc-500/15 text-zinc-300 border-zinc-500/40",
  CANCELLED_UNNOTIFIED: "bg-zinc-500/15 text-zinc-300 border-zinc-500/40"
};

const serviceStyles = {
  "order-service": "bg-blue-500",
  "inventory-service": "bg-emerald-500"
};

function traceSegments(trace) {
  const names = trace.spans.map((span) => span.name);
  const has = (text) => names.some((name) => name.includes(text));
  const segments = [];

  if (has("outbox.publish") || has("orders.created send") || has("orders.cancelled send")) {
    segments.push("o-k");
  }
  if (has("orders.created process") || has("orders.cancelled process")) {
    segments.push("k-i");
  }
  if (has("inventory.reserved send") || has("inventory.rejected send") || has("inventory.cancelled send")) {
    segments.push("i-k");
  }
  if (has("inventory.reserved process") || has("inventory.rejected process") || has("inventory.cancelled process")) {
    segments.push("k-o");
  }

  return segments.length > 0 ? segments : ["o-k", "k-i", "i-k", "k-o"];
}

function StatusPill({ status }) {
  return (
    <span className={`rounded-full border px-2 py-0.5 text-[10px] font-semibold tracking-wide ${statusStyles[status] ?? statusStyles.DRAFT}`}>
      {status}
    </span>
  );
}

function TraceViewer({ order, trace, loading, error }) {
  if (!order) {
    return (
      <div className="flex h-full min-h-52 flex-col items-center justify-center gap-2 rounded-2xl border border-dashed border-slate-800 p-6 text-center">
        <GitBranch className="text-slate-600" size={26} />
        <p className="text-sm text-slate-400">Select an order to view its journey</p>
        <p className="text-xs text-slate-600">Order → Kafka → Inventory → Order</p>
      </div>
    );
  }

  if (loading) {
    return (
      <div className="flex h-full min-h-52 items-center justify-center gap-2 text-sm text-slate-400">
        <Loader2 className="animate-spin" size={18} /> Loading trace…
      </div>
    );
  }

  if (error || !trace) {
    return (
      <div className="flex h-full min-h-52 flex-col items-center justify-center gap-2 text-center">
        <XCircle className="text-rose-400" size={24} />
        <p className="text-sm text-slate-300">Order #{order.id} has no trace available</p>
        <p className="max-w-sm text-xs text-slate-500">{error ?? "Tempo has no spans for this order."}</p>
      </div>
    );
  }

  const maxTotal = Math.max(trace.totalMs, 1);
  const spanMap = new Map(trace.spans.map((span) => [span.spanId, span]));
  const depthOf = (span) => {
    let depth = 0;
    let current = span;
    while (current.parentSpanId && spanMap.has(current.parentSpanId)) {
      depth += 1;
      current = spanMap.get(current.parentSpanId);
      if (depth > 40) break;
    }
    return depth;
  };

  const ordered = [...trace.spans].sort((a, b) => a.startMs - b.startMs);

  return (
    <div className="flex h-full min-h-0 flex-col rounded-2xl border border-slate-800 bg-slate-900/70 p-4">
      <div className="flex flex-wrap items-center gap-3 border-b border-slate-800 pb-3">
        <GitBranch className="text-sky-400" size={18} />
        <div>
          <h2 className="text-sm font-semibold text-slate-100">Order #{order.id} trace</h2>
          <p className="text-[11px] text-slate-500">
            {trace.traceId} · {trace.spans.length} spans · {trace.totalMs.toFixed(2)} ms
          </p>
        </div>
        <span className="ml-auto rounded-full bg-emerald-500/10 px-2 py-0.5 text-[10px] text-emerald-300">
          Order + Kafka + Inventory
        </span>
      </div>

      <div className="mt-3 min-h-0 flex-1 space-y-1.5 overflow-y-auto pr-1">
        {ordered.map((span) => {
          const left = Math.min(99, Math.max(0, (span.startMs / maxTotal) * 100));
          const width = Math.max(0.8, Math.min(100 - left, (span.durationMs / maxTotal) * 100));
          return (
            <div key={span.spanId} className="grid grid-cols-[minmax(190px,38%)_1fr_72px] items-center gap-2">
              <div className="truncate text-[11px] text-slate-400" style={{ paddingLeft: `${depthOf(span) * 12}px` }}>
                <span className={`mr-1 inline-block h-2 w-2 rounded-full ${serviceStyles[span.service] ?? "bg-slate-500"}`} />
                <span className="text-slate-500">{span.service}</span> {span.name}
              </div>
              <div className="h-2.5 overflow-hidden rounded-full bg-slate-800">
                <div
                  className={`h-full rounded-full ${serviceStyles[span.service] ?? "bg-slate-500"}`}
                  style={{ marginLeft: `${left}%`, width: `${width}%` }}
                />
              </div>
              <div className="text-right text-[10px] text-slate-500">{span.durationMs.toFixed(2)} ms</div>
            </div>
          );
        })}
      </div>
    </div>
  );
}

function OrdersTable({ orders, selectedId, onSelect }) {
  return (
    <div className="flex min-h-0 flex-1 flex-col overflow-hidden rounded-2xl border border-slate-800 bg-slate-900/70">
      <div className="flex shrink-0 items-center gap-2 border-b border-slate-800 px-4 py-2">
        <Activity className="text-sky-400" size={16} />
        <h2 className="text-sm font-semibold text-slate-100">Latest orders</h2>
      </div>
      <div className="min-h-0 flex-1 overflow-auto">
        <table className="w-full min-w-[700px] text-left text-xs">
          <thead className="bg-slate-950/70 text-[10px] uppercase tracking-wider text-slate-500">
            <tr>
              <th className="px-4 py-2">Order</th>
              <th className="px-4 py-2">Customer</th>
              <th className="px-4 py-2">Status</th>
              <th className="px-4 py-2">Created</th>
              <th className="px-4 py-2">Trace</th>
            </tr>
          </thead>
          <tbody>
            {orders.map((order) => (
              <tr
                key={order.id}
                onClick={() => onSelect(order)}
                className={`cursor-pointer border-t border-slate-800/70 transition-colors hover:bg-slate-800/40 ${
                  selectedId === order.id ? "bg-sky-500/10" : ""
                }`}
              >
                <td className="px-4 py-2 font-mono text-slate-300">#{order.id}</td>
                <td className="px-4 py-2 text-slate-400">{order.customerEmail}</td>
                <td className="px-4 py-2"><StatusPill status={order.status} /></td>
                <td className="px-4 py-2 text-slate-500">{new Date(order.createdAt).toLocaleString()}</td>
                <td className="px-4 py-2">
                  {order.hasTrace ? (
                    <span className="inline-flex items-center gap-1 text-sky-300">
                      <GitBranch size={12} /> view
                    </span>
                  ) : (
                    <span className="text-slate-600">—</span>
                  )}
                </td>
              </tr>
            ))}
          </tbody>
        </table>
      </div>
    </div>
  );
}

const flightColors = {
  CONFIRMED: "#34d399",
  REJECTED: "#fb7185",
  CANCELLED: "#a1a1aa",
  CANCELLING: "#fbbf24",
  PENDING: "#fbbf24",
  DRAFT: "#60a5fa"
};

function FlowNode({ title, caption, icon: Icon, color, stock }) {
  return (
    <div className="flex w-36 shrink-0 flex-col items-center justify-center rounded-2xl border border-slate-700/70 bg-slate-950 p-5 text-center">
      <Icon className={`mx-auto ${color}`} size={42} />
      <div className="mt-3 text-base font-semibold text-slate-100">{title}</div>
      <div className="mt-0.5 text-[11px] text-slate-500">{caption}</div>
      {title === "Inventory" && (
        <div className="mt-2 text-xs font-semibold text-emerald-300">Stock: {stock?.totalStock ?? "—"}</div>
      )}
    </div>
  );
}

function FlightDot({ flight, segment, direction }) {
  const index = flight.segments.indexOf(segment);
  if (index < 0) return null;

  return (
    <span
      className={`flight-dot ${direction === "right" ? "dot-right" : "dot-left"}`}
      style={{
        backgroundColor: flightColors[flight.status] ?? "#94a3b8",
        animationDelay: `${flight.delay + index * 1.1}s`
      }}
      title={flight.orderId ? `Order #${flight.orderId}` : "Stock replenishment"}
    >
      <span className="absolute -top-4 left-1/2 -translate-x-1/2 whitespace-nowrap text-[9px] text-slate-300">
        {flight.orderId ? `#${flight.orderId}` : "stock"}
      </span>
    </span>
  );
}

function Track({ segment, direction, flights }) {
  return (
    <div className="relative h-7">
      <div className="absolute inset-x-0 top-1/2 h-px bg-slate-700" />
      <span
        className={`absolute top-1/2 h-0 w-0 -translate-y-1/2 border-y-4 border-y-transparent ${
          direction === "right"
            ? "right-0 border-l-[7px] border-l-sky-400/80"
            : "left-0 border-r-[7px] border-r-sky-400/80"
        }`}
      />
      {flights.map((flight) => (
        <FlightDot key={`${flight.key}-${segment}`} flight={flight} segment={segment} direction={direction} />
      ))}
    </div>
  );
}

function FlowLink({ forward, backward, flights }) {
  return (
    <div className="flex flex-1 flex-col gap-1 px-3">
      <Track segment={forward} direction="right" flights={flights} />
      <Track segment={backward} direction="left" flights={flights} />
    </div>
  );
}

function ServiceNode({ title, caption, icon, color, stock, dbLabel }) {
  return (
    <div className="flex shrink-0 flex-col items-center">
      <FlowNode title={title} caption={caption} icon={icon} color={color} stock={stock} />
      <div className="h-4 w-px border-l border-dashed border-slate-600" />
      <div className="flex w-36 items-center justify-center gap-2 rounded-xl border border-violet-500/30 bg-slate-950 px-3 py-2 text-left">
        <Database size={18} className="text-violet-400" />
        <div>
          <div className="text-xs font-semibold text-slate-200">PostgreSQL</div>
          <div className="text-[10px] text-slate-500">{dbLabel}</div>
        </div>
      </div>
    </div>
  );
}

function ExternalStock({ flights }) {
  return (
    <div className="ml-3 flex shrink-0 items-center gap-1">
      <div className="w-20">
        <Track segment="ext-i" direction="left" flights={flights} />
      </div>
      <div className="rounded-xl border border-emerald-500/30 bg-slate-950 px-3 py-2 text-center">
        <Package size={20} className="mx-auto text-emerald-400" />
        <div className="mt-1 text-[10px] font-semibold text-slate-200">External stock</div>
      </div>
    </div>
  );
}

function FlowDiagram({ flights, stock }) {
  return (
    <section className="flex h-full min-h-0 flex-col justify-center overflow-hidden rounded-2xl border border-slate-800 bg-slate-900 p-4">
      <div className="flex flex-1 items-center">
        <ServiceNode title="Order" caption="receives and persists" icon={ShoppingCart} color="text-blue-300" dbLabel="orders + outbox" />
        <FlowLink forward="o-k" backward="k-o" flights={flights} />
        <FlowNode title="Kafka" caption="orders.created" icon={Radio} color="text-amber-300" />
        <FlowLink forward="k-i" backward="i-k" flights={flights} />
        <ServiceNode title="Inventory" caption="reserves stock" icon={Boxes} color="text-emerald-300" stock={stock} dbLabel="stock + outbox" />
        <ExternalStock flights={flights} />
      </div>
    </section>
  );
}

export default function App() {
  const [orders, setOrders] = useState([]);
  const [limit, setLimit] = useState(30);
  const [selected, setSelected] = useState(null);
  const [trace, setTrace] = useState(null);
  const [traceLoading, setTraceLoading] = useState(false);
  const [traceError, setTraceError] = useState(null);
  const [apiError, setApiError] = useState(null);
  const [updatedAt, setUpdatedAt] = useState(null);
  const [refreshKey, setRefreshKey] = useState(0);
  const [flights, setFlights] = useState([]);
  const [stock, setStock] = useState(null);
  const animatedOrders = useRef(new Set());
  const hydrated = useRef(false);
  const previousStock = useRef(null);
  const flightSequence = useRef(0);
  const nextFlightAt = useRef(0);

  useEffect(() => {
    let active = true;
    async function load() {
      try {
        const response = await fetch(`/api/orders?limit=${limit}`);
        if (!response.ok) throw new Error("Orders API unavailable");
        const data = await response.json();
        if (!active) return;
        setOrders(data);
        setApiError(null);
        setUpdatedAt(new Date());
        setSelected((current) => {
          if (!current) return null;
          return data.find((order) => order.id === current.id) ?? current;
        });

        if (!hydrated.current) {
          data.forEach((order) => animatedOrders.current.add(order.id));
          hydrated.current = true;
        } else {
          const finalStatuses = new Set(["CONFIRMED", "REJECTED", "CANCELLED", "CANCELLED_UNNOTIFIED"]);
          data.forEach(async (order) => {
            if (!finalStatuses.has(order.status) || animatedOrders.current.has(order.id)) return;
            animatedOrders.current.add(order.id);

            let segments = ["o-k", "k-i", "i-k", "k-o"];
            try {
              const traceResponse = await fetch(`/api/orders/${order.id}/trace`);
              if (traceResponse.ok) segments = traceSegments(await traceResponse.json());
            } catch {
              // Fallback animation when the trace is not available yet.
            }
            if (!active) return;

            const key = `${order.id}-${flightSequence.current++}`;
            const now = Date.now();
            const startAt = Math.max(now, nextFlightAt.current);
            const delay = (startAt - now) / 1000;
            // Allow many orders in flight while keeping a small visual gap.
            nextFlightAt.current = startAt + 250;
            setFlights((current) => [...current, {
              key,
              orderId: order.id,
              status: order.status,
              segments,
              delay
            }]);
            setTimeout(() => {
              if (active) setFlights((current) => current.filter((flight) => flight.key !== key));
            }, (delay * 1000) + (segments.length * 1100) + 1500);
          });
        }

        try {
          const stockResponse = await fetch("/api/stock");
          if (stockResponse.ok) {
            const stockData = await stockResponse.json();
            setStock(stockData);
            if (previousStock.current !== null && stockData.totalStock > previousStock.current) {
              const key = `stock-${flightSequence.current++}`;
              const now = Date.now();
              const startAt = Math.max(now, nextFlightAt.current);
              const delay = (startAt - now) / 1000;
              nextFlightAt.current = startAt + 250;
              setFlights((current) => [...current, {
                key,
                orderId: null,
                status: "CONFIRMED",
                segments: ["ext-i"],
                delay
              }]);
              setTimeout(() => {
                if (active) setFlights((current) => current.filter((flight) => flight.key !== key));
              }, (delay * 1000) + 3000);
            }
            previousStock.current = stockData.totalStock;
          }
        } catch {
          // Stock is auxiliary; a failure must not block the order list.
        }
      } catch (error) {
        if (active) setApiError(error.message);
      }
    }
    load();
    const timer = setInterval(load, 3000);
    return () => {
      active = false;
      clearInterval(timer);
    };
  }, [limit, refreshKey]);

  useEffect(() => {
    if (!selected) {
      setTrace(null);
      return;
    }
    let active = true;
    setTraceLoading(true);
    setTraceError(null);
    fetch(`/api/orders/${selected.id}/trace`)
      .then(async (response) => {
        if (!response.ok) {
          const body = await response.json().catch(() => ({}));
          throw new Error(body.error ?? "No trace");
        }
        return response.json();
      })
      .then((data) => { if (active) setTrace(data); })
      .catch((error) => { if (active) { setTrace(null); setTraceError(error.message); } })
      .finally(() => { if (active) setTraceLoading(false); });
    return () => { active = false; };
  }, [selected?.id]);

  return (
    <main className="mx-auto flex min-h-screen max-w-[1600px] flex-col gap-3 px-4 py-4 lg:h-screen lg:overflow-hidden lg:px-6">
      <header className="mb-0 flex shrink-0 flex-col items-center gap-2">
        <div className="text-center">
          <div className="mb-2 flex items-center justify-center gap-2 text-[11px] font-semibold uppercase tracking-[0.2em] text-sky-400">
            <Wifi size={13} /> live observatory
          </div>
          <h1 className="text-2xl font-bold tracking-tight text-white">Kafka + Microservices - Pedagogic vision tool</h1>
          <p className="mt-1 max-w-2xl text-xs text-slate-400">
            The journey of an order through Order, Kafka and Inventory. Select an order to inspect its trace.
          </p>
        </div>
        <div className="flex items-center gap-2 rounded-xl border border-slate-800 bg-slate-900/70 px-3 py-2 text-xs text-slate-400">
          <Server size={14} className="text-emerald-400" />
          <span>{updatedAt ? `Updated ${updatedAt.toLocaleTimeString()}` : "Connecting…"}</span>
          <button
            onClick={() => setRefreshKey((value) => value + 1)}
            className="ml-2 rounded-lg border border-slate-700 p-1.5 text-slate-300 transition hover:border-sky-500 hover:text-white"
            title="Refresh"
          >
            <RefreshCw size={13} />
          </button>
        </div>
      </header>

      {apiError && (
        <div className="mb-0 rounded-xl border border-rose-500/30 bg-rose-500/10 px-4 py-3 text-sm text-rose-300">
          {apiError}. Start the observatory server and its dependencies.
        </div>
      )}

      <div className="min-h-0 flex-[1.15]">
        <FlowDiagram flights={flights} stock={stock} />
      </div>

      <section className="grid min-h-0 flex-1 gap-3 lg:grid-cols-[1.2fr_0.8fr]">
        <TraceViewer order={selected} trace={trace} loading={traceLoading} error={traceError} />
        <div className="h-full min-h-0 overflow-auto rounded-2xl border border-slate-800 bg-slate-900/70 p-4">
          <div className="flex items-center gap-2 border-b border-slate-800 pb-3">
            <Database className="text-violet-400" size={18} />
            <h2 className="text-xl font-bold tracking-tight text-slate-100">Data sources</h2>
          </div>
          <div className="mt-3 text-xs font-semibold leading-relaxed text-sky-200">
            Read-only tool. It does not create orders or change stock.
          </div>
          <div className="mt-3 space-y-3 text-xs text-slate-400">
            <div className="flex items-center gap-2"><Database size={14} className="text-violet-400" /> PostgreSQL: orders and outbox</div>
            <div className="flex items-center gap-2"><Radio size={14} className="text-amber-400" /> Kafka: events between services</div>
            <div className="flex items-center gap-2"><GitBranch size={14} className="text-sky-400" /> Tempo: distributed traces</div>
            <div className="flex items-center gap-2"><Activity size={14} className="text-emerald-400" /> Grafana: metrics and dashboards</div>
          </div>
        </div>
      </section>

      <div className="flex min-h-0 flex-1 flex-col gap-2">
        <div className="flex shrink-0 items-center justify-between">
          <div className="flex items-center gap-2 text-xs text-slate-500">
            <Activity size={13} /> Latest orders
          </div>
          <select
            value={limit}
            onChange={(event) => setLimit(Number(event.target.value))}
            className="rounded-lg border border-slate-800 bg-slate-900 px-2 py-1 text-xs text-slate-300 outline-none focus:border-sky-500"
          >
            <option value={20}>20</option>
            <option value={30}>30</option>
            <option value={50}>50</option>
          </select>
        </div>
        <OrdersTable orders={orders} selectedId={selected?.id} onSelect={setSelected} />
      </div>
    </main>
  );
}

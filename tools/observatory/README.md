# Pedagogic vision tool

Read-only tool to visualize an order journey through Order, Kafka and
Inventory. It is not part of the microservices and does not change data.

> This is a didactic tool added at the end as a vibecoded curiosity. It has
> no automated tests by design; it is not a product feature.

## Run

Terminal 1, API:

```powershell
cd tools/observatory/server
npm install
npm start
```

Terminal 2, UI:

```powershell
cd tools/observatory/web
npm install
npm run dev
```

Open `http://localhost:5173`.

The API listens on `http://127.0.0.1:7070` and uses:

```text
PostgreSQL: localhost:5432 / workshop / workshop
Tempo:      http://127.0.0.1:3200
```

Override with `PGHOST`, `PGPORT`, `PGUSER`, `PGPASSWORD`, `PGDATABASE`,
`TEMPO_URL` and `PORT`.

## What it shows

- orders in each phase: Order, Kafka, Inventory;
- latest 20, 30 or 50 orders;
- order status;
- full trace when an order is selected;
- span duration;
- data sources: PostgreSQL, Kafka, Tempo and Grafana.

## Production build

```powershell
cd tools/observatory/web
npm run build
cd ../server
$env:NODE_ENV="production"
npm start
```

In this mode the server also serves the UI.

## Screenshots

Screenshots for the main README can be stored in `docs/screenshots/` and
referenced from the repository README.

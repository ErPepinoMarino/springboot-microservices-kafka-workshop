# Spring Boot Microservices & Kafka Workshop

## Navegación / Navigation

[Ver en español](#español) | [View in English](#english)

![Pedagogic vision tool](docs/screenshots/pedagogic-vision-tool.jpg)

---

## <a name="español"></a>Español

### Objetivo

Workshop práctico de aprendizaje guiado para desarrollar backend empresarial con Java, Spring Boot, microservicios y Apache Kafka.

### Servicios

| Servicio | Responsabilidad |
|----------|-----------------|
| Order Service | Creación y ciclo de vida de pedidos |
| Inventory Service | Disponibilidad y reservas de stock |

### Qué demuestra

- **71 tests** entre unitarios, integración con Testcontainers y flujos end-to-end de Kafka.
- **Outbox + saga con compensación:** consistencia entre base de datos y Kafka sin eventos huérfanos, incluso si el broker cae a mitad del envío.
- **Resiliencia:** consumidores idempotentes, reintentos con backoff y `<topic>.DLT` cuando el procesamiento falla.
- **Observabilidad real:** métricas Micrometer/Actuator en un dashboard de **14 paneles**, y trazas OpenTelemetry con `traceparent` W3C persistido en el outbox y propagado por cabeceras de Kafka.
- **Despliegue operativo:** Kubernetes con probes, requests/limits y `runAsNonRoot`; escalado de consumidores con rebalanceo automático por consumer group.

### Decisiones de diseño

- **Outbox + Saga:** evitan eventos huérfanos entre la base de datos y Kafka. La publicación es at-least-once y los consumidores son idempotentes; si el relay agota reintentos, deja una fila `FAILED` para revisión.
- **Reintentos y timeouts:** los consumidores reintentan 3 veces con backoff 1s/2s/4s y van a `<topic>.DLT` si no pueden procesar. Los timeouts de Hikari y Kafka están alineados para no declarar un fallo antes de agotar el presupuesto real.
- **Fuera de alcance, a propósito:** circuit breaker, bulkhead, rate limiting y stacks de logs adicionales (Loki, ELK, Datadog, New Relic). No hay llamadas HTTP entre servicios ni evidencia de saturación que los justifiquen, y el flujo asíncrono ya degrada mediante estados (`PENDING`, `CANCELLING`, `CANCELLED_UNNOTIFIED`).

### Tecnologías

![Java 21](https://img.shields.io/badge/Java-21-orange?style=for-the-badge&logo=openjdk)
![Spring Boot 4.1.3](https://img.shields.io/badge/Spring%20Boot-4.1.3-green?style=for-the-badge&logo=spring)
![Maven](https://img.shields.io/badge/Maven-Build-red?style=for-the-badge&logo=apache-maven)
![PostgreSQL](https://img.shields.io/badge/PostgreSQL-DB-blue?style=for-the-badge&logo=postgresql)
![Flyway](https://img.shields.io/badge/Flyway-Migrations-purple?style=for-the-badge)
![Spring Data JPA](https://img.shields.io/badge/Spring%20Data-JPA-lightgrey?style=for-the-badge&logo=spring)
![Spring Security](https://img.shields.io/badge/Spring%20Security-Auth-darkred?style=for-the-badge&logo=spring)
![Apache Kafka](https://img.shields.io/badge/Apache%20Kafka-Events-black?style=for-the-badge&logo=apache-kafka)
![Testcontainers](https://img.shields.io/badge/Testcontainers-Testing-lightblue?style=for-the-badge)
![OpenAPI / Swagger](https://img.shields.io/badge/OpenAPI-Swagger-85EA2D?style=for-the-badge&logo=swagger)
![OpenTelemetry](https://img.shields.io/badge/OpenTelemetry-Tracing-f5a800?style=for-the-badge&logo=opentelemetry)
![Prometheus](https://img.shields.io/badge/Prometheus-Metrics-e6522c?style=for-the-badge&logo=prometheus)
![Grafana](https://img.shields.io/badge/Grafana-Dashboards-f46800?style=for-the-badge&logo=grafana)
![Grafana Tempo](https://img.shields.io/badge/Grafana%20Tempo-Traces-f46800?style=for-the-badge)

### Tests

```powershell
cd modules\order-service
.\mvnw.cmd test
```

```powershell
cd modules\inventory-service
.\mvnw.cmd test
```

Los tests de integración levantan PostgreSQL y Kafka con Testcontainers, así que
necesitan Docker en marcha. Cubren controladores, consumidores, el relay del
outbox y el flujo completo de pedido a inventario.

### Ejecución local

1.  Infraestructura:

    ```powershell
    docker compose up -d
    ```

2.  Order Service, en una terminal:

    ```powershell
    cd modules\order-service
    .\mvnw.cmd spring-boot:run
    ```

3.  Inventory Service, en otra terminal:

    ```powershell
    cd modules\inventory-service
    .\mvnw.cmd spring-boot:run
    ```

Swagger: `http://localhost:8080/swagger-ui.html` y
`http://localhost:8081/swagger-ui.html`. Autenticación básica: `user` /
`password`. El compose crea `workshop` y `workshop_inventory`, y Kafka en
`9092`. Prometheus: `http://localhost:9090`; scrapea
`/actuator/prometheus` con `user` / `password`. Grafana:
`http://localhost:3000`, usuario `admin`, contraseña `admin`; Prometheus
y Tempo están provisionados como datasources. Las credenciales locales
viven en `.env`; `.env.example` es la plantilla versionada. El dashboard
se provisiona desde `docker/grafana/provisioning/dashboards`.

Las trazas se consultan en **Grafana -> Explore -> Tempo**. Para buscar
una petición concreta, usa el `traceId` que aparece en los logs ECS o
busca por `service.name`. Los logs incluyen `requestId` por petición y
`traceId`/`spanId`; el `traceparent` W3C se conserva en el outbox y viaja
por las cabeceras de Kafka, por lo que una petición puede seguirse de
Order a Inventory. En el workshop el muestreo es del 100%; Tempo usa
almacenamiento local.

4.  Tráfico de prueba, con los servicios arrancados:

    ```powershell
    .\scripts\traffic.ps1
    ```

    Por defecto se ejecuta hasta `Ctrl+C`: genera pedidos aleatorios,
    cancela con probabilidad, provoca rechazos, simula entradas/salidas de
    stock y repone cuando el stock llega al mínimo. Los límites se ajustan
    con `-Iterations` (0 = infinito), `-MinDelayMs`, `-MaxDelayMs`,
    `-BurstProbability`, `-CancelProbability`, `-RejectProbability`,
    `-DrainProbability`, `-MinQuantity`, `-MaxQuantity`,
    `-StockLowWatermark`, `-StockHighWatermark`, `-RestockMin` y
    `-RestockMax`.

### Docker y Kubernetes

```powershell
docker build -t workshop/order-service:0.0.2 modules/order-service
docker build -t workshop/inventory-service:0.0.2 modules/inventory-service
docker compose up -d postgres kafka tempo
kubectl apply -f k8s/namespace.yaml
kubectl create secret generic workshop-db -n workshop `
  --from-literal=SPRING_DATASOURCE_USERNAME=workshop `
  --from-literal=SPRING_DATASOURCE_PASSWORD=workshop `
  --dry-run=client -o yaml | kubectl apply -f -
kubectl apply -k k8s
kubectl get pods -n workshop
```

Para acceder desde el host:

```powershell
kubectl port-forward -n workshop svc/order-service 8080:8080
kubectl port-forward -n workshop svc/inventory-service 8081:8081
```

En esta fase las apps corren en Kubernetes y PostgreSQL, Kafka y Tempo
siguen en Compose. Los pods los alcanzan por `host.docker.internal`; Kafka
expone un listener específico en `29093`. El despliegue incluye namespace,
ConfigMap, Secret, Deployments, Services, probes, requests/limits y
`runAsNonRoot`. El escalado se prueba con:

```powershell
kubectl scale deployment/inventory-service -n workshop --replicas=3
```

Las imágenes usan el tag `0.0.2`. Al reconstruirlas, usa un tag nuevo y
actualiza el manifiesto para forzar el rollout.

### OpenShift

Requisitos: Red Hat OpenShift Local (CRC), cuenta de Red Hat y pull secret.
Es un entorno local de un nodo, no producción.

```powershell
crc start -p "$env:USERPROFILE\.crc\pull-secret.txt"
crc oc-env | Invoke-Expression
oc login -u developer -p developer https://api.crc.testing:6443
oc new-project workshop
```

Construir las imágenes dentro de OpenShift:

```powershell
oc new-build --binary --name=order-service --strategy=docker
oc start-build order-service --from-dir=modules/order-service --follow
oc new-build --binary --name=inventory-service --strategy=docker
oc start-build inventory-service --from-dir=modules/inventory-service --follow
oc tag order-service:latest order-service:0.0.2
oc tag inventory-service:latest inventory-service:0.0.2
```

Aplicar los manifiestos:

```powershell
oc create secret generic workshop-db `
  --from-literal=SPRING_DATASOURCE_USERNAME=workshop `
  --from-literal=SPRING_DATASOURCE_PASSWORD=workshop `
  --dry-run=client -o yaml | oc apply -f -
oc apply -k openshift
oc get pods
oc get routes
```

Las Routes publican Order e Inventory. PostgreSQL, Kafka, Tempo, Prometheus
y Grafana siguen en Compose. Los pods alcanzan esas dependencias por
`192.168.1.5`; si cambia la IP del host, actualiza
`openshift/configmap.yaml`. Es una solución de laboratorio: en producción
se usaría DNS, Services de Kubernetes o servicios gestionados.

### CI/CD y demo final

GitHub Actions ejecuta los tests de ambos servicios, construye las imágenes
y las publica en GHCR al hacer push a `master`.

La demo final usa Docker + Kubernetes. Antes de ejecutarla, para CRC y activa
Kubernetes en Docker Desktop:

```powershell
crc stop
```

Después:

```powershell
.\scripts\demo.ps1
```

El script arranca Compose, construye las imágenes, aplica `k8s/`, espera los
rollouts y ejecuta un pedido mostrando sus hitos. Opciones:

```powershell
.\scripts\demo.ps1 -Cancel
.\scripts\demo.ps1 -Traffic
```

`-Traffic` arranca el bucle de fases de tráfico hasta `Ctrl+C`. Para
observar métricas, logs y trazas: Grafana en `http://localhost:3000` y
Prometheus en `http://localhost:9090`.

El visor visual está en `tools/observatory` y muestra el paso por Order,
Kafka e Inventory con la traza completa.

### Pedagogic vision tool

`tools/observatory` es una herramienta separada y de solo lectura: React +
Tailwind para la interfaz y Node/Express para consultar PostgreSQL y Tempo.
No forma parte de los microservicios.

> Herramienta pedagógica de solo lectura, fuera del alcance testeado de los
> servicios. No forma parte del producto.

```powershell
cd tools/observatory/server
npm install
npm start
```

```powershell
cd tools/observatory/web
npm install
npm run dev
```

Abre `http://localhost:5173`. Muestra los pedidos en las fases Order →
Kafka → Inventory, el estado de los últimos pedidos y la traza completa al
seleccionar uno.

### Nota

Este repositorio es un workshop de aprendizaje. El código evoluciona de forma incremental.

---

## <a name="english"></a>English

### Objective

Practical guided-learning workshop to develop enterprise backend with Java, Spring Boot, microservices and Apache Kafka.

### Services

| Service | Responsibility |
|---------|----------------|
| Order Service | Order creation and lifecycle |
| Inventory Service | Stock availability and reservations |

### What this demonstrates

- **71 tests** covering unit, Testcontainers integration and Kafka end-to-end flows.
- **Outbox + compensating saga:** consistency between database and Kafka with no orphan events, even if the broker is down mid-publish.
- **Resilience:** idempotent consumers, retries with backoff and `<topic>.DLT` when processing fails.
- **Real observability:** Micrometer/Actuator metrics in a **14-panel** dashboard, plus OpenTelemetry traces with the W3C `traceparent` persisted in the outbox and propagated through Kafka headers.
- **Operational deployment:** Kubernetes with probes, requests/limits and `runAsNonRoot`; consumer scaling with automatic consumer-group rebalancing.

### Design decisions

- **Outbox + Saga:** prevent orphan events between the database and Kafka. Publishing is at-least-once and consumers are idempotent; if the relay exhausts retries, it leaves a `FAILED` row for review.
- **Retries and timeouts:** consumers retry 3 times with 1s/2s/4s backoff and go to `<topic>.DLT` when processing fails. Hikari and Kafka timeouts are aligned so a failure is not declared before the real budget is exhausted.
- **Deliberately out of scope:** circuit breaker, bulkhead, rate limiting and extra logging stacks (Loki, ELK, Datadog, New Relic). There are no HTTP calls between services and no evidence of saturation to justify them, and the asynchronous flow already degrades through states (`PENDING`, `CANCELLING`, `CANCELLED_UNNOTIFIED`).

### Technologies

![Java 21](https://img.shields.io/badge/Java-21-orange?style=for-the-badge&logo=openjdk)
![Spring Boot 4.1.3](https://img.shields.io/badge/Spring%20Boot-4.1.3-green?style=for-the-badge&logo=spring)
![Maven](https://img.shields.io/badge/Maven-Build-red?style=for-the-badge&logo=apache-maven)
![PostgreSQL](https://img.shields.io/badge/PostgreSQL-DB-blue?style=for-the-badge&logo=postgresql)
![Flyway](https://img.shields.io/badge/Flyway-Migrations-purple?style=for-the-badge)
![Spring Data JPA](https://img.shields.io/badge/Spring%20Data-JPA-lightgrey?style=for-the-badge&logo=spring)
![Spring Security](https://img.shields.io/badge/Spring%20Security-Auth-darkred?style=for-the-badge&logo=spring)
![Apache Kafka](https://img.shields.io/badge/Apache%20Kafka-Events-black?style=for-the-badge&logo=apache-kafka)
![Testcontainers](https://img.shields.io/badge/Testcontainers-Testing-lightblue?style=for-the-badge)
![OpenAPI / Swagger](https://img.shields.io/badge/OpenAPI-Swagger-85EA2D?style=for-the-badge&logo=swagger)
![OpenTelemetry](https://img.shields.io/badge/OpenTelemetry-Tracing-f5a800?style=for-the-badge&logo=opentelemetry)
![Prometheus](https://img.shields.io/badge/Prometheus-Metrics-e6522c?style=for-the-badge&logo=prometheus)
![Grafana](https://img.shields.io/badge/Grafana-Dashboards-f46800?style=for-the-badge&logo=grafana)
![Grafana Tempo](https://img.shields.io/badge/Grafana%20Tempo-Traces-f46800?style=for-the-badge)

### Tests

```powershell
cd modules\order-service
.\mvnw.cmd test
```

```powershell
cd modules\inventory-service
.\mvnw.cmd test
```

Integration tests start PostgreSQL and Kafka with Testcontainers, so Docker must
be running. They cover controllers, consumers, the outbox relay and the full
order-to-inventory flow.

### Running locally

1.  Infrastructure:

    ```powershell
    docker compose up -d
    ```

2.  Order Service, in one terminal:

    ```powershell
    cd modules\order-service
    .\mvnw.cmd spring-boot:run
    ```

3.  Inventory Service, in another terminal:

    ```powershell
    cd modules\inventory-service
    .\mvnw.cmd spring-boot:run
    ```

Swagger: `http://localhost:8080/swagger-ui.html` and
`http://localhost:8081/swagger-ui.html`. Basic auth: `user` / `password`.
Compose creates `workshop` and `workshop_inventory`, and Kafka on `9092`.
Prometheus: `http://localhost:9090`; it scrapes `/actuator/prometheus`
with `user` / `password`. Grafana: `http://localhost:3000`, user `admin`,
password `admin`; Prometheus and Tempo are already provisioned as
datasources. Local credentials live in `.env`; `.env.example` is the
versioned template. The dashboard is provisioned from
`docker/grafana/provisioning/dashboards`.

Traces are explored in **Grafana -> Explore -> Tempo**. To find a
specific request, use the `traceId` printed in ECS logs or search by
`service.name`. Logs include a per-request `requestId` and
`traceId`/`spanId`; the W3C `traceparent` is persisted in the outbox and
propagated through Kafka headers, so a request can be followed from Order
to Inventory. Sampling is 100% in the workshop; Tempo uses local storage.

4.  Test traffic, with the services running:

    ```powershell
    .\scripts\traffic.ps1
    ```

    By default it runs until `Ctrl+C`: it creates random orders, cancels
    with a probability, triggers rejections, simulates stock in/out and
    replenishes when stock reaches the low watermark. Limits are adjusted
    with `-Iterations` (0 = infinite), `-MinDelayMs`, `-MaxDelayMs`,
    `-BurstProbability`, `-CancelProbability`, `-RejectProbability`,
    `-DrainProbability`, `-MinQuantity`, `-MaxQuantity`,
    `-StockLowWatermark`, `-StockHighWatermark`, `-RestockMin` and
    `-RestockMax`.

### Docker and Kubernetes

```powershell
docker build -t workshop/order-service:0.0.2 modules/order-service
docker build -t workshop/inventory-service:0.0.2 modules/inventory-service
docker compose up -d postgres kafka tempo
kubectl apply -f k8s/namespace.yaml
kubectl create secret generic workshop-db -n workshop `
  --from-literal=SPRING_DATASOURCE_USERNAME=workshop `
  --from-literal=SPRING_DATASOURCE_PASSWORD=workshop `
  --dry-run=client -o yaml | kubectl apply -f -
kubectl apply -k k8s
kubectl get pods -n workshop
```

To access from the host:

```powershell
kubectl port-forward -n workshop svc/order-service 8080:8080
kubectl port-forward -n workshop svc/inventory-service 8081:8081
```

At this stage the apps run in Kubernetes while PostgreSQL, Kafka and Tempo
remain in Compose. Pods reach them through `host.docker.internal`; Kafka
exposes a dedicated listener on `29093`. The deployment includes a
namespace, ConfigMap, Secret, Deployments, Services, probes,
requests/limits and `runAsNonRoot`. Consumer scaling is tested with:

```powershell
kubectl scale deployment/inventory-service -n workshop --replicas=3
```

Images use the `0.0.2` tag. Rebuild with a new tag and update the manifest
to force a rollout.

### OpenShift

Requirements: Red Hat OpenShift Local (CRC), a Red Hat account and a pull
secret. It is a single-node local environment, not production.

```powershell
crc start -p "$env:USERPROFILE\.crc\pull-secret.txt"
crc oc-env | Invoke-Expression
oc login -u developer -p developer https://api.crc.testing:6443
oc new-project workshop
```

Build the images inside OpenShift:

```powershell
oc new-build --binary --name=order-service --strategy=docker
oc start-build order-service --from-dir=modules/order-service --follow
oc new-build --binary --name=inventory-service --strategy=docker
oc start-build inventory-service --from-dir=modules/inventory-service --follow
oc tag order-service:latest order-service:0.0.2
oc tag inventory-service:latest inventory-service:0.0.2
```

Apply the manifests:

```powershell
oc create secret generic workshop-db `
  --from-literal=SPRING_DATASOURCE_USERNAME=workshop `
  --from-literal=SPRING_DATASOURCE_PASSWORD=workshop `
  --dry-run=client -o yaml | oc apply -f -
oc apply -k openshift
oc get pods
oc get routes
```

Routes expose Order and Inventory. PostgreSQL, Kafka, Tempo, Prometheus and
Grafana remain in Compose. Pods reach those dependencies through
`192.168.1.5`; if the host IP changes, update `openshift/configmap.yaml`.
This is a local lab setup: production would use DNS, Kubernetes Services or
managed services.

### CI/CD and final demo

GitHub Actions runs both service test suites, builds the images and publishes
them to GHCR on pushes to `master`.

The final demo uses Docker + Kubernetes. Stop CRC first and enable Kubernetes
in Docker Desktop:

```powershell
crc stop
```

Then:

```powershell
.\scripts\demo.ps1
```

The script starts Compose, builds the images, applies `k8s/`, waits for
rollouts and runs an order while printing its milestones. Options:

```powershell
.\scripts\demo.ps1 -Cancel
.\scripts\demo.ps1 -Traffic
```

`-Traffic` starts the looping traffic phases until `Ctrl+C`. Metrics, logs
and traces are available in Grafana at `http://localhost:3000` and
Prometheus at `http://localhost:9090`.

The visual tool in `tools/observatory` shows the Order, Kafka and Inventory
journey with the full trace.

### Pedagogic vision tool

`tools/observatory` is a separate, read-only tool: React + Tailwind for the
UI and Node/Express to query PostgreSQL and Tempo. It is not part of the
microservices.

> This is a read-only pedagogic tool, outside the tested scope of the
> services. It is not part of the product.

```powershell
cd tools/observatory/server
npm install
npm start
```

```powershell
cd tools/observatory/web
npm install
npm run dev
```

Open `http://localhost:5173`. It shows orders across the Order → Kafka →
Inventory phases, the latest order states and the full trace when an order is
selected.

### Note

This repository is a learning workshop. Code evolves incrementally.
# Aionn Shipping Service

Shipping and fulfillment microservice for the Aionn platform, built with Java 21 and Spring Boot 4.1.2. It owns shipments, shipment items, shipment tracking events, reverse pickups for returns, and carrier webhook deduplication. It does not own orders, stock, products, merchant profiles, or user addresses; those stay behind shared contract ports and integration events.

## Architecture

The service exposes REST APIs under `/api/v1/shipping/**` on port `8086` and internal contract RPC endpoints under `/internal/rpc/shipping/**` for other services. State lives in PostgreSQL (`aionn_shipping`) and a Kafka outbox topic; GHN is the shipping carrier integration.

```mermaid
flowchart LR
    Client["Clients via gateway"] --> API["aionn-shipping-service :8086"]
    Carrier["GHN webhooks"] --> API
    Other["Other services"] -->|"/internal/rpc/shipping/**"| API

    API --> App["Application services / shipment orchestrator"]

    App --> PG[("PostgreSQL · aionn_shipping")]
    App --> Kafka["Kafka · aionn.shipping.shipping-events.v1"]
    App --> GHN["GHN carrier API"]
    App --> Catalog["aionn-catalog-service"]
    App --> Inventory["aionn-inventory-service"]
    App --> Ordering["aionn-ordering-service"]
    App --> Identity["aionn-identity-service"]
```

Service map:

- `aionn-shipping-service` (`SERVER_PORT`, default `8086`): REST API for quotes/shipments/labels/webhooks/address validation plus internal contract RPC.
- PostgreSQL database `aionn_shipping` (Flyway `V6.0`): shipments, processed_carrier_webhooks, shipment_events, shipment_items.
- Kafka topic `aionn.shipping.shipping-events.v1`: shipping integration events published through the transactional outbox.
- Inbound contract ports exposed through internal RPC: `ShipmentItemQueryPort`, `ShippingFulfillmentPort` (create/track/cancel shipments for ordering), `WarehouseAddressValidationPort`.
- Outbound contract calls: catalog (`CatalogQueryPort`, `MerchantOwnershipVerifierPort`, `MerchantQueryPort`), inventory (`WarehousePickupQueryPort`), ordering (`OrderQueryPort`, `ReturnLookupPort`), identity (`AddressLookupPort`).
- External provider: GHN carrier API (`GHN_BASE_URL`) for fee quotes, order creation/registration, label generation, cancellation, order detail polling, and webhook updates; Resilience4j retry/circuit breaker wraps carrier calls. A `LocalFallbackCarrierClient` is available only when `shipping.local-fallback.enabled=true` (local development). No integration events are consumed by this service.

## What it does

- **Quotes and parcels:** quote shipping fees from item SKUs and quantities (parcel weights/dimensions come from catalog); consolidation packs items into parcels using those weights up to the 30,000g per-parcel limit.
- **Shipments:** create shipment (per consignment), register with carrier, fetch shipping label URL, cancel shipment (merchant-only; system cancel supported for internal flows), resolve shipment issues, and look up shipment/tracking events (buyer or seller ownership checked).
- **Returns and reverse pickups:** create reverse pickup shipments for approved returns, list reverse pickups for a return; return flow integrates with ordering's `ReturnLookupPort`.
- **Carrier status sync:** GHN webhook endpoint applies carrier status updates after verifying the webhook security policy and deduplicating processed carrier webhook IDs (`processed_carrier_webhooks`). A scheduled poller fetches GHN order details for in-flight shipments and applies the same status transitions, covering missed webhooks.
- **Address validation:** validates that a pickup/recipient address can be resolved and served by the carrier (province/district/ward mapping via GHN).
- **Integration events:** emits shipment lifecycle events consumed by ordering, payment (COD reconciliation), promotion (late-delivery compensation), catalog, and notification services.

## API surface

All REST responses use the shared `ApiResponse<T>` envelope. Protected endpoints require a valid `Authorization: Bearer <access token>`; merchant/admin endpoints enforce role authorities.

| Route group | Purpose |
| --- | --- |
| `/api/v1/shipping/shipments` | Quote, create, register, label, cancel (merchant), resolve issue, get, tracking events, by-order, reverse pickup create/list. |
| `/api/v1/shipping/address` | Validate address resolvable by the carrier. |
| `/api/v1/shipping/webhooks/carrier` | Public carrier webhook (GHN), verified and deduplicated. |
| `/internal/rpc/shipping/**` | Internal contract RPC for ordering/other services; blocked from outside by the gateway. |

## Data and messaging

Flyway `V6.0__init_shipping_schema.sql` creates `shipments`, `processed_carrier_webhooks`, `shipment_events`, and `shipment_items`.

Integration events published to Kafka through the outbox: `ShipmentRegisteredIntegrationEvent` (registration), `ShipmentCancelledIntegrationEvent` (cancellation), `ShipmentDispatchedIntegrationEvent` (`PICKED_UP`), `ShipmentDeliveredIntegrationEvent` (`DELIVERED`), `ShipmentDeliveryFailedIntegrationEvent` (`DELIVERY_FAILED`), and `ShipmentReturnedIntegrationEvent` (`RETURNED`). Transitions `IN_TRANSIT` and `OUT_FOR_DELIVERY` from both webhook and poller paths are recorded in `shipment_events` without publishing an integration event, and reverse pickups for returns do not publish integration events either.

## Background jobs

Scheduled jobs use ShedLock so only one instance runs each task:

| Job | Schedule | Purpose |
| --- | --- | --- |
| Shipment status poller | Fixed delay, default `60000ms`, batch `100` | Fetch GHN detail for active shipments and apply status transitions when webhooks are missed. Controlled by `SHIPPING_STATUS_POLLER_ENABLED`. |

## Configuration

Secrets are supplied through environment variables (local `envs/shipping.env`; Kubernetes `aionn-runtime` plus `aionn-db-shipping`). Never commit real values. In the `prod` profile, `GHN_BASE_URL`, `GHN_API_TOKEN`, `GHN_SHOP_ID`, `GHN_FROM_DISTRICT_ID`, and `GHN_FROM_WARD_CODE` are all required; missing any of them fails startup. Outside `prod`, the service logs a warning and starts with incomplete carrier configuration.

| Variable | Default | Purpose |
| --- | --- | --- |
| `SERVER_PORT` | `8086` | HTTP port. |
| `POSTGRES_HOST`, `POSTGRES_LOCAL_PORT`, `POSTGRES_DB`, `POSTGRES_USER`, `POSTGRES_PASSWORD` | `localhost`, `5432`, `aionn_shipping`, `postgres`, `postgres` | Shipping database connection. |
| `DB_POOL_MAX_SIZE`, `DB_POOL_MIN_IDLE` | `10`, `2` | Hikari pool bounds. |
| `REDIS_HOST`, `REDIS_LOCAL_PORT`, `REDIS_PASSWORD` | `localhost`, `6379`, empty | Standard platform Redis connection. |
| `SPRING_KAFKA_BOOTSTRAP_SERVERS` | unset | Kafka bootstrap servers; enables outbox publishing when set. |
| `EUREKA_CLIENT_ENABLED`, `EUREKA_URL` | `true`, `http://localhost:8761/eureka/` | Eureka discovery in local Compose; Kubernetes disables it and uses Service DNS. |
| `GHN_BASE_URL`, `GHN_API_TOKEN`, `GHN_SHOP_ID` | `https://online-gateway.ghn.vn`, empty, empty | GHN carrier API connection. |
| `GHN_FROM_DISTRICT_ID`, `GHN_FROM_WARD_CODE`, `GHN_FROM_NAME`, `GHN_FROM_PHONE`, `GHN_FROM_ADDRESS`, `GHN_FROM_WARD_NAME`, `GHN_FROM_DISTRICT_NAME`, `GHN_FROM_PROVINCE_NAME` | empty | GHN origin warehouse details; `GHN_FROM_DISTRICT_ID` and `GHN_FROM_WARD_CODE` are required in the `prod` profile. |
| `GHN_SERVICE_ID`, `GHN_SERVICE_TYPE_ID`, `GHN_PAYMENT_TYPE_ID`, `GHN_REQUIRED_NOTE`, `GHN_LABEL_PRINT_URL` | empty, `2`, `2`, `KHONGCHOXEMHANG`, GHN A5 print URL | GHN service defaults and label printing. |
| `GHN_WEBHOOK_SECRET` | empty | Carrier webhook verification secret. Must be configured for webhook delivery; when empty, both verification paths reject every webhook (polling still works). |
| `SHIPPING_DEFAULTS_CURRENCY`, `SHIPPING_DEFAULTS_BASE_WEIGHT_GRAM`, `SHIPPING_DEFAULTS_STEP_WEIGHT_GRAM` | `VND`, `1000`, `500` | Defaults and parcel weight rules. |
| `SHIPPING_STATUS_POLLER_ENABLED`, `..._DELAY_MS`, `..._BATCH` | `true`, `60000`, `100` | Carrier status polling. |
| `OTEL_EXPORTER_OTLP_TRACES_ENDPOINT`, `OTEL_TRACES_SAMPLER_PROBABILITY` | `http://localhost:4318/v1/traces`, `1.0` | OpenTelemetry trace export. |

## Development

Requires Java 21 and a working Docker-compatible container runtime (`ServiceContextSmokeTest` starts PostgreSQL and Redis with Testcontainers). Tests use JUnit 5, Spring slices, and shared test support. The build resolves `com.aionn.platform:shared-*` artifacts from GitHub Packages or `mavenLocal`; set `GITHUB_ACTOR` and `GITHUB_TOKEN` (or Gradle properties `gpr.user`/`gpr.key`) before building a clean checkout, or install the shared artifacts to `mavenLocal`.

```bash
chmod +x ./gradlew
./gradlew test
./gradlew bootRun
./gradlew bootJar
```

Build and run the container image (the Dockerfile copies the already-built boot jar). The example joins the workspace Compose network `aionn_default` (project name `aionn`) so `postgres-shipping`, `redis`, `kafka`, and other service names resolve; start the Compose dependencies first and set the placeholder values locally:

```bash
chmod +x ./gradlew
export POSTGRES_PASSWORD='change-me'
export REDIS_PASSWORD='redis'
export GHN_API_TOKEN='change-me'
export GHN_SHOP_ID='change-me'
./gradlew bootJar
docker build -t aionn-shipping-service .
docker run --rm -p 8086:8086 --network aionn_default \
  -e POSTGRES_HOST=postgres-shipping \
  -e POSTGRES_USER=aionn_shipping_app \
  -e POSTGRES_PASSWORD="$POSTGRES_PASSWORD" \
  -e REDIS_HOST=redis \
  -e REDIS_PASSWORD="$REDIS_PASSWORD" \
  -e EUREKA_URL=http://aionn-discovery:8761/eureka/ \
  -e SPRING_KAFKA_BOOTSTRAP_SERVERS=kafka:9092 \
  -e GHN_API_TOKEN="$GHN_API_TOKEN" \
  -e GHN_SHOP_ID="$GHN_SHOP_ID" \
  aionn-shipping-service
```

In the workspace Docker Compose stack, start it with `infra/scripts/start-local.ps1`; the service connects to `postgres-shipping`, Redis, Eureka, and Kafka, and reads optional overrides from `envs/shipping.env`. Local demo shipments can be seeded with `infra/scripts/seed-demo.ps1`. In Kubernetes, `aionn-infra` runs `aionn-shipping-service` as one Deployment with startup/readiness/liveness probes on `/actuator/health*`.

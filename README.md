# GateKeeper

GateKeeper is a multi-tenant API gateway and management console built with Java 21 and Spring Boot. A platform administrator provisions tenants. Each tenant administrator defines where requests go and which policies apply. The gateway loads the active configuration, enforces those policies, and publishes request outcomes for analytics.

**[Live Management Console](https://mygatekeeper.duckdns.org/)** · **[Public Catalog request](https://mygatekeeper.duckdns.org/catalog-demo/catalog?q=pencil)**

The public Catalog link needs no sign-in. The Management Console requires an account. If the EC2 demo is offline, the walkthrough below shows the same flow and the local setup lets you reproduce it.

## Walkthrough

The console screenshots show the live demo. The request and datastore screenshots show selected output from one synthetic Tomato order and its replay.

<details open>
<summary><strong>1. Sign in to the Management Console</strong></summary>

Platform and tenant administrators use the same sign-in page. Their accounts open different workspaces.

![GateKeeper sign-in page with empty username and password fields](docs/screenshots/01-sign-in.png)

</details>

<details>
<summary><strong>2. Provision and activate Tomato</strong></summary>

The platform administrator creates an organization, assigns its tenant administrator, and changes the organization status to **Active**.

![Platform console showing the active Tomato organization](docs/screenshots/02-platform-tenant.png)

</details>

<details>
<summary><strong>3. Manage tenant routes</strong></summary>

Tomato has 12 demo routes across its menus, restaurants, offers, orders, and delivery checks. Inactive routes remain visible in Management and are excluded from the gateway's active registry.

![Tomato route list in the tenant workspace](docs/screenshots/03-tenant-routes.png)

</details>

<details>
<summary><strong>4. Configure the Order route</strong></summary>

The Order route forwards requests to the Order service, requires a tenant administrator token, and enables idempotency for POSTs. Routes can also define allowed methods, request and response header changes, timeouts, and rate limits.

![Order route editor showing the upstream and route access policy](docs/screenshots/04-order-route-policy.png)

</details>

<details>
<summary><strong>5. Send an order and replay the POST</strong></summary>

The original request creates one order in PostgreSQL. Repeating the request with the same `Idempotency-Key` returns the same `201 Created` response and order ID, with `Idempotency-Replayed: true`.

![Live Gateway results showing the original order, matching replay ID, and one order in the tenant listing](docs/screenshots/05-order-and-replay.png)

</details>

<details>
<summary><strong>6. Inspect the Redis entry</strong></summary>

Redis stores the request fingerprint, completion state, and saved response. The key is scoped to the tenant, route, caller, and idempotency key. Changing the request payload while reusing the same key returns `409 Conflict`.

![Redis evidence showing a completed idempotency entry, its saved order ID, and remaining TTL](docs/screenshots/06-redis-idempotency.png)

</details>

<details>
<summary><strong>7. Follow the Kafka events into Analytics</strong></summary>

The Gateway emits an access event for each request, including replays. Analytics consumes those events, deduplicates by event ID in MongoDB, and exposes tenant-scoped request and replay counts.

![Kafka consumer status, matching MongoDB events, and Analytics totals for the Order route](docs/screenshots/07-kafka-and-analytics.png)

</details>

<details>
<summary><strong>8. Review the audit trail</strong></summary>

Management collects the actor, action, and outcome of tenant and route changes in PostgreSQL. Route version history records configuration changes separately from request analytics.

![Tomato audit history in the Management Console](docs/screenshots/08-audit-history.png)

</details>

## Architecture

```mermaid
flowchart LR
    Browser[Management Console] --> Management[Management Service]
    Client[API client] --> Gateway[Smart Gateway]
    Gateway -->|Loads active routes| Management
    Management -->|Tenants, routes, versions, audit| Postgres[(PostgreSQL / Neon)]
    Management -->|Route changes| Config[Kafka configuration topic]
    Config --> Gateway
    Gateway -->|Rate limits and POST idempotency| Redis[(Redis)]
    Gateway --> Catalog[Catalog Service]
    Gateway --> Order[Order Service]
    Order -->|Tenant-scoped orders| Postgres
    Gateway -->|Access outcomes| Access[Kafka access topic]
    Access --> Analytics[Analytics Service]
    Analytics -->|Events and aggregations| Mongo[(MongoDB)]
```

| Component | Responsibility |
| --- | --- |
| `api-management-service` | Management UI, JWT issuance, tenant provisioning, route configuration, versions, and AOP auditing |
| `smart-gateway-service` | Route matching and forwarding, tenant and role checks, header rules, timeouts, Redis-backed rate limits and idempotency, Kafka event publishing |
| `analytics-service` | Kafka consumption, event ID deduplication in MongoDB, tenant-scoped stats |
| `catalog-service` | Small read-only upstream with list, search, and product lookup |
| `order-service` | Tenant-scoped order creation and listing with durable PostgreSQL storage |

The running demo uses one EC2 instance with Docker Compose and Neon for PostgreSQL. Caddy serves the HTTPS console and read-only Catalog route. Kafka, Redis, and MongoDB run inside the Compose network. A systemd timer updates the Duck DNS record when EC2's public IP changes.

## Run it locally

You need Git, Docker with Compose v2, and a PostgreSQL database reachable from Docker. A Neon database works. Use a database role that can create schemas and tables, and start with a fresh demo schema. The Maven wrappers in each service are available for building outside Docker.

```bash
git clone https://github.com/chirag31-10/gatekeeper.git
cd gatekeeper
cp .env.oracle.example .env.oracle
```

On PowerShell, use `Copy-Item .env.oracle.example .env.oracle` for the last step. Fill the following settings in `.env.oracle` using your own values:

| Variable | What to enter |
| --- | --- |
| `GATEKEEPER_DB_URL` | A JDBC URL such as `jdbc:postgresql://HOST/DATABASE?sslmode=require` for Neon |
| `GATEKEEPER_DB_USER`, `GATEKEEPER_DB_PASSWORD` | Your PostgreSQL role and password |
| `GATEKEEPER_DEMO_SCHEMA` | A new schema name such as `gatekeeper_local` |
| `GATEKEEPER_PLATFORM_ADMIN_PASSWORD_HASH` | A BCrypt hash of your chosen `platform-admin` password |
| `GATEKEEPER_GATEWAY_SERVICE_PASSWORD_HASH`, `GATEKEEPER_GATEWAY_PASSWORD` | A BCrypt hash and its matching plaintext password for the internal `gateway-service` account |
| `GATEKEEPER_JWT_SECRET` | A random signing secret of at least 32 bytes |
| `GATEKEEPER_VM_REDIS_PASSWORD`, `GATEKEEPER_VM_MONGO_ROOT_PASSWORD`, `GATEKEEPER_VM_MONGO_PASSWORD` | A different random hexadecimal string for each service password |

Generate BCrypt hashes interactively with `docker run --rm -it httpd:2.4-alpine htpasswd -nB platform-admin` and the same command for `gateway-service`. Copy the hash after the username and colon. Keep the hash values single-quoted in `.env.oracle` so Compose preserves their literal dollar signs. `openssl rand -hex 32` generates a suitable random value for the JWT and service secrets. Flyway initializes the management and order schemas on startup.

```bash
docker compose --env-file .env.oracle -f compose.oracle.yaml up -d --build
docker compose --env-file .env.oracle -f compose.oracle.yaml ps
```

Open the Management Console at `http://localhost:8081` and sign in as `platform-admin` with the password you chose. Gateway is on `http://localhost:8080` and Analytics is on `http://localhost:8082`. Catalog and Order are reached through the Gateway.

### Reproduce the request flow

1. In Management, create **Catalog Demo** with slug `catalog-demo`, assign a tenant admin, and activate the tenant.
2. Sign in as that tenant admin and create the following active routes.

   | Route ID | Path pattern | Target base URL | Target path prefix | Methods | Policies |
   | --- | --- | --- | --- | --- | --- |
   | `demo-catalog` | `/catalog-demo/catalog/**` | `http://catalog:8083` | `/products` | `GET` | Public |
   | `demo-orders` | `/catalog-demo/orders` | `http://order:8084` | `/orders` | `GET`, `POST` | Require `TENANT_ADMIN`, enable idempotency |

3. Call the Catalog route. It should return the matching item.

   ```bash
   curl 'http://localhost:8080/catalog-demo/catalog?q=pencil'
   ```

4. Use `POST /api/auth/login` on Management to obtain a tenant admin JWT. The endpoint accepts JSON with `username` and `password`. In a Bash shell, save the returned token for the next requests, then send the same order twice with the same key.

   ```bash
   read -rsp 'Tenant JWT: ' TOKEN
   printf '\n'
   KEY="walkthrough-$(date +%s)"
   for attempt in 1 2; do
     curl -i 'http://localhost:8080/catalog-demo/orders' \
       -H "Authorization: Bearer $TOKEN" \
       -H "Idempotency-Key: $KEY" \
       -H 'Content-Type: application/json' \
       --data '{"productId":"pencil","quantity":1}'
   done
   ```

5. Verify that both responses have the same order ID and the second has `Idempotency-Replayed: true`. Call Analytics and review **Audit records** in the tenant workspace.

   ```bash
   curl 'http://localhost:8082/api/analytics/stats?routeId=demo-orders' \
     -H "Authorization: Bearer $TOKEN"
   ```

## Deployment and verification

- **Single VM.** [Compose](compose.oracle.yaml) runs the five application services and their local dependencies. Set `GATEKEEPER_PUBLIC_HOST` and add `--profile public` to the Compose command to enable [Caddy](deploy/oracle/Caddyfile) once the hostname resolves to the VM. The [Duck DNS updater](deploy/oracle/gatekeeper-duckdns) and its systemd units are configured for EC2's instance metadata service.
- **Render.** [The Render Blueprint](render.yaml) supports a separate managed deployment using Neon, MongoDB Atlas, Confluent Cloud, and Render Key Value.
- **Live checks.** Tested tenant and role isolation, route activation, header rules, `429` rate limiting, POST replay and conflict handling, audit outcomes, and Kafka redelivery deduplication. Also verified that orders and Redis replay records survived an EC2 reboot, and that Duck DNS followed a new public IP after an EC2 stop/start.

The 24-hour idempotency window is enforced in Redis. PostgreSQL keeps the order after that window expires. The single-VM demo uses one broker and one instance of each datastore, so its availability follows the VM. Deployments from older commits may have different Flyway checksums for the initial migrations. Use a fresh demo schema when trying this version against an existing database.

# GVW Office

GVW Office is a web-based organization management platform for choir administration: member management, events, reports, a document library, a help center, and a built-in deployment system.

This repository contains three components:

| Directory | Component | Stack |
|---|---|---|
| `frontend/` | Single-page web application | Svelte 5, Vite, TailwindCSS 4 |
| `gvw-backend/` | REST API + business logic | Java 21, Spring Boot 4, CouchDB |
| `gvw-deployment/` | Release orchestration service (build, migrate, deploy) | Go 1.27 |
| `maintenance/` | Static maintenance page served by nginx during deployments | HTML |

## Architecture

```
Browser ──► nginx ──► frontend/ (static SPA, served from frontend/dist)
                └──► /api/* ──► gvw-backend (Spring Boot, context-path /api)
                                      │
                                      ├──► CouchDB (documents, HTTP API)
                                      ├──► SMTP (strato) for mail
                                      └──► gvw-deployment (localhost-only HTTP API)
                                              │
                                              ├──► git clone (GitHub)
                                              ├──► npm / mvnw builds
                                              ├──► CouchDB migrations + backups
                                              ├──► systemctl (gvw-backend.service)
                                              └──► nginx maintenance flag file
```

- **Auth**: JWT bearer tokens (`jjwt`), issued by `AuthController`. Self-service password reset: `AuthService.triggerPasswordReset` emails a reset link with a token (10-minute expiry, rate-limited); `UserService` can trigger the same flow for a user. Emergency admin recovery: `EPWRService` uses a locally generated `EPWRToken` (never emailed, SHA-256 hashed at rest, 30-day expiry) that, when redeemed, sends password-reset links to all admin accounts.
- **Realtime**: SSE endpoint (`SseController` / `SseService`) broadcasting `refresh`/`kill` events to connected clients.
- **Persistence**: CouchDB only — no JPA/SQL (`DataSourceAutoConfiguration` is excluded in `GvwBackendApplication`).
- **PDFs**: Thymeleaf templates rendered to PDF via `openhtmltopdf` (reports).
- **Deployment**: the Java backend calls the localhost-only `gvw-deployment` service, which builds the frontend/backend from a git commit, runs CouchDB document migrations with automatic DB backups, swaps the backend jar via a `BACKEND_JAR=` env file, restarts the systemd service, health-checks `/internal/health`, and rolls back on failure.

## Repository Layout

```
gvw-office/
├── frontend/            # Svelte SPA
│   └── src/
│       ├── api/         # HTTP client wrappers per domain (api*.svelte.js)
│       ├── components/  # Reusable UI components
│       ├── pages/       # Route pages (one dir per route)
│       ├── services/    # Business logic / store-backed services
│       └── stores/      # Svelte 5 runes-based stores
├── gvw-backend/         # Spring Boot service
│   └── src/main/java/com/gvw/gvwbackend/
│       ├── controller/  # REST controllers
│       ├── service/     # Business services
│       ├── model/       # CouchDB document models (+ helper/, deploymentSystem/)
│       ├── dto/         # Request/response DTOs (Jakarta-validated)
│       ├── mapper/      # MapStruct mappers
│       ├── middleware/  # Security / request filters
│       └── util/        # Utilities
├── gvw-deployment/      # Go release orchestrator
│   ├── cmd/server/      # Entrypoint
│   ├── internal/        # api, app, build, migration, deploy, config, utils
│   └── docs/            # Detailed docs (see below)
└── maintenance/         # Static page shown while the maintenance flag exists
```

## Prerequisites

- **Node.js** (recent LTS) + npm — frontend build & tests
- **JDK 21** + Maven wrapper (`./mvnw`) — backend
- **Go 1.27** — deployment service
- **CouchDB** — either via `gvw-backend/docker-compose.yml` (`docker compose up -d`, exposes `localhost:5984`) or an existing instance
- For deployment work only: git access to the GitHub repo, `systemctl`/`nginx` on the target host

## Configuration

### Backend (`gvw-backend`)

Configuration lives in `src/main/resources/application.yaml` and is driven by environment variables:

| Variable | Purpose |
|---|---|
| `GVW_PORT` | Server port (context path is `/api`) |
| `GVW_MAIL_USERNAME` / `GVW_MAIL_PASSWORD` | SMTP credentials (Strato, SSL 465) |
| `GVW_DB_USERNAME` / `GVW_DB_PASSWORD` | CouchDB credentials |
| `GVW_JWT_SECRET` | JWT signing secret |
| `GVW_INTERNAL_API_TOKEN` | Token for `/internal/*` endpoints (used by gvw-deployment) |
| `ALLOWED_ORIGINS` | CORS allowed origins |
| `GVW_DEPLOYMENT_BRANCH` | Git branch for deployments |

### Frontend

`frontend/.env.production` is generated at build time by the deployment pipeline with `VITE_API_URL`. For local dev, create `frontend/.env` / `.env.development` with `VITE_API_URL` pointing at your backend (e.g. `http://localhost:<port>/api`).

### Deployment service (`gvw-deployment`)

Reads `./config.json` from its working directory at startup (gitignored — contains secrets and host paths). See `gvw-deployment/docs/config.md` for the full field reference. 
There is also a [Zenith](https://github.com/RaphaelSchuhmann/zenith) `Taskfile.txt` with the tasks:
- `zenith run "run"` builds and starts gvw-deployment
- `zenith run "test"` runs `go test ./...`

## Running Locally

### 1. Database

```bash
cd gvw-backend
docker compose up -d        # CouchDB on localhost:5984
```

Then initialize the databases, default settings, and admin user with `scripts/dbSetup.py` (located one level above this repository):

```bash
cd ..
export COUCHDB_USERNAME=admin
export COUCHDB_PASSWORD=admin
export GVW_ADMIN_EMAIL=admin@example.com
export GVW_ADMIN_NAME="Admin"
export GVW_ADMIN_PASSWORD=<password>
python3 scripts/dbSetup.py
```

Optional: `COUCHDB_URL` (default `http://127.0.0.1:5984`), `GVW_ADMIN_PHONE`, `GVW_ADMIN_ADDRESS`.

Note: rerunning the script deletes and recreates the `general` document in the `app_settings` database with the default settings, so any customized settings are reset.

### 2. Backend

```bash
cd gvw-backend
export GVW_PORT=8080
export GVW_DB_USERNAME=admin
export GVW_DB_PASSWORD=admin
export GVW_JWT_SECRET=<random-secret>
export GVW_MAIL_USERNAME=<user>
export GVW_MAIL_PASSWORD=<pass>
export GVW_INTERNAL_API_TOKEN=<token>
export ALLOWED_ORIGINS=http://localhost:5173
export GVW_DEPLOYMENT_BRANCH=main
./mvnw spring-boot:run
```

The API is served under `http://localhost:8080/api`. Health check: `GET /api/internal/health` (requires `X-Internal-Auth` header).

### 3. Frontend

```bash
cd frontend
npm install
npm run dev                 # http://localhost:5173 (strict port)
```

Other scripts: `npm run build`, `npm run preview`, `npm test` (vitest), `npm run doctor` (svelte-doctor).

### 4. Deployment service (optional, production-like flows)

Plain Go commands:

```bash
cd gvw-deployment
go build -o bin/gvw-deployment ./cmd/server   # → bin/gvw-deployment
./bin/gvw-deployment                          # needs ./config.json
go test ./...
```

Or via the [Zenith](https://github.com/RaphaelSchuhmann/zenith) task runner (`Taskfile.txt`):

```bash
cd gvw-deployment
zenith run "build"    # clean + go build → bin/gvw-deployment
zenith run "run"      # build + start (needs ./config.json)
zenith run "test"     # go test ./...
```

## Development

- **Backend style**: Spotless with google-java-format runs `check`+`apply` during the Maven build. Tests: `./mvnw test`.
- **Frontend style**: `.prettierrc` at repo root; `svelte-doctor` for Svelte 5 best practices (run infrequently — roughly once a year).
- **Deployment service**: `go test ./...`, `task` targets in `Taskfile.txt`.
- **API contract**: `gvw-deployment/docs/api.md` documents the internal endpoints; the Java↔Go boundary uses `PATCH /internal/deployment/{id}/status` callbacks and `X-Internal-Auth`.

## License

GNU Affero General Public License v3.0 (AGPL-3.0) — see `LICENSE.txt`. Third-party notices in `THIRD_PARTY_NOTICES.md` and `licenses/`.

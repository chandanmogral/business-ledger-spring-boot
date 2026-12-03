# Business Ledger — Web (Phase 1 foundation)

Independent **Next.js** (App Router) + **TypeScript** UI. The Spring API lives at the repository root; this service is a separate Node process and Docker image (future BFF in later phases).

## Toolchain pins

| Component | Version | Reference |
|-----------|---------|-----------|
| **Node.js** | **22.23.5** | [Node.js releases](https://nodejs.org/en/about/previous-releases); `.nvmrc`, `engines`, CI, `Dockerfile` |
| **npm** | **≥ 10.9** | Bundled with Node 22.23.5 (use `npm ci`) |
| **Next.js** | **16.5.0** (Active LTS) | [Support policy](https://nextjs.org/support-policy), [installation](https://nextjs.org/docs/app/getting-started/installation), [standalone output](https://nextjs.org/docs/app/api-reference/config/next-config-js/output) |
| **React** | **19.2.0** | Required by Next 16 |

Select **Node 22.23.5** locally ([nvm](https://github.com/nvm-sh/nvm) `nvm use` in `web/`, [fnm](https://github.com/Schniz/fnm), or Volta). Do not use an unpinned host Node major (for example Node 24) against this project — you will see `engines` warnings and mismatched lockfile behavior.

## Dependency audit (CI)

`npm run audit:ci` runs `npm audit --audit-level=high` and **fails on high or critical** advisories. **Moderate** advisories are reported in `npm audit` output but do not fail CI; triage them when npm documents a non-breaking fix (we do not run `npm audit fix --force`).

If `registry.npmjs.org` is unreachable, the audit step fails the workflow until the registry is available again (no silent skip).

## Folder boundaries

| Path | Purpose |
|------|---------|
| `src/app/` | Route entries, layouts, health route |
| `src/features/` | Future domain features (empty in Phase 1) |
| `src/components/` | Shared shell and UI primitives |
| `src/lib/client/` | Browser-only helpers (Phase 2+) |
| `src/lib/server/` | Server/BFF helpers (Phase 2+) |
| `src/styles/` | Global CSS, design tokens |
| `scripts/` | Cross-platform tooling (standalone production launcher) |

Phase 1 includes **no** API calls, authentication, passkeys, BFF proxy routes, or financial workflows.

## Commands (web only)

From `web/` with **Node 22.23.5**:

```bash
node --version    # expect v22.23.5
npm --version
npm ci
npm run audit:ci  # optional locally; required in CI
```

### Development

```bash
npm run dev       # Next dev server → http://localhost:3000
npm run lint
npm run typecheck
```

### Production-mode verification (host)

This project sets `output: "standalone"`. **Do not use `next start`** — it targets the non-standalone layout and is not the supported production path.

```bash
npm run build
npm run start     # node scripts/start-standalone.mjs
```

`start` copies `public/` and `.next/static` into `.next/standalone/` (same layout as the Docker image), then runs the traced `server.js`.

Override bind/port with `PORT` and `BIND_HOST` (defaults `3000` and `0.0.0.0`). Do not rely on `HOSTNAME` — Docker sets it to the container id.

Verify:

- Home: `http://127.0.0.1:3000/`
- Health: `http://127.0.0.1:3000/api/health`

## Local stack (API + database + web)

From the **repository root** (see root `README.md`):

```bash
docker compose up --build
```

- Web: `http://127.0.0.1:3000` (override host port with `WEB_PORT`)
- API: `http://127.0.0.1:8080`

The web container runs the standalone `server.js` image entrypoint; it does not connect to PostgreSQL.

Compose is **local development orchestration only**, not a production HA design.

## Phase 1 scope vs later phases

**Delivered:** responsive shell, Ledger-aligned design tokens, health endpoint, standalone production image, CI lint/typecheck/build/audit.

**Not yet:** BFF session, passkey login, business scope, ledger data, reports, exports, automated tests (Phase 8 per roadmap).
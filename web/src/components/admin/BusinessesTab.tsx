"use client";

import { useEffect, useState } from "react";
import type { ScopeSelection } from "@/lib/access-context-shared";
import { adminWriteJson } from "@/lib/client/admin-fetch";
import {
  beginPendingAdminCreate,
  clearPendingAdminCreate,
  isAmbiguousAdminStatus,
  loadPendingAdminCreate,
  type AdminCreateOperation,
  type PendingAdminCreate,
} from "@/lib/client/admin-create-attempt";
import { ledgerPurposeTag, type LedgerDirection } from "@/lib/financial/ledger-purpose";
import type { AdminBusiness, AdminLedger, Notify } from "./admin-types";
import styles from "./Admin.module.css";

type CreateContext = { sessionId: string | null; organizationId: string; scope: ScopeSelection };

/**
 * Sends an admin create with a stable idempotency key. When the outcome is unknown (no answer from the
 * server) the attempt is kept so the next press resends the same request instead of creating a duplicate.
 */
async function idempotentCreate(
  ctx: CreateContext,
  operation: AdminCreateOperation,
  path: string,
  body: Record<string, unknown>,
  pending: PendingAdminCreate | null,
): Promise<{ ok: true } | { ok: false; status: number; pending: PendingAdminCreate | null }> {
  if (!ctx.sessionId) return { ok: false, status: 401, pending: null };
  const attempt =
    pending ??
    beginPendingAdminCreate(window.sessionStorage, ctx.sessionId, {
      operation,
      organizationId: ctx.organizationId,
      idempotencyKey: crypto.randomUUID(),
      body,
    });
  const result = await adminWriteJson(path, ctx.scope, "POST", attempt.body, { idempotencyKey: attempt.idempotencyKey });
  if (result.ok || !isAmbiguousAdminStatus(result.status)) {
    clearPendingAdminCreate(window.sessionStorage, ctx.sessionId, operation, ctx.organizationId);
  }
  if (result.ok) return { ok: true };
  return { ok: false, status: result.status, pending: isAmbiguousAdminStatus(result.status) ? attempt : null };
}

const NO_ANSWER = "No answer from the server. Press the button again; it will not create a duplicate.";

export function BusinessesTab(props: {
  businesses: AdminBusiness[];
  ledgers: AdminLedger[];
  canCreateBusiness: boolean;
  canArchive: boolean;
  sessionId: string | null;
  organizationId: string;
  scope: ScopeSelection;
  notify: Notify;
  onChanged: (options?: { refreshScope?: boolean }) => void;
}) {
  const ctx: CreateContext = { sessionId: props.sessionId, organizationId: props.organizationId, scope: props.scope };
  const [newName, setNewName] = useState("");
  const [businessPending, setBusinessPending] = useState<PendingAdminCreate | null>(null);
  const [ledgerPending, setLedgerPending] = useState<PendingAdminCreate | null>(null);
  const [busy, setBusy] = useState(false);

  useEffect(() => {
    if (!props.sessionId) return;
    const business = loadPendingAdminCreate(window.sessionStorage, props.sessionId, "CREATE_BUSINESS", props.organizationId);
    const ledger = loadPendingAdminCreate(window.sessionStorage, props.sessionId, "CREATE_LEDGER", props.organizationId);
    // eslint-disable-next-line react-hooks/set-state-in-effect -- restore an unresolved create after a reload
    setBusinessPending(business);
    setLedgerPending(ledger);
    if (business && typeof business.body.name === "string") setNewName(business.body.name);
  }, [props.organizationId, props.sessionId]);

  const active = props.businesses.filter((b) => b.status === "ACTIVE");
  const archived = props.businesses.filter((b) => b.status !== "ACTIVE");

  async function createBusiness() {
    const name = newName.trim();
    if (!name && !businessPending) return;
    setBusy(true);
    const result = await idempotentCreate(ctx, "CREATE_BUSINESS", "/api/bff/admin/businesses", { name }, businessPending);
    setBusy(false);
    if (!result.ok) {
      setBusinessPending(result.pending);
      props.notify(result.pending ? NO_ANSWER : "Could not create the business.", "error");
      return;
    }
    setBusinessPending(null);
    setNewName("");
    props.notify(`Business “${name || String(businessPending?.body.name ?? "")}” created.`);
    props.onChanged({ refreshScope: true });
  }

  return (
    <section className={styles.section} aria-label="Businesses and ledgers">
      {props.canCreateBusiness ? (
        <form
          className={styles.toolbar}
          onSubmit={(event) => {
            event.preventDefault();
            void createBusiness();
          }}
        >
          <input
            className={`${styles.input} ${styles.search}`}
            placeholder="New business name"
            aria-label="New business name"
            value={newName}
            disabled={businessPending != null}
            onChange={(event) => setNewName(event.target.value)}
          />
          <button type="submit" className={styles.primary} disabled={busy || (!newName.trim() && !businessPending)}>
            {businessPending ? "Retry add business" : "+ Add business"}
          </button>
          {businessPending ? (
            <button
              type="button"
              className={styles.ghost}
              onClick={() => {
                if (props.sessionId) {
                  clearPendingAdminCreate(window.sessionStorage, props.sessionId, "CREATE_BUSINESS", props.organizationId);
                }
                setBusinessPending(null);
              }}
            >
              Start over
            </button>
          ) : null}
        </form>
      ) : null}

      {active.length === 0 ? (
        <div className={`${styles.tableWrap} ${styles.empty}`}>
          <strong>No businesses yet</strong>
          <span>{props.canCreateBusiness ? "Add your first business above." : "You do not manage any business."}</span>
        </div>
      ) : (
        <div className={styles.bizList}>
          {active.map((business) => (
            <BusinessCard
              // Remount when an unresolved ledger create is restored so the form shows its saved values.
              key={`${business.businessId}:${ledgerPending?.body.businessId === business.businessId ? ledgerPending.idempotencyKey : ""}`}
              business={business}
              ledgers={props.ledgers.filter((ledger) => ledger.businessId === business.businessId)}
              canArchive={props.canArchive}
              ctx={ctx}
              ledgerPending={ledgerPending?.body.businessId === business.businessId ? ledgerPending : null}
              setLedgerPending={setLedgerPending}
              notify={props.notify}
              onChanged={props.onChanged}
            />
          ))}
        </div>
      )}

      {archived.length ? (
        <details className={styles.archived}>
          <summary>Archived businesses ({archived.length})</summary>
          <ul>
            {archived.map((business) => (
              <li key={business.businessId}>{business.name}</li>
            ))}
          </ul>
        </details>
      ) : null}
    </section>
  );
}

function BusinessCard(props: {
  business: AdminBusiness;
  ledgers: AdminLedger[];
  canArchive: boolean;
  ctx: CreateContext;
  ledgerPending: PendingAdminCreate | null;
  setLedgerPending: (pending: PendingAdminCreate | null) => void;
  notify: Notify;
  onChanged: (options?: { refreshScope?: boolean }) => void;
}) {
  const { business, ctx, ledgerPending } = props;
  const [renaming, setRenaming] = useState(false);
  const [name, setName] = useState(business.name);
  const [adding, setAdding] = useState(ledgerPending != null);
  const [ledgerName, setLedgerName] = useState(
    typeof ledgerPending?.body.displayName === "string" ? ledgerPending.body.displayName : "",
  );
  const [direction, setDirection] = useState<LedgerDirection | null>(
    ledgerPending?.body.direction === "RECEIVABLE" || ledgerPending?.body.direction === "PAYABLE"
      ? ledgerPending.body.direction
      : null,
  );
  const [busy, setBusy] = useState(false);

  async function rename() {
    const next = name.trim();
    if (!next || next === business.name) {
      setRenaming(false);
      setName(business.name);
      return;
    }
    setBusy(true);
    const result = await adminWriteJson(`/api/bff/admin/businesses/${business.businessId}`, ctx.scope, "PATCH", { name: next });
    setBusy(false);
    if (!result.ok) {
      props.notify("Could not rename the business.", "error");
      return;
    }
    setRenaming(false);
    props.notify(`Renamed to “${next}”.`);
    props.onChanged({ refreshScope: true });
  }

  async function archive() {
    const ok = window.confirm(
      `Archive “${business.name}”? Its ledgers and history stay available, but everyone assigned loses access.`,
    );
    if (!ok) return;
    setBusy(true);
    const result = await adminWriteJson(`/api/bff/admin/businesses/${business.businessId}`, ctx.scope, "PATCH", {
      archive: true,
      archiveReason: "Archived in administration",
    });
    setBusy(false);
    if (!result.ok) {
      props.notify("Could not archive the business.", "error");
      return;
    }
    props.notify(`“${business.name}” archived.`);
    props.onChanged({ refreshScope: true });
  }

  async function addLedger() {
    if (!ledgerPending && (!ledgerName.trim() || !direction)) {
      props.notify("Give the ledger a name and choose who it tracks.", "error");
      return;
    }
    setBusy(true);
    const result = await idempotentCreate(
      ctx,
      "CREATE_LEDGER",
      "/api/bff/admin/ledgers",
      { businessId: business.businessId, displayName: ledgerName.trim(), direction },
      ledgerPending,
    );
    setBusy(false);
    if (!result.ok) {
      props.setLedgerPending(result.pending);
      props.notify(result.pending ? NO_ANSWER : "Could not add the ledger.", "error");
      return;
    }
    props.setLedgerPending(null);
    props.notify(`Ledger “${ledgerName.trim()}” added to ${business.name}.`);
    setLedgerName("");
    setDirection(null);
    setAdding(false);
    props.onChanged();
  }

  return (
    <article className={styles.bizCard}>
      <div className={styles.bizHead}>
        {renaming ? (
          <form
            className={styles.toolbar}
            style={{ flex: "1 1 auto" }}
            onSubmit={(event) => {
              event.preventDefault();
              void rename();
            }}
          >
            <input
              className={styles.input}
              aria-label="Business name"
              value={name}
              autoFocus
              onChange={(event) => setName(event.target.value)}
            />
            <button type="submit" className={styles.primary} disabled={busy}>
              Save
            </button>
            <button
              type="button"
              className={styles.ghost}
              onClick={() => {
                setRenaming(false);
                setName(business.name);
              }}
            >
              Cancel
            </button>
          </form>
        ) : (
          <>
            <h3>{business.name}</h3>
            <span className={styles.muted}>
              {props.ledgers.length} {props.ledgers.length === 1 ? "ledger" : "ledgers"}
            </span>
            <button type="button" className={styles.ghost} onClick={() => setRenaming(true)}>
              Rename
            </button>
            {props.canArchive ? (
              <button type="button" className={styles.danger} disabled={busy} onClick={() => void archive()}>
                Archive
              </button>
            ) : null}
          </>
        )}
      </div>

      {props.ledgers.length ? (
        <ul className={styles.ledgerRows}>
          {props.ledgers.map((ledger) => (
            <li key={ledger.id}>
              <span>{ledger.displayName}</span>
              <span
                className={`${styles.badge} ${ledger.direction === "PAYABLE" ? styles.badgeSupplier : styles.badgeCustomer}`}
              >
                {ledgerPurposeTag(ledger.direction)}
              </span>
            </li>
          ))}
        </ul>
      ) : (
        <p className={styles.noLedgers}>No ledgers yet.</p>
      )}

      {adding ? (
        <form
          className={styles.addLedger}
          onSubmit={(event) => {
            event.preventDefault();
            void addLedger();
          }}
        >
          <input
            className={styles.input}
            placeholder="Ledger name, e.g. Retail customers"
            aria-label="Ledger name"
            value={ledgerName}
            autoFocus
            disabled={ledgerPending != null}
            onChange={(event) => setLedgerName(event.target.value)}
          />
          <div className={styles.segmented} role="group" aria-label="Who this ledger tracks">
            <button
              type="button"
              aria-pressed={direction === "RECEIVABLE"}
              disabled={ledgerPending != null}
              title="Customers owe you: invoices raise the balance, receipts lower it"
              onClick={() => setDirection("RECEIVABLE")}
            >
              Customers owe us
            </button>
            <button
              type="button"
              aria-pressed={direction === "PAYABLE"}
              disabled={ledgerPending != null}
              title="You owe suppliers: bills raise the balance, payments lower it"
              onClick={() => setDirection("PAYABLE")}
            >
              We owe suppliers
            </button>
          </div>
          <button type="submit" className={styles.primary} disabled={busy}>
            {ledgerPending ? "Retry" : "Add"}
          </button>
          <button
            type="button"
            className={styles.ghost}
            onClick={() => {
              if (ledgerPending && ctx.sessionId) {
                clearPendingAdminCreate(window.sessionStorage, ctx.sessionId, "CREATE_LEDGER", ctx.organizationId);
                props.setLedgerPending(null);
              }
              setAdding(false);
              setLedgerName("");
              setDirection(null);
            }}
          >
            Cancel
          </button>
        </form>
      ) : (
        <div className={styles.addLedger}>
          <button type="button" className={styles.ghost} onClick={() => setAdding(true)}>
            + Add ledger
          </button>
        </div>
      )}
    </article>
  );
}

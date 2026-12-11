"use client";

import { FormEvent, useEffect, useMemo, useRef, useState } from "react";
import type { ScopeSelection } from "@/lib/access-context-shared";
import { accessProblems, planAccessChanges, toEditable, type AccessChange } from "@/lib/admin/access-diff";
import {
  clearProvisionAttempt,
  omitSecretFields,
  parseProvisionUser,
  saveProvisionAttempt,
  type ProvisionAssignment,
} from "@/lib/admin/provision-user";
import { adminWriteJson } from "@/lib/client/admin-fetch";
import { isAmbiguousAdminStatus } from "@/lib/client/admin-create-attempt";
import { AccessEditor } from "./AccessEditor";
import type { AdminBusiness, AdminLedger, AdminUser, Notify } from "./admin-types";
import styles from "./Admin.module.css";

const EMPTY_FIELDS = {
  firstName: "",
  lastName: "",
  email: "",
  phonePrimary: "",
  phoneSecondary: "",
  addressLine1: "",
  addressLine2: "",
  city: "",
  stateRegion: "",
  postalCode: "",
  username: "",
  password: "",
  confirmPassword: "",
};

type Fields = typeof EMPTY_FIELDS;

export type UserPanelProps = {
  mode: "create" | "edit";
  user?: AdminUser;
  businesses: AdminBusiness[];
  ledgers: AdminLedger[];
  manageableBusinessIds: Set<string>;
  isOrgAdmin: boolean;
  organizationId: string;
  organizationSlug: string;
  sessionId: string | null;
  scope: ScopeSelection;
  onClose: () => void;
  onSaved: () => void;
  notify: Notify;
};

export function UserPanel(props: UserPanelProps) {
  const { mode, user, onClose } = props;
  const [fields, setFields] = useState<Fields>(EMPTY_FIELDS);
  const [access, setAccess] = useState<Record<string, ProvisionAssignment>>(() =>
    Object.fromEntries((user?.assignments ?? []).map((row) => [row.businessId, toEditable(row)])),
  );
  const [error, setError] = useState<string | null>(null);
  const [saving, setSaving] = useState(false);
  const createKey = useRef<string>("");

  useEffect(() => {
    function onKey(event: KeyboardEvent) {
      if (event.key === "Escape") onClose();
    }
    window.addEventListener("keydown", onKey);
    return () => window.removeEventListener("keydown", onKey);
  }, [onClose]);

  const isOrgAdminUser = user?.orgRole === "ORG_ADMIN";
  const changes = useMemo<AccessChange[]>(
    () => (user ? planAccessChanges(user.assignments, access, props.manageableBusinessIds) : []),
    [access, props.manageableBusinessIds, user],
  );

  function setField(name: keyof Fields, value: string) {
    setFields((current) => ({ ...current, [name]: value }));
  }

  async function create() {
    const parsed = parseProvisionUser({ ...fields, assignments: Object.values(access) });
    if (!parsed.ok) {
      setError(parsed.error);
      return;
    }
    if (!props.sessionId) {
      setError("Your session is still loading. Try again in a moment.");
      return;
    }
    createKey.current ||= crypto.randomUUID();
    saveProvisionAttempt(
      window.sessionStorage,
      props.sessionId,
      props.organizationId,
      createKey.current,
      omitSecretFields(parsed.body),
    );
    const response = await adminWriteJson<{ username: string }>("/api/bff/admin/users", props.scope, "POST", parsed.body, {
      idempotencyKey: createKey.current,
    });
    if (!response.ok) {
      if (!isAmbiguousAdminStatus(response.status)) {
        // The server did not keep this request, so the next attempt starts fresh.
        createKey.current = "";
        clearProvisionAttempt(window.sessionStorage, props.sessionId, props.organizationId);
      }
      setError(
        isAmbiguousAdminStatus(response.status)
          ? "No answer from the server. Press Create user again; it will not create a duplicate."
          : response.status === 400
            ? "The user was not created. The username or email may already be in use."
            : response.status === 403
              ? "You do not have permission to create users."
              : "The user was not created. Try again.",
      );
      return;
    }
    clearProvisionAttempt(window.sessionStorage, props.sessionId, props.organizationId);
    props.notify(
      `Created ${parsed.body.firstName} ${parsed.body.lastName}. They sign in with organization “${props.organizationSlug}” and username “${response.data.username}”. Share the password securely; it is not shown again.`,
    );
    props.onSaved();
  }

  async function saveAccess() {
    if (!user) return;
    const problems = accessProblems(access);
    if (problems.length) {
      setError(problems[0]);
      return;
    }
    for (const change of changes) {
      const base = `/api/bff/admin/businesses/${change.businessId}/assignments`;
      const result =
        change.kind === "assign"
          ? await adminWriteJson(base, props.scope, "POST", { userId: user.userId, businessRole: change.role })
          : change.kind === "changeRole"
            ? await adminWriteJson(`${base}/${user.userId}`, props.scope, "PATCH", { businessRole: change.role })
            : change.kind === "revoke"
              ? await adminWriteJson(`${base}/${user.userId}/revoke`, props.scope, "POST", {
                  reason: "Removed in administration",
                })
              : await adminWriteJson(
                  `/api/bff/admin/users/${user.userId}/assignments/${change.businessId}/ledgers`,
                  props.scope,
                  "PUT",
                  change.allLedgers ? { allLedgers: true } : { ledgerIds: change.ledgerIds },
                  { idempotencyKey: crypto.randomUUID() },
                );
      if (!result.ok) {
        const name = props.businesses.find((b) => b.businessId === change.businessId)?.name ?? "a business";
        // Close and reload so the table shows exactly what was saved before the failure.
        props.notify(
          result.status === 403
            ? `You are not allowed to change ${user.displayName}'s access to ${name}. Any earlier changes were saved.`
            : `Could not save ${user.displayName}'s access to ${name}. Any earlier changes were saved; open the user to check.`,
          "error",
        );
        props.onSaved();
        return;
      }
    }
    props.notify(`Access updated for ${user.displayName}.`);
    props.onSaved();
  }

  async function onSubmit(event: FormEvent) {
    event.preventDefault();
    if (saving) return;
    setSaving(true);
    setError(null);
    try {
      await (mode === "create" ? create() : saveAccess());
    } finally {
      setSaving(false);
    }
  }

  const title = mode === "create" ? "Add user" : (user?.displayName ?? "User");

  return (
    <div className={styles.backdrop} onMouseDown={(event) => event.target === event.currentTarget && onClose()}>
      <form
        className={styles.panel}
        role="dialog"
        aria-modal="true"
        aria-labelledby="user-panel-title"
        onSubmit={(event) => void onSubmit(event)}
      >
        <header className={styles.panelHeader}>
          <div>
            <h2 id="user-panel-title">{title}</h2>
            {mode === "edit" && user ? (
              <span className={styles.muted}>
                {user.username ? `@${user.username} · ` : ""}
                {user.loginEmail}
              </span>
            ) : null}
          </div>
          <button type="button" className={styles.dismiss} aria-label="Close" onClick={onClose}>
            ×
          </button>
        </header>

        <div className={styles.panelBody}>
          {mode === "create" ? (
            <>
              <section className={styles.section}>
                <h3>Profile</h3>
                <div className={styles.grid2}>
                  <Field label="First name" value={fields.firstName} onChange={(v) => setField("firstName", v)} autoFocus />
                  <Field label="Last name" value={fields.lastName} onChange={(v) => setField("lastName", v)} />
                  <Field label="Email" type="email" value={fields.email} onChange={(v) => setField("email", v)} />
                  <Field label="Phone" type="tel" value={fields.phonePrimary} onChange={(v) => setField("phonePrimary", v)} />
                  <Field label="Address" wide value={fields.addressLine1} onChange={(v) => setField("addressLine1", v)} />
                  <Field label="Address line 2 (optional)" wide value={fields.addressLine2} onChange={(v) => setField("addressLine2", v)} />
                  <Field label="City" value={fields.city} onChange={(v) => setField("city", v)} />
                  <Field label="State" value={fields.stateRegion} onChange={(v) => setField("stateRegion", v)} />
                  <Field label="Postal code" value={fields.postalCode} onChange={(v) => setField("postalCode", v)} />
                  <Field label="Second phone (optional)" type="tel" value={fields.phoneSecondary} onChange={(v) => setField("phoneSecondary", v)} />
                </div>
              </section>
              <section className={styles.section}>
                <h3>Sign-in</h3>
                <div className={styles.grid2}>
                  <Field label="Username" wide value={fields.username} onChange={(v) => setField("username", v)} />
                  <Field label="Initial password (12+ characters)" type="password" value={fields.password} onChange={(v) => setField("password", v)} />
                  <Field label="Confirm password" type="password" value={fields.confirmPassword} onChange={(v) => setField("confirmPassword", v)} />
                </div>
                <span className={styles.muted}>They must change this password the first time they sign in.</span>
              </section>
            </>
          ) : user ? (
            <section className={styles.section}>
              <h3>Profile</h3>
              <dl className={styles.facts}>
                <dt>Name</dt>
                <dd>{user.displayName}</dd>
                <dt>Username</dt>
                <dd>{user.username ?? "—"}</dd>
                <dt>Email</dt>
                <dd>{user.loginEmail}</dd>
                {user.phonePrimary ? (
                  <>
                    <dt>Phone</dt>
                    <dd>{user.phonePrimary}</dd>
                  </>
                ) : null}
                <dt>Organization role</dt>
                <dd>{user.orgRole === "ORG_ADMIN" ? "Organization admin" : "Member"}</dd>
              </dl>
            </section>
          ) : null}

          <section className={styles.section}>
            <h3>Access</h3>
            {isOrgAdminUser ? (
              <p className={styles.muted}>Organization admins can open every business and ledger.</p>
            ) : (
              <AccessEditor
                businesses={props.businesses}
                ledgers={props.ledgers}
                value={access}
                onChange={(next) => {
                  setAccess(next);
                  setError(null);
                }}
                canGrantBusinessAdmin={props.isOrgAdmin}
                editable={(businessId) => {
                  if (!props.manageableBusinessIds.has(businessId)) return false;
                  // A business admin cannot change another business admin's access.
                  const current = user?.assignments.find((row) => row.businessId === businessId);
                  return props.isOrgAdmin || current?.role !== "BUSINESS_ADMIN";
                }}
              />
            )}
          </section>
        </div>

        <footer className={styles.panelFooter}>
          {error ? (
            <p className={styles.alert} role="alert">
              {error}
            </p>
          ) : null}
          <button type="button" className={styles.secondary} onClick={onClose}>
            Cancel
          </button>
          {mode === "create" ? (
            <button type="submit" className={styles.primary} disabled={saving}>
              {saving ? "Creating…" : "Create user"}
            </button>
          ) : isOrgAdminUser ? null : (
            <button type="submit" className={styles.primary} disabled={saving || changes.length === 0}>
              {saving ? "Saving…" : "Save changes"}
            </button>
          )}
        </footer>
      </form>
    </div>
  );
}

function Field(props: {
  label: string;
  value: string;
  onChange: (value: string) => void;
  type?: string;
  wide?: boolean;
  autoFocus?: boolean;
}) {
  return (
    <label className={`${styles.field} ${props.wide ? styles.wide : ""}`}>
      {props.label}
      <input
        autoFocus={props.autoFocus}
        className={styles.input}
        type={props.type ?? "text"}
        value={props.value}
        autoComplete={props.type === "password" ? "new-password" : "off"}
        onChange={(event) => props.onChange(event.target.value)}
      />
    </label>
  );
}

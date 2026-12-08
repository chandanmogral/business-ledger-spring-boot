"use client";

import { FormEvent, useEffect, useState } from "react";
import { adminWriteJson, fetchAdminJson } from "@/lib/client/admin-fetch";
import {
  loadProvisionAttempt,
  omitSecretFields,
  parseProvisionUser,
  saveProvisionAttempt,
  type ProvisionAssignment,
} from "@/lib/admin/provision-user";
import type { ScopeSelection } from "@/lib/access-context-shared";
import styles from "./UsersSection.module.css";

type BusinessOption = { businessId: string; name: string };
type LedgerOption = { id: string; displayName: string; businessId: string };
type DirectoryUser = {
  userId: string;
  displayName: string;
  loginEmail: string;
  username: string | null;
  orgRole: string;
  assignments: Array<{ businessId: string; businessName: string; role: string; ledgerScope: string; ledgerIds: string[] }>;
};

export function UsersSection(props: {
  canCreate: boolean;
  organizationId: string;
  organizationSlug: string;
  businesses: BusinessOption[];
  sessionId: string | null;
  scope: ScopeSelection;
}) {
  const [users, setUsers] = useState<DirectoryUser[]>([]);
  const [ledgers, setLedgers] = useState<LedgerOption[]>([]);
  const [message, setMessage] = useState<string | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [idempotencyKey, setIdempotencyKey] = useState("");
  const [selected, setSelected] = useState<Record<string, ProvisionAssignment>>({});
  const [fields, setFields] = useState({
    firstName: "",
    lastName: "",
    phonePrimary: "",
    phoneSecondary: "",
    email: "",
    addressLine1: "",
    addressLine2: "",
    city: "",
    stateRegion: "",
    postalCode: "",
    username: "",
    password: "",
    confirmPassword: "",
  });

  useEffect(() => {
    let cancelled = false;
    void (async () => {
      const [listed, ledgerRows] = await Promise.all([
        fetchAdminJson<DirectoryUser[]>("/api/bff/admin/users", { organizationId: props.organizationId, businessIds: [] }),
        fetchAdminJson<LedgerOption[]>("/api/bff/financial/ledgers", { organizationId: props.organizationId, businessIds: [] }),
      ]);
      if (cancelled) return;
      if (listed.ok) setUsers(listed.data);
      if (ledgerRows.ok) setLedgers(ledgerRows.data);
      if (props.sessionId) {
        const pending = loadProvisionAttempt(window.sessionStorage, props.sessionId, props.organizationId);
        if (pending) setIdempotencyKey(pending.idempotencyKey);
      }
    })();
    return () => {
      cancelled = true;
    };
  }, [props.organizationId, props.sessionId]);

  function setField(name: keyof typeof fields, value: string) {
    setFields((current) => ({ ...current, [name]: value }));
  }

  function toggleBusiness(businessId: string) {
    setSelected((current) => {
      const next = { ...current };
      if (next[businessId]) {
        delete next[businessId];
      } else {
        next[businessId] = { businessId, role: "LEDGER_VIEWER", ledgerIds: [] };
      }
      return next;
    });
  }

  async function onCreate(event: FormEvent) {
    event.preventDefault();
    const parsed = parseProvisionUser({ ...fields, assignments: Object.values(selected) });
    if (!parsed.ok) {
      setError(parsed.error);
      return;
    }
    const key = idempotencyKey || crypto.randomUUID();
    if (!idempotencyKey) setIdempotencyKey(key);
    if (!props.sessionId) {
      setError("Refresh the page and try again.");
      return;
    }
    saveProvisionAttempt(window.sessionStorage, props.sessionId, props.organizationId, key, omitSecretFields(parsed.body));
    const response = await adminWriteJson<{ username: string }>(
      "/api/bff/admin/users",
      props.scope,
      "POST",
      parsed.body,
      { idempotencyKey: key },
    );
    if (!response.ok) {
      setError(response.status === 409 ? "That create was already used with different details." : "The account was not created.");
      return;
    }
    window.sessionStorage.removeItem(`bl-provision-user:v1:${props.sessionId}:${props.organizationId}`);
    setMessage(
      `Account created. Sign in with organization ${props.organizationSlug} and username ${response.data.username}. Share the initial password securely. It is not shown again.`,
    );
    setError(null);
    setFields((current) => ({ ...current, password: "", confirmPassword: "" }));
    const listed = await fetchAdminJson<DirectoryUser[]>("/api/bff/admin/users", {
      organizationId: props.organizationId,
      businessIds: [],
    });
    if (listed.ok) setUsers(listed.data);
  }

  return (
    <section aria-labelledby="users-heading" className={styles.section}>
      <h2 id="users-heading">Users</h2>
      <p>Provision a password account for this organization. Invitations stay on the Invitations tab.</p>
      {message ? <p role="status">{message}</p> : null}
      {error ? <p role="alert">{error}</p> : null}
      {props.canCreate ? (
        <form className={styles.createForm} onSubmit={(event) => void onCreate(event)}>
          <div className={styles.formIntro}>
            <div>
              <h3>Create a user</h3>
              <p>Set up their profile, sign-in details, and the exact business and ledger access they need.</p>
            </div>
            <span className={styles.roleTag}>Organization admin</span>
          </div>
          <fieldset className={styles.group}>
            <legend>Profile</legend>
            <div className={styles.fieldGrid}>
              <Field label="First name" value={fields.firstName} onChange={(value) => setField("firstName", value)} />
              <Field label="Last name" value={fields.lastName} onChange={(value) => setField("lastName", value)} />
              <Field label="Email" value={fields.email} onChange={(value) => setField("email", value)} type="email" />
              <Field label="Phone number 1" value={fields.phonePrimary} onChange={(value) => setField("phonePrimary", value)} />
              <Field label="Phone number 2" value={fields.phoneSecondary} onChange={(value) => setField("phoneSecondary", value)} />
              <Field label="Address line 1" value={fields.addressLine1} onChange={(value) => setField("addressLine1", value)} />
              <Field label="Address line 2" value={fields.addressLine2} onChange={(value) => setField("addressLine2", value)} />
              <Field label="City" value={fields.city} onChange={(value) => setField("city", value)} />
              <Field label="State" value={fields.stateRegion} onChange={(value) => setField("stateRegion", value)} />
              <Field label="Postal code" value={fields.postalCode} onChange={(value) => setField("postalCode", value)} />
            </div>
          </fieldset>
          <fieldset className={styles.group}>
            <legend>Sign-in details</legend>
            <div className={styles.fieldGrid}>
              <Field label="Username" value={fields.username} onChange={(value) => setField("username", value)} />
              <Field label="Initial password" value={fields.password} onChange={(value) => setField("password", value)} type="password" />
              <Field label="Confirm password" value={fields.confirmPassword} onChange={(value) => setField("confirmPassword", value)} type="password" />
            </div>
            <p className={styles.helperText}>They’ll be asked to change this password the first time they sign in.</p>
          </fieldset>
          <fieldset className={styles.group + " " + styles.accessGroup}>
            <legend>Business and ledger access</legend>
            <p className={styles.helperText}>Choose each business, the access level, and the ledgers this person can use.</p>
            <div className={styles.businessList}>
              {props.businesses.map((business) => {
                const choice = selected[business.businessId];
                const businessLedgers = ledgers.filter((ledger) => ledger.businessId === business.businessId);
                return (
                  <article className={styles.businessCard} key={business.businessId}>
                    <label className={styles.businessToggle}>
                      <input type="checkbox" checked={Boolean(choice)} onChange={() => toggleBusiness(business.businessId)} />
                      <span><strong>{business.name}</strong><small>{choice ? "Included in this user’s access" : "Add this business"}</small></span>
                    </label>
                    {choice ? (
                      <div className={styles.businessOptions}>
                        <label className={styles.roleField}>
                          <span>Access level</span>
                          <select
                            aria-label={"Role for " + business.name}
                            value={choice.role}
                            onChange={(event) =>
                              setSelected((current) => ({
                                ...current,
                                [business.businessId]: {
                                  ...choice,
                                  role: event.target.value === "LEDGER_LOGGER" ? "LEDGER_LOGGER" : "LEDGER_VIEWER",
                                },
                              }))
                            }
                          >
                            <option value="LEDGER_VIEWER">Viewer · read reports</option>
                            <option value="LEDGER_LOGGER">Logger · post entries</option>
                          </select>
                        </label>
                        <div className={styles.ledgerChoices}>
                          <span className={styles.choiceLabel}>Ledgers</span>
                          {businessLedgers.length ? businessLedgers.map((ledger) => (
                            <label className={styles.ledgerChoice} key={ledger.id}>
                              <input
                                type="checkbox"
                                checked={choice.ledgerIds.includes(ledger.id)}
                                onChange={() =>
                                  setSelected((current) => {
                                    const ledgerIds = choice.ledgerIds.includes(ledger.id)
                                      ? choice.ledgerIds.filter((id) => id !== ledger.id)
                                      : [...choice.ledgerIds, ledger.id];
                                    return { ...current, [business.businessId]: { ...choice, ledgerIds } };
                                  })
                                }
                              />
                              {ledger.displayName}
                            </label>
                          )) : <p className={styles.helperText}>No ledgers are set up for this business yet.</p>}
                        </div>
                      </div>
                    ) : null}
                  </article>
                );
              })}
            </div>
          </fieldset>
          <div className={styles.formFooter}>
            <span>The user will sign in with this organization’s slug and their username.</span>
            <button type="submit">Create user</button>
          </div>
        </form>
      ) : (
        <p>You can review users for the businesses you administer.</p>
      )}
      <div className={styles.directoryHeader}><div><h3>Organization users</h3><p>People with access to this organization and their assigned scope.</p></div><span className={styles.userCount}>{users.length} {users.length === 1 ? "user" : "users"}</span></div>
      {users.length ? <ul className={styles.userList}>
        {users.map((user) => (
          <li key={user.userId}>
            <strong>{user.displayName}</strong> {user.username ?? user.loginEmail} {user.orgRole}
            <ul>
              {user.assignments.map((assignment) => (
                <li key={assignment.businessId}>
                  {assignment.businessName}: {assignment.role} {assignment.ledgerScope}
                  {assignment.ledgerScope === "SELECTED" ? ` (${assignment.ledgerIds.length} ledgers)` : ""}
                </li>
              ))}
            </ul>
          </li>
        ))}
      </ul> : <div className={styles.emptyState}><strong>No users yet</strong><span>Users added to this organization will appear here.</span></div>}
    </section>
  );
}

function Field(props: { label: string; value: string; onChange: (value: string) => void; type?: string }) {
  const id = props.label.toLowerCase().replace(/[^a-z0-9]+/g, "-");
  return (
    <label htmlFor={id}>
      {props.label}
      <input id={id} type={props.type ?? "text"} value={props.value} autoComplete="off" onChange={(event) => props.onChange(event.target.value)} />
    </label>
  );
}




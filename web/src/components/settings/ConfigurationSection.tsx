"use client";

import { useCallback, useEffect, useState } from "react";
import { describeRule, type ApprovalQuorum, type ApproverSource } from "@/lib/approvals/types";
import { failureText, getJson, sendJson } from "./settings-fetch";
import styles from "./settings.module.css";

type Configuration = {
  ledgerLoggerEntryApprovalRequired: boolean;
  approvalApproverSource: ApproverSource;
  approvalQuorum: ApprovalQuorum;
  approvalOrgAdminRequired: boolean;
  approvalOrgAdminOverride: boolean;
};

type BusinessPolicy = {
  businessId: string;
  businessName: string;
  overridesDefault: boolean;
  approverSource: ApproverSource;
  quorum: ApprovalQuorum;
  orgAdminRequired: boolean;
  approverUserIds: string[];
  businessAdminUserIds: string[];
};

type Policies = {
  businesses: BusinessPolicy[];
  members: Array<{ userId: string; displayName: string | null; orgRole: string }>;
};

/** The three organization default rules offered (named approvers are per business). */
const DEFAULT_RULES: Array<{ id: string; source: ApproverSource; quorum: ApprovalQuorum; label: string; hint: string }> = [
  { id: "any", source: "BUSINESS_ADMINS", quorum: "ANY", label: "Any one business admin", hint: "Horizontal: the first business admin of that business to approve is enough." },
  { id: "all", source: "BUSINESS_ADMINS", quorum: "ALL", label: "Every business admin", hint: "Horizontal: all business admins of that business must approve." },
  { id: "none", source: "NONE", quorum: "ANY", label: "Organization admin only", hint: "No business-level approval; an organization admin decides." },
];

function ruleId(source: ApproverSource, quorum: ApprovalQuorum): string {
  return source === "NONE" ? "none" : quorum === "ALL" ? "all" : "any";
}

type Props = { organizationId: string };

/**
 * Organization configuration for entry approvals (ADR-0004). Organization admins only; the BFF and the API refuse
 * everyone else as well. Rule changes apply to entries submitted afterwards; waiting entries keep their rule.
 */
export function ConfigurationSection({ organizationId }: Props) {
  const [saved, setSaved] = useState<Configuration | null>(null);
  const [draft, setDraft] = useState<Configuration | null>(null);
  const [policies, setPolicies] = useState<Policies | null>(null);
  const [busy, setBusy] = useState(false);
  const [message, setMessage] = useState<{ kind: "success" | "error"; text: string } | null>(null);
  const [editing, setEditing] = useState<string | null>(null);
  const query = `?org=${encodeURIComponent(organizationId)}`;

  const loadPolicies = useCallback(async () => {
    const result = await getJson<Policies>(`/api/bff/admin/approval-policies${query}`);
    if (result.ok) {
      setPolicies(result.data);
    }
  }, [query]);

  useEffect(() => {
    let cancelled = false;
    void getJson<Configuration>(`/api/bff/admin/organization-settings${query}`).then((result) => {
      if (cancelled) return;
      if (result.ok) {
        setSaved(result.data);
        setDraft(result.data);
      } else {
        setMessage({ kind: "error", text: failureText(result, "Configuration could not be loaded.") });
      }
    });
    void getJson<Policies>(`/api/bff/admin/approval-policies${query}`).then((result) => {
      if (!cancelled && result.ok) {
        setPolicies(result.data);
      }
    });
    return () => {
      cancelled = true;
    };
  }, [query]);

  const dirty =
    saved !== null &&
    draft !== null &&
    (Object.keys(draft) as Array<keyof Configuration>).some((key) => draft[key] !== saved[key]);

  async function save() {
    if (!saved || !draft) return;
    const change: Record<string, unknown> = {};
    for (const key of Object.keys(draft) as Array<keyof Configuration>) {
      if (draft[key] !== saved[key]) change[key] = draft[key];
    }
    setBusy(true);
    setMessage(null);
    const result = await sendJson<Configuration>(`/api/bff/admin/organization-settings${query}`, "PATCH", change);
    setBusy(false);
    if (!result.ok) {
      setMessage({ kind: "error", text: failureText(result, "Configuration was not saved. Try again.") });
      return;
    }
    setSaved(result.data);
    setDraft(result.data);
    setMessage({ kind: "success", text: "Configuration saved. New rules apply to entries submitted from now on." });
    void loadPolicies();
  }

  return (
    <section id="configuration" className={styles.card} aria-labelledby="configuration-heading">
      <header className={styles.cardHeader}>
        <div>
          <h2 id="configuration-heading">Configuration</h2>
          <p>How entries from ledger loggers are approved before they reach a ledger.</p>
        </div>
        <span className={styles.pill}>Admin only</span>
      </header>
      {message ? (
        <p className={message.kind === "success" ? styles.success : styles.error} role={message.kind === "success" ? "status" : "alert"}>
          {message.text}
        </p>
      ) : null}
      {draft === null && !message ? <p className={styles.muted}>Loading configuration…</p> : null}
      {draft ? (
        <>
          <h3 className={styles.subheading}>Approvals</h3>
          <div className={styles.toggleRow}>
            <span className={styles.toggleText}>
              <strong id="cfg-approval-label">Ledger logger entries need approval</strong>
              <span className={styles.hint} id="cfg-approval-hint">
                On: entries posted by ledger loggers wait in Approvals and reach the ledger only once approved. Off: they post
                straight away. Business and organization admins always post directly. Turning this off does not post or drop
                entries already waiting.
              </span>
            </span>
            <button
              type="button"
              role="switch"
              className={styles.switch}
              aria-checked={draft.ledgerLoggerEntryApprovalRequired}
              aria-labelledby="cfg-approval-label"
              aria-describedby="cfg-approval-hint"
              disabled={busy}
              onClick={() => setDraft({ ...draft, ledgerLoggerEntryApprovalRequired: !draft.ledgerLoggerEntryApprovalRequired })}
            />
          </div>

          <fieldset className={styles.stack} disabled={busy}>
            <legend className={styles.subheading}>Default approval rule</legend>
            <p className={styles.hint}>Used by every business that has no rule of its own (see below).</p>
            {DEFAULT_RULES.map((rule) => (
              <label key={rule.id} className={styles.toggleRow}>
                <span className={styles.toggleText}>
                  <strong>{rule.label}</strong>
                  <span className={styles.hint}>{rule.hint}</span>
                </span>
                <input
                  type="radio"
                  name="cfg-default-rule"
                  checked={ruleId(draft.approvalApproverSource, draft.approvalQuorum) === rule.id}
                  onChange={() =>
                    setDraft({
                      ...draft,
                      approvalApproverSource: rule.source,
                      approvalQuorum: rule.quorum,
                      approvalOrgAdminRequired: rule.source === "NONE" ? true : draft.approvalOrgAdminRequired,
                    })
                  }
                />
              </label>
            ))}
            <label className={styles.toggleRow}>
              <span className={styles.toggleText}>
                <strong>Also require an organization admin</strong>
                <span className={styles.hint}>Vertical: after (or before) the business level, an organization admin must approve too.</span>
              </span>
              <input
                type="checkbox"
                checked={draft.approvalApproverSource === "NONE" || draft.approvalOrgAdminRequired}
                disabled={draft.approvalApproverSource === "NONE"}
                onChange={(event) => setDraft({ ...draft, approvalOrgAdminRequired: event.target.checked })}
              />
            </label>
          </fieldset>

          <div className={styles.toggleRow}>
            <span className={styles.toggleText}>
              <strong id="cfg-override-label">An organization admin&apos;s approval is final</strong>
              <span className={styles.hint} id="cfg-override-hint">
                On: one organization admin approving completes any entry, whatever its rule. Off: organization admins approve
                only where the rule asks for them (they can always reject).
              </span>
            </span>
            <button
              type="button"
              role="switch"
              className={styles.switch}
              aria-checked={draft.approvalOrgAdminOverride}
              aria-labelledby="cfg-override-label"
              aria-describedby="cfg-override-hint"
              disabled={busy}
              onClick={() => setDraft({ ...draft, approvalOrgAdminOverride: !draft.approvalOrgAdminOverride })}
            />
          </div>
          <p className={styles.notice}>
            Default rule: <strong>{describeRule({ approverSource: draft.approvalApproverSource, quorum: draft.approvalQuorum, orgAdminRequired: draft.approvalOrgAdminRequired })}</strong>
            {draft.approvalOrgAdminOverride ? "; any organization admin can approve alone." : "."}
          </p>

          <div className={styles.actions}>
            <button type="button" className={styles.secondary} onClick={() => setDraft(saved)} disabled={!dirty || busy}>
              Discard changes
            </button>
            <button type="button" className={styles.primary} onClick={() => void save()} disabled={!dirty || busy}>
              {busy ? "Saving…" : "Save configuration"}
            </button>
          </div>

          <hr className={styles.divider} />
          <h3 className={styles.subheading}>Rules for each business</h3>
          <p className={styles.hint}>
            Give a business its own rule, for example named approvers, with or without an organization admin. Business admins can
            approve only their own businesses&apos; entries.
          </p>
          {policies === null ? <p className={styles.muted}>Loading businesses…</p> : null}
          {policies && policies.businesses.length === 0 ? <p className={styles.muted}>No active businesses yet.</p> : null}
          {policies ? (
            <ul className={styles.list}>
              {policies.businesses.map((business) => (
                <li key={business.businessId} className={styles.row}>
                  {editing === business.businessId ? (
                    <BusinessRuleEditor
                      business={business}
                      members={policies.members}
                      query={query}
                      onDone={(next) => {
                        if (next) setPolicies(next);
                        setEditing(null);
                      }}
                    />
                  ) : (
                    <>
                      <span className={styles.rowMain}>
                        <strong>{business.businessName}</strong>
                        <span className={styles.hint}>
                          {business.overridesDefault ? "Own rule: " : "Organization default: "}
                          {describeRule(business, business.approverUserIds.length)}
                          {business.approverSource === "BUSINESS_ADMINS" && business.businessAdminUserIds.length === 0
                            ? " (no business admins yet, so an organization admin decides)"
                            : ""}
                        </span>
                      </span>
                      <span className={styles.rowActions}>
                        <button type="button" className={styles.secondary} onClick={() => setEditing(business.businessId)}>
                          {business.overridesDefault ? "Edit rule" : "Set own rule"}
                        </button>
                      </span>
                    </>
                  )}
                </li>
              ))}
            </ul>
          ) : null}
        </>
      ) : null}
    </section>
  );
}

type EditorProps = {
  business: BusinessPolicy;
  members: Policies["members"];
  query: string;
  onDone: (next: Policies | null) => void;
};

function BusinessRuleEditor({ business, members, query, onDone }: EditorProps) {
  const [source, setSource] = useState<ApproverSource>(business.approverSource);
  const [quorum, setQuorum] = useState<ApprovalQuorum>(business.quorum);
  const [orgAdminRequired, setOrgAdminRequired] = useState(business.orgAdminRequired);
  const [approvers, setApprovers] = useState<string[]>(business.approverUserIds);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const url = `/api/bff/admin/approval-policies/${business.businessId}${query}`;
  const prefix = `rule-${business.businessId}`;

  async function save() {
    if (source === "CUSTOM" && approvers.length === 0) {
      setError("Choose at least one approver.");
      return;
    }
    setBusy(true);
    setError(null);
    const result = await sendJson<Policies>(url, "PUT", {
      approverSource: source,
      quorum,
      orgAdminRequired: source === "NONE" ? true : orgAdminRequired,
      approverUserIds: source === "CUSTOM" ? approvers : [],
    });
    setBusy(false);
    if (!result.ok) {
      setError(failureText(result, "The rule was not saved. Try again."));
      return;
    }
    onDone(result.data);
  }

  async function reset() {
    setBusy(true);
    setError(null);
    const result = await sendJson<Policies>(url, "DELETE", {});
    setBusy(false);
    if (!result.ok) {
      setError(failureText(result, "The rule was not reset. Try again."));
      return;
    }
    onDone(result.data);
  }

  return (
    <fieldset className={`${styles.stack} ${styles.wide}`} disabled={busy}>
      <legend>
        <strong>{business.businessName}</strong>
      </legend>
      {error ? <p className={styles.error} role="alert">{error}</p> : null}
      <div className={styles.grid}>
        <div className={styles.field}>
          <label htmlFor={`${prefix}-source`}>Who approves for this business</label>
          <select id={`${prefix}-source`} value={source} onChange={(event) => setSource(event.target.value as ApproverSource)}>
            <option value="BUSINESS_ADMINS">Its business admins</option>
            <option value="CUSTOM">Named people</option>
            <option value="NONE">Nobody at business level (organization admin only)</option>
          </select>
        </div>
        {source !== "NONE" ? (
          <div className={styles.field}>
            <label htmlFor={`${prefix}-quorum`}>How many must approve</label>
            <select id={`${prefix}-quorum`} value={quorum} onChange={(event) => setQuorum(event.target.value as ApprovalQuorum)}>
              <option value="ANY">Any one of them</option>
              <option value="ALL">All of them</option>
            </select>
          </div>
        ) : null}
      </div>
      {source === "CUSTOM" ? (
        <fieldset className={styles.approverPicker}>
          <legend>
            Approvers <span className={styles.approverCount}>{approvers.length} selected</span>
          </legend>
          <p className={styles.hint}>Anyone in the organization. A person never approves their own entry.</p>
          <ul className={styles.approverList}>
            {members.map((member) => {
              const checked = approvers.includes(member.userId);
              const role =
                member.orgRole === "ORG_ADMIN"
                  ? "Organization admin"
                  : business.businessAdminUserIds.includes(member.userId)
                    ? "Business admin"
                    : null;
              return (
                <li key={member.userId}>
                  <label className={styles.approverOption} data-checked={checked || undefined}>
                    <input
                      type="checkbox"
                      checked={checked}
                      onChange={(event) =>
                        setApprovers((current) =>
                          event.target.checked ? [...current, member.userId] : current.filter((id) => id !== member.userId),
                        )
                      }
                    />
                    <span className={styles.approverName}>{member.displayName ?? "Team member"}</span>
                    {role ? <span className={styles.approverRole}>{role}</span> : null}
                  </label>
                </li>
              );
            })}
          </ul>
        </fieldset>
      ) : null}
      <label className={styles.checkOption}>
        <input
          type="checkbox"
          checked={source === "NONE" || orgAdminRequired}
          disabled={source === "NONE"}
          onChange={(event) => setOrgAdminRequired(event.target.checked)}
        />
        <span>Also require an organization admin</span>
      </label>
      <p className={styles.hint}>
        Result: {describeRule({ approverSource: source, quorum, orgAdminRequired: source === "NONE" || orgAdminRequired }, approvers.length)}.
      </p>
      <div className={styles.actions}>
        {business.overridesDefault ? (
          <button type="button" className={styles.secondary} onClick={() => void reset()}>
            Use organization default
          </button>
        ) : null}
        <button type="button" className={styles.secondary} onClick={() => onDone(null)}>
          Cancel
        </button>
        <button type="button" className={styles.primary} onClick={() => void save()}>
          {busy ? "Saving…" : "Save rule"}
        </button>
      </div>
    </fieldset>
  );
}

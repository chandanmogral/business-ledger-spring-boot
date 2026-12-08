/* eslint-disable react-hooks/set-state-in-effect -- admin scope reload */
"use client";

import { useRouter } from "next/navigation";
import { useCallback, useEffect, useMemo, useState } from "react";
import { useShellScope } from "@/components/shell/ShellScopeProvider";
import { EmptyState } from "@/components/ui/EmptyState";
import { adminWriteJson, fetchAdminJson } from "@/lib/client/admin-fetch";
import {
  beginPendingAdminCreate,
  clearPendingAdminCreate,
  isAmbiguousAdminStatus,
  loadPendingAdminCreate,
  type PendingAdminCreate,
} from "@/lib/client/admin-create-attempt";
import { ScopeContextBanner } from "@/components/financial/ScopeContextBanner";
import {
  GL_ACCOUNT_TYPES,
  mergeCreatedAccount,
  normalBalanceFor,
  parseCreateGlAccountBody,
  type GlAccountListRow,
  type GlAccountType,
  type NormalBalance,
} from "@/lib/admin/gl-account";
import { usersTabVisible } from "@/lib/admin/provision-user";
import { UsersSection } from "@/components/admin/UsersSection";
import styles from "@/components/financial/FinancialLayout.module.css";

type ManagedBusiness = { businessId: string; name: string; status: string };
type Member = { userId: string; displayName: string; loginEmail: string; orgRole: string };
type Assignment = {
  businessId: string;
  userId: string;
  displayName: string;
  loginEmail: string;
  businessRole: string;
  assignedAt: string;
};
type Invitation = {
  id: string;
  inviteeEmail: string;
  inviteeDisplayName: string;
  proposedRole: string;
  expiresAt: string;
  createdAt: string;
  deliveryStatus: string;
};
type GlAccountRow = GlAccountListRow;

const TABS = ["Businesses", "Team access", "Invitations", "Accounts", "Ledger setup", "Users"] as const;
type Tab = (typeof TABS)[number];

function hasCap(capabilities: string[], token: string): boolean {
  return capabilities.includes(token);
}

function invitationAcceptUrl(token: string): string {
  return `${window.location.origin}/invite/accept#t=${encodeURIComponent(token)}`;
}

export function AdminWorkspace() {
  const router = useRouter();
  const { organizationId, businessIds, scopeStatus, capabilities, accessContext } = useShellScope();
  const scope = useMemo(() => ({ organizationId, businessIds }), [organizationId, businessIds]);
  const orgName = accessContext.organizations.find((o) => o.organizationId === organizationId)?.name ?? "Organization";

  const canOrgAdmin = hasCap(capabilities, "admin.organization");
  const canBusinessAdmin = hasCap(capabilities, "admin.business");
  const canInvitations = hasCap(capabilities, "admin.invitations");

  const [tab, setTab] = useState<Tab>("Businesses");
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState<string | null>(null);
  const [businesses, setBusinesses] = useState<ManagedBusiness[]>([]);
  const [assignments, setAssignments] = useState<Assignment[]>([]);
  const [members, setMembers] = useState<Member[]>([]);
  const [invitations, setInvitations] = useState<Invitation[]>([]);
  const [accounts, setAccounts] = useState<GlAccountRow[]>([]);
  const [success, setSuccess] = useState<string | null>(null);

  const [newBusinessName, setNewBusinessName] = useState("");
  const [renameId, setRenameId] = useState("");
  const [renameName, setRenameName] = useState("");
  const [assignBusinessIds, setAssignBusinessIds] = useState<string[]>([]);
  const [assignUserId, setAssignUserId] = useState("");
  const [assignRole, setAssignRole] = useState("LEDGER_VIEWER");
  const [inviteEmail, setInviteEmail] = useState("");
  const [inviteName, setInviteName] = useState("");
  const [inviteRole, setInviteRole] = useState<"MEMBER" | "ORG_ADMIN">("MEMBER");
  const [oneTimeLink, setOneTimeLink] = useState<string | null>(null);
  const [sessionId, setSessionId] = useState<string | null>(null);
  const [businessCreateKey, setBusinessCreateKey] = useState("");
  const [ledgerCreateKey, setLedgerCreateKey] = useState("");
  const [invitationCreateKey, setInvitationCreateKey] = useState("");
  const [businessAttempt, setBusinessAttempt] = useState<PendingAdminCreate | null>(null);
  const [ledgerAttempt, setLedgerAttempt] = useState<PendingAdminCreate | null>(null);
  const [invitationAttempt, setInvitationAttempt] = useState<PendingAdminCreate | null>(null);

  const [ledgerBusinessId, setLedgerBusinessId] = useState("");
  const [ledgerName, setLedgerName] = useState("");
  const [ledgerDirection, setLedgerDirection] = useState<"RECEIVABLE" | "PAYABLE">("RECEIVABLE");
  const [ledgerBankId, setLedgerBankId] = useState("");
  const [ledgerPrimaryId, setLedgerPrimaryId] = useState("");
  const [ledgerSalesId, setLedgerSalesId] = useState("");
  const [ledgerExpenseId, setLedgerExpenseId] = useState("");
  const [accountCode, setAccountCode] = useState("");
  const [accountName, setAccountName] = useState("");
  const [accountType, setAccountType] = useState<GlAccountType>("ASSET");
  const [accountNormal, setAccountNormal] = useState<NormalBalance>("DEBIT");
  const [accountParentId, setAccountParentId] = useState("");

  const refreshAfterMutation = useCallback(() => {
    router.refresh();
  }, [router]);

  const reload = useCallback(async () => {
    if (scopeStatus !== "ok" || !organizationId) {
      setLoading(scopeStatus === "loading");
      return;
    }
    setLoading(true);
    setError(null);
    const biz = await fetchAdminJson<ManagedBusiness[]>("/api/bff/admin/businesses/managed", scope);
    if (!biz.ok) {
      setError(
        biz.status === 403
          ? "You do not have permission to administer this organization."
          : "Could not load administration data.",
      );
      setLoading(false);
      return;
    }
    setBusinesses(biz.data);
    const team = await fetchAdminJson<Assignment[]>("/api/bff/admin/assignments", scope);
    if (team.ok) setAssignments(team.data);
    const mem = await fetchAdminJson<Member[]>("/api/bff/admin/members", scope);
    if (mem.ok) setMembers(mem.data);
    if (canInvitations) {
      const inv = await fetchAdminJson<Invitation[]>("/api/bff/admin/invitations", scope);
      if (inv.ok) setInvitations(inv.data);
    }
    if (canBusinessAdmin || canOrgAdmin) {
      const acc = await fetchAdminJson<GlAccountRow[]>("/api/bff/admin/accounts?status=ACTIVE", scope);
      if (acc.ok) setAccounts(acc.data);
    }
    setLoading(false);
  }, [canBusinessAdmin, canInvitations, canOrgAdmin, organizationId, scope, scopeStatus]);

  useEffect(() => {
    void reload();
  }, [reload]);

  useEffect(() => {
    void fetch("/api/bff/session", { credentials: "same-origin", cache: "no-store" })
      .then(async (response) => (response.ok ? response.json() : null))
      .then((body: { authenticated?: boolean; sessionId?: string } | null) => {
        if (body?.authenticated && body.sessionId) {
          setSessionId(body.sessionId);
        }
      });
  }, []);

  useEffect(() => {
    if (!sessionId || !organizationId) {
      return;
    }
    const storage = window.sessionStorage;
    const business = loadPendingAdminCreate(storage, sessionId, "CREATE_BUSINESS", organizationId);
    setBusinessAttempt(business);
    if (business) {
      setBusinessCreateKey(business.idempotencyKey);
      if (typeof business.body.name === "string") {
        setNewBusinessName(business.body.name);
      }
    } else {
      setBusinessCreateKey((current) => current || crypto.randomUUID());
    }
    const ledger = loadPendingAdminCreate(storage, sessionId, "CREATE_LEDGER", organizationId);
    setLedgerAttempt(ledger);
    if (ledger) {
      setLedgerCreateKey(ledger.idempotencyKey);
      const body = ledger.body;
      if (typeof body.businessId === "string") setLedgerBusinessId(body.businessId);
      if (typeof body.displayName === "string") setLedgerName(body.displayName);
      if (body.direction === "RECEIVABLE" || body.direction === "PAYABLE") setLedgerDirection(body.direction);
      if (typeof body.orgBankAccountId === "string") setLedgerBankId(body.orgBankAccountId);
      const roles = body.roleAccounts;
      if (roles && typeof roles === "object") {
        const map = roles as Record<string, string>;
        if (typeof map.PRIMARY === "string") setLedgerPrimaryId(map.PRIMARY);
        if (typeof map.SALES === "string") setLedgerSalesId(map.SALES);
        if (typeof map.EXPENSE === "string") setLedgerExpenseId(map.EXPENSE);
      }
    } else {
      setLedgerCreateKey((current) => current || crypto.randomUUID());
    }
    const invitation = loadPendingAdminCreate(storage, sessionId, "CREATE_INVITATION", organizationId);
    setInvitationAttempt(invitation);
    if (invitation) {
      setInvitationCreateKey(invitation.idempotencyKey);
      if (typeof invitation.body.inviteeEmail === "string") setInviteEmail(invitation.body.inviteeEmail);
      if (typeof invitation.body.inviteeDisplayName === "string") setInviteName(invitation.body.inviteeDisplayName);
      if (invitation.body.proposedRole === "MEMBER" || invitation.body.proposedRole === "ORG_ADMIN") {
        setInviteRole(invitation.body.proposedRole);
      }
    } else {
      setInvitationCreateKey((current) => current || crypto.randomUUID());
    }
  }, [organizationId, sessionId]);

  if (scopeStatus === "forbidden") {
    return <EmptyState title="Access denied" description="Choose an organization you can administer." />;
  }

  if (!canOrgAdmin && !canBusinessAdmin && !canInvitations) {
    return (
      <EmptyState
        title="No administration access"
        description="The server did not grant administration capabilities for this scope."
      />
    );
  }

  function discardBusinessAttempt() {
    if (!sessionId || !organizationId) return;
    clearPendingAdminCreate(window.sessionStorage, sessionId, "CREATE_BUSINESS", organizationId);
    setBusinessAttempt(null);
    setBusinessCreateKey(crypto.randomUUID());
    setError(null);
  }

  async function createBusiness() {
    if (!sessionId || !organizationId) return;
    const body = businessAttempt?.body ?? { name: newBusinessName.trim() };
    if (!businessAttempt && !newBusinessName.trim()) return;
    const pending =
      businessAttempt ??
      beginPendingAdminCreate(window.sessionStorage, sessionId, {
        operation: "CREATE_BUSINESS",
        organizationId,
        idempotencyKey: businessCreateKey || crypto.randomUUID(),
        body,
      });
    setBusinessAttempt(pending);
    setBusinessCreateKey(pending.idempotencyKey);
    const result = await adminWriteJson("/api/bff/admin/businesses", scope, "POST", pending.body, {
      idempotencyKey: pending.idempotencyKey,
    });
    if (!result.ok) {
      setError(adminCreateError(result.status, "business"));
      return;
    }
    clearPendingAdminCreate(window.sessionStorage, sessionId, "CREATE_BUSINESS", organizationId);
    setBusinessAttempt(null);
    setNewBusinessName("");
    setBusinessCreateKey(crypto.randomUUID());
    setSuccess("Business created.");
    refreshAfterMutation();
    void reload();
  }

  async function renameBusiness() {
    if (!renameId || !renameName.trim()) return;
    const result = await adminWriteJson(`/api/bff/admin/businesses/${renameId}`, scope, "PATCH", {
      name: renameName.trim(),
    });
    if (!result.ok) {
      setError("Could not update business.");
      return;
    }
    setSuccess("Business updated.");
    refreshAfterMutation();
    void reload();
  }

  async function archiveBusiness(businessId: string, name: string) {
    const ok = window.confirm(
      `Archive "${name}"? Historical ledgers and journal entries stay available, but active access to this business ends for assigned users.`,
    );
    if (!ok) return;
    const result = await adminWriteJson(`/api/bff/admin/businesses/${businessId}`, scope, "PATCH", {
      archive: true,
      archiveReason: "Archived from administration workspace",
    });
    if (!result.ok) {
      setError("Could not archive business.");
      return;
    }
    setSuccess("Business archived.");
    refreshAfterMutation();
    void reload();
  }

  async function assignUser() {
    if (assignBusinessIds.length === 0 || !assignUserId) return;
    const confirmed = window.confirm(
      `Assign this member to ${assignBusinessIds.length} business(es) as ${assignRole}? Access applies only to those businesses.`,
    );
    if (!confirmed) return;
    for (const businessId of assignBusinessIds) {
      const result = await adminWriteJson(
        `/api/bff/admin/businesses/${businessId}/assignments`,
        scope,
        "POST",
        { userId: assignUserId, businessRole: assignRole },
      );
      if (!result.ok) {
        setError("Could not assign user to every selected business.");
        void reload();
        return;
      }
    }
    setAssignBusinessIds([]);
    setSuccess("Assignment saved for the selected businesses.");
    refreshAfterMutation();
    void reload();
  }

  async function changeAssignmentRole(businessId: string, userId: string, businessRole: string, label: string) {
    const confirmed = window.confirm(`Change ${label} to ${businessRole} on this business?`);
    if (!confirmed) return;
    const result = await adminWriteJson(
      `/api/bff/admin/businesses/${businessId}/assignments/${userId}`,
      scope,
      "PATCH",
      { businessRole },
    );
    if (!result.ok) {
      setError("Could not change role. The server may not allow that role for your authority.");
      return;
    }
    setSuccess("Role updated.");
    refreshAfterMutation();
    void reload();
  }

  async function revokeAssignment(businessId: string, userId: string, label: string) {
    const ok = window.confirm(
      `Revoke access for ${label}? They will lose business-scoped ledger and report access immediately.`,
    );
    if (!ok) return;
    const result = await adminWriteJson(
      `/api/bff/admin/businesses/${businessId}/assignments/${userId}/revoke`,
      scope,
      "POST",
      { reason: "Revoked from administration workspace" },
    );
    if (!result.ok) {
      setError("Could not revoke assignment.");
      return;
    }
    setSuccess("Assignment revoked.");
    refreshAfterMutation();
    void reload();
  }

  function discardInvitationAttempt() {
    if (!sessionId || !organizationId) return;
    clearPendingAdminCreate(window.sessionStorage, sessionId, "CREATE_INVITATION", organizationId);
    setInvitationAttempt(null);
    setInvitationCreateKey(crypto.randomUUID());
    setError(null);
  }

  async function createInvitation() {
    if (!sessionId || !organizationId) return;
    const body =
      invitationAttempt?.body ??
      {
        inviteeEmail: inviteEmail.trim(),
        inviteeDisplayName: inviteName.trim(),
        proposedRole: inviteRole,
      };
    if (!invitationAttempt && (!inviteEmail.trim() || !inviteName.trim())) return;
    const pending =
      invitationAttempt ??
      beginPendingAdminCreate(window.sessionStorage, sessionId, {
        operation: "CREATE_INVITATION",
        organizationId,
        idempotencyKey: invitationCreateKey || crypto.randomUUID(),
        body,
      });
    setInvitationAttempt(pending);
    setInvitationCreateKey(pending.idempotencyKey);
    const result = await adminWriteJson<{ invitationToken: string }>(
      "/api/bff/admin/invitations",
      scope,
      "POST",
      pending.body,
      { idempotencyKey: pending.idempotencyKey },
    );
    if (!result.ok) {
      setError(adminCreateError(result.status, "invitation"));
      return;
    }
    setOneTimeLink(invitationAcceptUrl(result.data.invitationToken));
    clearPendingAdminCreate(window.sessionStorage, sessionId, "CREATE_INVITATION", organizationId);
    setInvitationAttempt(null);
    setInviteEmail("");
    setInviteName("");
    setInvitationCreateKey(crypto.randomUUID());
    setSuccess("Invitation created. Copy the one-time link now — it will not be shown again.");
    void reload();
  }

  async function revokeInvitation(invitationId: string, email: string) {
    const ok = window.confirm(`Revoke invitation for ${email}?`);
    if (!ok) return;
    const result = await adminWriteJson(`/api/bff/admin/invitations/${invitationId}/revoke`, scope, "POST", {});
    if (!result.ok) {
      setError("Could not revoke invitation.");
      return;
    }
    void reload();
  }

  async function createAccount() {
    if (!organizationId) return;
    const parsed = parseCreateGlAccountBody({
      code: accountCode,
      name: accountName,
      accountType,
      normalBalance: accountNormal,
      ...(accountParentId ? { parentAccountId: accountParentId } : {}),
    });
    if (!parsed.ok) {
      setError("Check the account code, name, type, and normal balance.");
      return;
    }
    const result = await adminWriteJson<GlAccountRow>("/api/bff/admin/accounts", scope, "POST", parsed.body);
    if (!result.ok) {
      setError(result.status === 400 ? "The account could not be created. Check the code and parent." : "Could not create account.");
      return;
    }
    setAccounts((current) => mergeCreatedAccount(current, result.data));
    setAccountCode("");
    setAccountName("");
    setAccountParentId("");
    setError(null);
    setSuccess("Account created. It is available in Ledger setup.");
    void reload();
  }

  function discardLedgerAttempt() {
    if (!sessionId || !organizationId) return;
    clearPendingAdminCreate(window.sessionStorage, sessionId, "CREATE_LEDGER", organizationId);
    setLedgerAttempt(null);
    setLedgerCreateKey(crypto.randomUUID());
    setError(null);
  }

  async function createLedger() {
    if (!sessionId || !organizationId) return;
    const roleAccounts: Record<string, string> = { PRIMARY: ledgerPrimaryId };
    if (ledgerDirection === "RECEIVABLE") {
      roleAccounts.SALES = ledgerSalesId || ledgerPrimaryId;
    } else {
      roleAccounts.EXPENSE = ledgerExpenseId || ledgerPrimaryId;
    }
    roleAccounts.OPENING_BALANCE = ledgerPrimaryId;
    roleAccounts.CLEARING = ledgerPrimaryId;
    const body =
      ledgerAttempt?.body ??
      {
        businessId: ledgerBusinessId,
        displayName: ledgerName.trim(),
        direction: ledgerDirection,
        orgBankAccountId: ledgerBankId,
        roleAccounts,
      };
    if (!ledgerAttempt && (!ledgerBusinessId || !ledgerName.trim() || !ledgerBankId || !ledgerPrimaryId)) return;
    const pending =
      ledgerAttempt ??
      beginPendingAdminCreate(window.sessionStorage, sessionId, {
        operation: "CREATE_LEDGER",
        organizationId,
        idempotencyKey: ledgerCreateKey || crypto.randomUUID(),
        body,
      });
    setLedgerAttempt(pending);
    setLedgerCreateKey(pending.idempotencyKey);
    const result = await adminWriteJson("/api/bff/admin/ledgers", scope, "POST", pending.body, {
      idempotencyKey: pending.idempotencyKey,
    });
    if (!result.ok) {
      setError(adminCreateError(result.status, "ledger"));
      return;
    }
    clearPendingAdminCreate(window.sessionStorage, sessionId, "CREATE_LEDGER", organizationId);
    setLedgerAttempt(null);
    setLedgerCreateKey(crypto.randomUUID());
    setSuccess("Ledger created for the selected business.");
    refreshAfterMutation();
    void reload();
  }

  const activeBusinesses = businesses.filter((b) => b.status === "ACTIVE");

  return (
    <div className={styles.page}>
      <header>
        <h1 className={styles.heading}>Administration</h1>
        <p className={styles.subheading}>
          Organization: <strong>{orgName}</strong>. Organization-wide actions are separate from business-scoped team and
          ledger setup.
        </p>
      </header>
      <ScopeContextBanner />
      <div className={styles.actions} role="tablist" aria-label="Administration sections">
        {TABS.map((label) => {
          const disabled =
            (label === "Invitations" && !canInvitations) ||
            (label === "Businesses" && !canOrgAdmin && !canBusinessAdmin) ||
            (label === "Team access" && !canOrgAdmin && !canBusinessAdmin) ||
            (label === "Accounts" && !canOrgAdmin) ||
            (label === "Ledger setup" && !canOrgAdmin && !canBusinessAdmin) ||
            (label === "Users" && !usersTabVisible(capabilities));
          if (disabled) return null;
          return (
            <button
              key={label}
              type="button"
              role="tab"
              aria-selected={tab === label}
              className={tab === label ? styles.primaryButton : styles.secondaryButton}
              onClick={() => setTab(label)}
            >
              {label}
            </button>
          );
        })}
      </div>
      {loading && <div className={styles.skeleton} aria-busy="true" aria-label="Loading administration data" />}
      {error && (
        <div className={styles.errorBox} role="alert">
          <p>{error}</p>
        </div>
      )}
      {success && (
        <div className={styles.contextBanner} role="status">
          <p>{success}</p>
        </div>
      )}
      {!loading && tab === "Businesses" && (
        <section aria-labelledby="admin-businesses-heading">
          <h2 id="admin-businesses-heading" className={styles.heading}>
            Businesses
          </h2>
          {canOrgAdmin && (
            <div className={styles.toolbar}>
              {businessAttempt && (
                <CreateAttemptNotice label="business" onDiscard={discardBusinessAttempt} />
              )}
              <div className={styles.field}>
                <label htmlFor="new-business-name">New business name</label>
                <input
                  id="new-business-name"
                  value={newBusinessName}
                  disabled={businessAttempt != null}
                  onChange={(e) => setNewBusinessName(e.target.value)}
                />
              </div>
              <button type="button" className={styles.primaryButton} onClick={() => void createBusiness()}>
                {businessAttempt ? "Retry business create" : "Create business"}
              </button>
            </div>
          )}
          <div className={styles.tableWrap}>
            <table className={styles.table}>
              <thead>
                <tr>
                  <th scope="col">Name</th>
                  <th scope="col">Status</th>
                  <th scope="col">Actions</th>
                </tr>
              </thead>
              <tbody>
                {businesses.map((b) => (
                  <tr key={b.businessId}>
                    <td>{b.name}</td>
                    <td>{b.status}</td>
                    <td>
                      {b.status === "ACTIVE" && (canOrgAdmin || canBusinessAdmin) && (
                        <div className={styles.actions}>
                          <button
                            type="button"
                            className={styles.secondaryButton}
                            onClick={() => {
                              setRenameId(b.businessId);
                              setRenameName(b.name);
                            }}
                          >
                            Rename
                          </button>
                          {canOrgAdmin && (
                            <button
                              type="button"
                              className={styles.secondaryButton}
                              onClick={() => void archiveBusiness(b.businessId, b.name)}
                            >
                              Archive
                            </button>
                          )}
                        </div>
                      )}
                    </td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
          {renameId && (
            <div className={styles.toolbar}>
              <div className={styles.field}>
                <label htmlFor="rename-business">Rename business</label>
                <input id="rename-business" value={renameName} onChange={(e) => setRenameName(e.target.value)} />
              </div>
              <button type="button" className={styles.primaryButton} onClick={() => void renameBusiness()}>
                Save name
              </button>
            </div>
          )}
        </section>
      )}
      {!loading && tab === "Team access" && (
        <section aria-labelledby="admin-team-heading">
          <h2 id="admin-team-heading" className={styles.heading}>
            Team &amp; access
          </h2>
          <div className={styles.toolbar}>
            <div className={styles.field}>
              <label htmlFor="assign-business">Businesses</label>
              <select
                id="assign-business"
                multiple
                size={Math.min(6, Math.max(3, activeBusinesses.length))}
                value={assignBusinessIds}
                onChange={(e) =>
                  setAssignBusinessIds(Array.from(e.target.selectedOptions).map((option) => option.value))
                }
              >
                {activeBusinesses.map((b) => (
                  <option key={b.businessId} value={b.businessId}>
                    {b.name}
                  </option>
                ))}
              </select>
            </div>
            <div className={styles.field}>
              <label htmlFor="assign-member">Member</label>
              <select id="assign-member" value={assignUserId} onChange={(e) => setAssignUserId(e.target.value)}>
                <option value="">Select member</option>
                {members.map((m) => (
                  <option key={m.userId} value={m.userId}>
                    {m.displayName} ({m.loginEmail})
                  </option>
                ))}
              </select>
            </div>
            <div className={styles.field}>
              <label htmlFor="assign-role">Business role</label>
              <select id="assign-role" value={assignRole} onChange={(e) => setAssignRole(e.target.value)}>
                {canOrgAdmin && <option value="BUSINESS_ADMIN">BUSINESS_ADMIN</option>}
                <option value="LEDGER_LOGGER">LEDGER_LOGGER</option>
                <option value="LEDGER_VIEWER">LEDGER_VIEWER</option>
              </select>
            </div>
            <button type="button" className={styles.primaryButton} onClick={() => void assignUser()}>
              Assign
            </button>
          </div>
          <div className={styles.tableWrap}>
            <table className={styles.table}>
              <thead>
                <tr>
                  <th scope="col">Person</th>
                  <th scope="col">Business</th>
                  <th scope="col">Role</th>
                  <th scope="col">Actions</th>
                </tr>
              </thead>
              <tbody>
                {assignments.map((row) => {
                  const businessName = businesses.find((b) => b.businessId === row.businessId)?.name ?? row.businessId;
                  return (
                    <tr key={`${row.businessId}-${row.userId}`}>
                      <td>
                        {row.displayName} ({row.loginEmail})
                      </td>
                      <td>{businessName}</td>
                      <td>
                        <select
                          id={`role-${row.businessId}-${row.userId}`}
                          aria-label={`Role for ${row.displayName}`}
                          defaultValue={row.businessRole}
                          onChange={(event) =>
                            void changeAssignmentRole(
                              row.businessId,
                              row.userId,
                              event.target.value,
                              row.displayName,
                            )
                          }
                        >
                          {canOrgAdmin && <option value="BUSINESS_ADMIN">BUSINESS_ADMIN</option>}
                          <option value="LEDGER_LOGGER">LEDGER_LOGGER</option>
                          <option value="LEDGER_VIEWER">LEDGER_VIEWER</option>
                        </select>
                      </td>
                      <td>
                        <button
                          type="button"
                          className={styles.secondaryButton}
                          onClick={() => void revokeAssignment(row.businessId, row.userId, row.displayName)}
                        >
                          Revoke
                        </button>
                      </td>
                    </tr>
                  );
                })}
              </tbody>
            </table>
          </div>
        </section>
      )}
      {!loading && tab === "Invitations" && canInvitations && (
        <section aria-labelledby="admin-invites-heading">
          <h2 id="admin-invites-heading" className={styles.heading}>
            Organization invitations
          </h2>
          <p className={styles.subheading}>Invitations join the organization; assign businesses after onboarding.</p>
          {invitationAttempt && <CreateAttemptNotice label="invitation" onDiscard={discardInvitationAttempt} />}
          <div className={styles.toolbar}>
            <div className={styles.field}>
              <label htmlFor="invite-email">Email</label>
              <input
                id="invite-email"
                type="email"
                value={inviteEmail}
                disabled={invitationAttempt != null}
                onChange={(e) => setInviteEmail(e.target.value)}
              />
            </div>
            <div className={styles.field}>
              <label htmlFor="invite-name">Display name</label>
              <input
                id="invite-name"
                value={inviteName}
                disabled={invitationAttempt != null}
                onChange={(e) => setInviteName(e.target.value)}
              />
            </div>
            <div className={styles.field}>
              <label htmlFor="invite-role">Organization role</label>
              <select
                id="invite-role"
                value={inviteRole}
                disabled={invitationAttempt != null}
                onChange={(e) => setInviteRole(e.target.value as "MEMBER" | "ORG_ADMIN")}
              >
                <option value="MEMBER">MEMBER</option>
                <option value="ORG_ADMIN">ORG_ADMIN</option>
              </select>
            </div>
            <button type="button" className={styles.primaryButton} onClick={() => void createInvitation()}>
              {invitationAttempt ? "Retry invitation" : "Send invitation"}
            </button>
          </div>
          {oneTimeLink && (
            <div className={styles.toolbar}>
              <div className={styles.field} style={{ minWidth: "20rem" }}>
                <label htmlFor="invite-link">One-time acceptance link (copy now)</label>
                <input id="invite-link" readOnly value={oneTimeLink} onFocus={(e) => e.target.select()} />
              </div>
            </div>
          )}
          <div className={styles.tableWrap}>
            <table className={styles.table}>
              <thead>
                <tr>
                  <th scope="col">Invitee</th>
                  <th scope="col">Role</th>
                  <th scope="col">Delivery</th>
                  <th scope="col">Expires</th>
                  <th scope="col">Actions</th>
                </tr>
              </thead>
              <tbody>
                {invitations.map((inv) => (
                  <tr key={inv.id}>
                    <td>
                      {inv.inviteeDisplayName} ({inv.inviteeEmail})
                    </td>
                    <td>{inv.proposedRole}</td>
                    <td>{inv.deliveryStatus}</td>
                    <td>{new Date(inv.expiresAt).toLocaleString()}</td>
                    <td>
                      <button
                        type="button"
                        className={styles.secondaryButton}
                        onClick={() => void revokeInvitation(inv.id, inv.inviteeEmail)}
                      >
                        Revoke
                      </button>
                    </td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
        </section>
      )}
      {!loading && tab === "Accounts" && canOrgAdmin && (
        <section aria-labelledby="admin-accounts-heading">
          <h2 id="admin-accounts-heading" className={styles.heading}>
            Accounts
          </h2>
          <p className={styles.subheading}>
            Create the organization chart of accounts before a business ledger. Nothing is seeded automatically, and
            each organization chooses its own accounts. The ledger bank selector maps one of these GL accounts as the
            organization bank account.
          </p>
          <p className={styles.subheading}>
            ASSET and EXPENSE use DEBIT. LIABILITY, EQUITY, and REVENUE use CREDIT.
          </p>
          <div className={styles.toolbar}>
            <div className={styles.field}>
              <label htmlFor="account-code">Account code</label>
              <input id="account-code" value={accountCode} onChange={(e) => setAccountCode(e.target.value)} maxLength={32} />
            </div>
            <div className={styles.field}>
              <label htmlFor="account-name">Name</label>
              <input id="account-name" value={accountName} onChange={(e) => setAccountName(e.target.value)} />
            </div>
            <div className={styles.field}>
              <label htmlFor="account-type">Type</label>
              <select
                id="account-type"
                value={accountType}
                onChange={(e) => {
                  const next = e.target.value as GlAccountType;
                  setAccountType(next);
                  setAccountNormal(normalBalanceFor(next));
                }}
              >
                {GL_ACCOUNT_TYPES.map((type) => (
                  <option key={type} value={type}>
                    {type}
                  </option>
                ))}
              </select>
            </div>
            <div className={styles.field}>
              <label htmlFor="account-normal">Normal balance</label>
              <select
                id="account-normal"
                value={accountNormal}
                onChange={(e) => setAccountNormal(e.target.value as NormalBalance)}
              >
                <option value="DEBIT" disabled={normalBalanceFor(accountType) !== "DEBIT"}>
                  DEBIT
                </option>
                <option value="CREDIT" disabled={normalBalanceFor(accountType) !== "CREDIT"}>
                  CREDIT
                </option>
              </select>
            </div>
            <div className={styles.field}>
              <label htmlFor="account-parent">Parent account</label>
              <select id="account-parent" value={accountParentId} onChange={(e) => setAccountParentId(e.target.value)}>
                <option value="">None</option>
                {accounts.map((account) => (
                  <option key={account.id} value={account.id}>
                    {account.code} — {account.name}
                  </option>
                ))}
              </select>
            </div>
            <button type="button" className={styles.primaryButton} onClick={() => void createAccount()}>
              Create account
            </button>
          </div>
          <div className={styles.tableWrap}>
            <table className={styles.table}>
              <thead>
                <tr>
                  <th scope="col">Code</th>
                  <th scope="col">Name</th>
                  <th scope="col">Type</th>
                  <th scope="col">Normal balance</th>
                  <th scope="col">Parent</th>
                </tr>
              </thead>
              <tbody>
                {accounts.length === 0 ? (
                  <tr>
                    <td colSpan={5}>No active accounts yet.</td>
                  </tr>
                ) : (
                  accounts.map((account) => {
                    const parent = accounts.find((row) => row.id === account.parentAccountId);
                    return (
                      <tr key={account.id}>
                        <td>{account.code}</td>
                        <td>{account.name}</td>
                        <td>{account.accountType}</td>
                        <td>{account.normalBalance}</td>
                        <td>{parent ? `${parent.code} — ${parent.name}` : "—"}</td>
                      </tr>
                    );
                  })
                )}
              </tbody>
            </table>
          </div>
        </section>
      )}
      {!loading && tab === "Ledger setup" && (
        <section aria-labelledby="admin-ledger-heading">
          <h2 id="admin-ledger-heading" className={styles.heading}>
            Ledger setup
          </h2>
          <p className={styles.subheading}>Creates a ledger bound to the selected business ID (not the ledger ID).</p>
          {ledgerAttempt && <CreateAttemptNotice label="ledger" onDiscard={discardLedgerAttempt} />}
          <div className={styles.toolbar}>
            <div className={styles.field}>
              <label htmlFor="ledger-business">Business</label>
              <select
                id="ledger-business"
                value={ledgerBusinessId}
                disabled={ledgerAttempt != null}
                onChange={(e) => setLedgerBusinessId(e.target.value)}
              >
                <option value="">Select business</option>
                {activeBusinesses.map((b) => (
                  <option key={b.businessId} value={b.businessId}>
                    {b.name}
                  </option>
                ))}
              </select>
            </div>
            <div className={styles.field}>
              <label htmlFor="ledger-name">Display name</label>
              <input
                id="ledger-name"
                value={ledgerName}
                disabled={ledgerAttempt != null}
                onChange={(e) => setLedgerName(e.target.value)}
              />
            </div>
            <div className={styles.field}>
              <label htmlFor="ledger-direction">Direction</label>
              <select
                id="ledger-direction"
                value={ledgerDirection}
                disabled={ledgerAttempt != null}
                onChange={(e) => setLedgerDirection(e.target.value as "RECEIVABLE" | "PAYABLE")}
              >
                <option value="RECEIVABLE">RECEIVABLE</option>
                <option value="PAYABLE">PAYABLE</option>
              </select>
            </div>
          </div>
          <div className={styles.toolbar}>
            <div className={styles.field}>
              <label htmlFor="ledger-bank">Organization bank account</label>
              <p className={styles.subheading}>
                This maps an existing GL account as the organization bank account. Create it on the Accounts tab first.
              </p>
              <select
                id="ledger-bank"
                value={ledgerBankId}
                disabled={ledgerAttempt != null}
                onChange={(e) => setLedgerBankId(e.target.value)}
              >
                <option value="">Select account</option>
                {accounts.map((a) => (
                  <option key={a.id} value={a.id}>
                    {a.code} — {a.name}
                  </option>
                ))}
              </select>
            </div>
            <div className={styles.field}>
              <label htmlFor="ledger-primary">PRIMARY role account</label>
              <select
                id="ledger-primary"
                value={ledgerPrimaryId}
                disabled={ledgerAttempt != null}
                onChange={(e) => setLedgerPrimaryId(e.target.value)}
              >
                <option value="">Select account</option>
                {accounts.map((a) => (
                  <option key={a.id} value={a.id}>
                    {a.code} — {a.name}
                  </option>
                ))}
              </select>
            </div>
          </div>
          <div className={styles.toolbar}>
            <div className={styles.field}>
              <label htmlFor="ledger-sales">SALES (receivable)</label>
              <select
                id="ledger-sales"
                value={ledgerSalesId}
                disabled={ledgerAttempt != null}
                onChange={(e) => setLedgerSalesId(e.target.value)}
              >
                <option value="">Use PRIMARY</option>
                {accounts.map((a) => (
                  <option key={a.id} value={a.id}>
                    {a.code}
                  </option>
                ))}
              </select>
            </div>
            <div className={styles.field}>
              <label htmlFor="ledger-expense">EXPENSE (payable)</label>
              <select
                id="ledger-expense"
                value={ledgerExpenseId}
                disabled={ledgerAttempt != null}
                onChange={(e) => setLedgerExpenseId(e.target.value)}
              >
                <option value="">Use PRIMARY</option>
                {accounts.map((a) => (
                  <option key={a.id} value={a.id}>
                    {a.code}
                  </option>
                ))}
              </select>
            </div>
            <button type="button" className={styles.primaryButton} onClick={() => void createLedger()}>
              {ledgerAttempt ? "Retry ledger create" : "Create ledger"}
            </button>
          </div>
        </section>
      )}
      {!loading && tab === "Users" && usersTabVisible(capabilities) && organizationId && (
        <UsersSection
          canCreate={canOrgAdmin}
          organizationId={organizationId}
          organizationSlug={accessContext.organizations.find((org) => org.organizationId === organizationId)?.slug ?? ""}
          businesses={businesses}
          sessionId={sessionId}
          scope={scope}
        />
      )}
    </div>
  );
}

function adminCreateError(status: number, label: string): string {
  if (isAmbiguousAdminStatus(status) || status === 409) {
    return `The ${label} create may already have been accepted. Retry uses the same request. Discard it only when you intend to start a new one.`;
  }
  return `Could not create ${label}.`;
}

function CreateAttemptNotice({ label, onDiscard }: { label: string; onDiscard: () => void }) {
  return (
    <div className={styles.errorBox} role="status">
      <p>
        A {label} create is still unresolved. Retry sends the same request. The invitation token is not saved in this
        browser.
      </p>
      <button type="button" className={styles.secondaryButton} onClick={onDiscard}>
        Discard attempt
      </button>
    </div>
  );
}

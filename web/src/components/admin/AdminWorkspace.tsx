"use client";

import { useRouter } from "next/navigation";
import { useCallback, useEffect, useMemo, useState } from "react";
import { useShellScope } from "@/components/shell/ShellScopeProvider";
import { EmptyState } from "@/components/ui/EmptyState";
import { fetchAdminJson } from "@/lib/client/admin-fetch";
import { BusinessesTab } from "./BusinessesTab";
import { UserPanel } from "./UserPanel";
import { UsersTab } from "./UsersTab";
import type { AdminBusiness, AdminLedger, AdminUser, Notify } from "./admin-types";
import styles from "./Admin.module.css";

const TABS = ["Users", "Businesses & ledgers"] as const;
type Tab = (typeof TABS)[number];

type PanelState = { mode: "create" } | { mode: "edit"; userId: string } | null;

export function AdminWorkspace() {
  const router = useRouter();
  const { organizationId, scopeStatus, capabilities, accessContext } = useShellScope();
  // Administration is organization-wide: load every business the caller manages, not only the shell filter.
  const scope = useMemo(() => ({ organizationId, businessIds: [] as string[] }), [organizationId]);
  const organization = accessContext.organizations.find((o) => o.organizationId === organizationId);

  const isOrgAdmin = capabilities.includes("admin.organization");
  const isBusinessAdmin = capabilities.includes("admin.business");

  const [tab, setTab] = useState<Tab>("Users");
  const [loaded, setLoaded] = useState(false);
  const [loadError, setLoadError] = useState<string | null>(null);
  const [businesses, setBusinesses] = useState<AdminBusiness[]>([]);
  const [ledgers, setLedgers] = useState<AdminLedger[]>([]);
  const [users, setUsers] = useState<AdminUser[]>([]);
  const [notice, setNotice] = useState<{ message: string; tone: "success" | "error" } | null>(null);
  const [panel, setPanel] = useState<PanelState>(null);
  const [sessionId, setSessionId] = useState<string | null>(null);

  const notify = useCallback<Notify>((message, tone = "success") => setNotice({ message, tone }), []);

  const reload = useCallback(async () => {
    if (scopeStatus !== "ok" || !organizationId) return;
    const [biz, led, usr] = await Promise.all([
      fetchAdminJson<AdminBusiness[]>("/api/bff/admin/businesses/managed", scope),
      fetchAdminJson<AdminLedger[]>("/api/bff/financial/ledgers", scope),
      fetchAdminJson<AdminUser[]>("/api/bff/admin/users", scope),
    ]);
    if (!biz.ok) {
      setLoadError(
        biz.status === 403 ? "You do not have permission to administer this organization." : "Could not load administration data.",
      );
    } else {
      setLoadError(null);
      setBusinesses(biz.data);
    }
    if (led.ok) setLedgers(led.data);
    if (usr.ok) setUsers(usr.data);
    setLoaded(true);
  }, [organizationId, scope, scopeStatus]);

  useEffect(() => {
    // eslint-disable-next-line react-hooks/set-state-in-effect -- load admin data for the selected organization
    void reload();
  }, [reload]);

  useEffect(() => {
    void fetch("/api/bff/session", { credentials: "same-origin", cache: "no-store" })
      .then(async (response) => (response.ok ? response.json() : null))
      .then((body: { authenticated?: boolean; sessionId?: string } | null) => {
        if (body?.authenticated && body.sessionId) setSessionId(body.sessionId);
      });
  }, []);

  const onChanged = useCallback(
    (options?: { refreshScope?: boolean }) => {
      // New, renamed or archived businesses change the signed-in user's scope, which the shell reads on the server.
      if (options?.refreshScope) router.refresh();
      void reload();
    },
    [reload, router],
  );

  const activeBusinesses = useMemo(() => businesses.filter((b) => b.status === "ACTIVE"), [businesses]);
  const manageableBusinessIds = useMemo(() => new Set(activeBusinesses.map((b) => b.businessId)), [activeBusinesses]);
  const closePanel = useCallback(() => setPanel(null), []);

  if (scopeStatus === "forbidden") {
    return <EmptyState title="Access denied" description="Choose an organization you can administer." />;
  }
  if (!isOrgAdmin && !isBusinessAdmin) {
    return <EmptyState title="No administration access" description="Ask an organization admin for access." />;
  }

  const panelUser = panel?.mode === "edit" ? users.find((u) => u.userId === panel.userId) : undefined;

  return (
    <div className={styles.page}>
      <header className={styles.header}>
        <div>
          <h1 className={styles.title}>Administration</h1>
          <p className={styles.orgName}>{organization?.name ?? "Organization"}</p>
        </div>
        <div className={styles.tabs} role="tablist" aria-label="Administration sections">
          {TABS.map((label) => (
            <button
              key={label}
              type="button"
              role="tab"
              aria-selected={tab === label}
              className={styles.tab}
              onClick={() => {
                setTab(label);
                setNotice(null);
              }}
            >
              {label}
            </button>
          ))}
        </div>
      </header>

      {loadError ? (
        <p className={styles.alert} role="alert">
          {loadError}
        </p>
      ) : null}
      {notice ? (
        <p className={notice.tone === "error" ? styles.alert : styles.notice} role={notice.tone === "error" ? "alert" : "status"}>
          <span>{notice.message}</span>
          <button type="button" className={styles.dismiss} aria-label="Dismiss" onClick={() => setNotice(null)}>
            ×
          </button>
        </p>
      ) : null}

      {!loaded ? (
        <div className={styles.skeleton} aria-busy="true" aria-label="Loading administration data" />
      ) : tab === "Users" ? (
        <UsersTab
          users={users}
          businesses={activeBusinesses}
          ledgers={ledgers}
          canCreate={isOrgAdmin}
          onAdd={() => {
            setNotice(null);
            setPanel({ mode: "create" });
          }}
          onOpen={(user) => {
            setNotice(null);
            setPanel({ mode: "edit", userId: user.userId });
          }}
        />
      ) : (
        <BusinessesTab
          businesses={businesses}
          ledgers={ledgers}
          canCreateBusiness={isOrgAdmin}
          canArchive={isOrgAdmin}
          sessionId={sessionId}
          organizationId={organizationId ?? ""}
          scope={scope}
          notify={notify}
          onChanged={onChanged}
        />
      )}

      {panel && organizationId && (panel.mode === "create" || panelUser) ? (
        <UserPanel
          key={panel.mode === "edit" ? panel.userId : "create"}
          mode={panel.mode}
          user={panelUser}
          businesses={activeBusinesses}
          ledgers={ledgers}
          manageableBusinessIds={manageableBusinessIds}
          isOrgAdmin={isOrgAdmin}
          organizationId={organizationId}
          organizationSlug={organization?.slug ?? ""}
          sessionId={sessionId}
          scope={scope}
          notify={notify}
          onClose={closePanel}
          onSaved={() => {
            setPanel(null);
            void reload();
          }}
        />
      ) : null}
    </div>
  );
}

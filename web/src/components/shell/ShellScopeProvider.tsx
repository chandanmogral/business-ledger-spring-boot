"use client";

import { createContext, useCallback, useContext, useMemo, useState, type ReactNode } from "react";
import { usePathname, useRouter } from "next/navigation";
import type { SafeAccessContext, ScopeSelection } from "@/lib/access-context-shared";
import { capabilitiesWhileScopePending } from "@/lib/access-context-shared";
import { minimalNavigationCapabilities } from "@/lib/scope-capabilities";
import { AppShell } from "./AppShell";
import { NotificationBell } from "./NotificationBell";
import { ScopeSelectors } from "./ScopeSelectors";
import { navItemsForCapabilities } from "./nav-capabilities";

type ScopeStatus = "ok" | "forbidden" | "loading";

type ShellScopeContextValue = {
  accessContext: SafeAccessContext;
  organizationId: string | null;
  businessIds: string[];
  capabilities: string[];
  scopeStatus: ScopeStatus;
  setOrganizationId: (organizationId: string) => void;
  setBusinessIds: (businessIds: string[]) => void;
};

const ShellScopeContext = createContext<ShellScopeContextValue | null>(null);

export function useShellScope(): ShellScopeContextValue {
  const value = useContext(ShellScopeContext);
  if (!value) {
    throw new Error("ShellScopeProvider required");
  }
  return value;
}

type ShellScopeProviderProps = {
  accessContext: SafeAccessContext;
  initialScope: ScopeSelection;
  initialScopeStatus: ScopeStatus;
  initialCapabilities: string[];
  account?: ReactNode;
  children: ReactNode;
};

export function ShellScopeProvider({
  accessContext,
  account,
  children,
  initialScope,
  initialScopeStatus,
  initialCapabilities,
}: ShellScopeProviderProps) {
  const router = useRouter();
  const pathname = usePathname();
  const [scopeStatus, setScopeStatus] = useState<ScopeStatus>(initialScopeStatus);
  const [scope, setScope] = useState<ScopeSelection>(initialScope);
  const [capabilities, setCapabilities] = useState<string[]>(initialCapabilities);

  const organizations = accessContext.organizations;
  const activeOrg =
    organizations.find((o) => o.organizationId === scope.organizationId) ?? organizations[0] ?? null;

  const pushScope = useCallback(
    async (nextScope: ScopeSelection) => {
      const params = new URLSearchParams(window.location.search);
      if (nextScope.organizationId) {
        params.set("org", nextScope.organizationId);
      } else {
        params.delete("org");
      }
      if (nextScope.businessIds.length > 0) {
        params.set("business", nextScope.businessIds.join(","));
      } else {
        params.delete("business");
      }
      params.delete("page");
      const query = params.toString();
      const href = query ? `${pathname}?${query}` : pathname;
      router.replace(href);
      setScopeStatus("loading");
      setCapabilities(capabilitiesWhileScopePending());
      try {
        const response = await fetch("/api/bff/access-context/scope", {
          method: "POST",
          headers: { "Content-Type": "application/json" },
          credentials: "same-origin",
          cache: "no-store",
          body: JSON.stringify(nextScope),
        });
        if (!response.ok) {
          setScopeStatus("forbidden");
          setCapabilities(minimalNavigationCapabilities());
          return;
        }
        const body = (await response.json()) as {
          scope: ScopeSelection;
          effectiveCapabilities: string[];
        };
        setScope(body.scope);
        setCapabilities(body.effectiveCapabilities);
        setScopeStatus("ok");
      } catch {
        setScopeStatus("forbidden");
        setCapabilities(minimalNavigationCapabilities());
      }
    },
    [pathname, router],
  );

  const setOrganizationId = useCallback(
    (organizationId: string) => {
      void pushScope({ organizationId, businessIds: [] });
    },
    [pushScope],
  );

  const setBusinessIds = useCallback(
    (businessIds: string[]) => {
      void pushScope({
        organizationId: activeOrg?.organizationId ?? scope.organizationId,
        businessIds,
      });
    },
    [activeOrg?.organizationId, pushScope, scope.organizationId],
  );

  const navCapabilities = useMemo(() => {
    if (scopeStatus === "loading" || scopeStatus === "forbidden") {
      return minimalNavigationCapabilities();
    }
    return capabilities;
  }, [capabilities, scopeStatus]);

  const navItems = navItemsForCapabilities(navCapabilities, pathname);

  const value: ShellScopeContextValue = {
    accessContext,
    organizationId: scope.organizationId,
    businessIds: scope.businessIds,
    capabilities: navCapabilities,
    scopeStatus,
    setOrganizationId,
    setBusinessIds,
  };

  return (
    <ShellScopeContext.Provider value={value}>
      <AppShell
        account={account}
        notifications={
          <NotificationBell key={scope.organizationId ?? "none"} organizationId={scope.organizationId} scopeStatus={scopeStatus} />
        }
        navItems={navItems}
        scopeBar={
          <>
            <ScopeSelectors
              organizations={organizations.map((o) => ({
                organizationId: o.organizationId,
                name: o.name,
                slug: o.slug,
              }))}
              businesses={(activeOrg?.businesses ?? []).map((b) => ({
                businessId: b.businessId,
                name: b.name,
              }))}
              organizationId={scope.organizationId}
              businessIds={scope.businessIds}
              disabled={scopeStatus === "loading"}
              onOrganizationChange={setOrganizationId}
              onBusinessChange={setBusinessIds}
            />
            <p className="bl-sr-only" role="status">
              {scopeStatus === "forbidden"
                ? "Selected scope is not allowed. Choose assigned organizations and businesses."
                : scopeStatus === "loading"
                  ? "Validating scope…"
                  : activeOrg == null
                    ? "No organization selected"
                    : scope.businessIds.length === 0
                      ? `Viewing all businesses you can access in ${activeOrg.name}`
                      : `Viewing ${scope.businessIds.length} selected businesses in ${activeOrg.name}`}
            </p>
            {scopeStatus === "forbidden" ? (
              <p role="alert" className="shell-scope-alert">
                Selected scope is not allowed. Choose assigned organizations and businesses.
              </p>
            ) : null}
          </>
        }
      >
        {children}
      </AppShell>
    </ShellScopeContext.Provider>
  );
}
"use client";

import { useEffect, useState } from "react";
import { useShellScope } from "@/components/shell/ShellScopeProvider";
import { AccountSection, type AccountView } from "./AccountSection";
import { OrganizationSection } from "./OrganizationSection";
import { PreferencesSection } from "./PreferencesSection";
import { SecuritySection } from "./SecuritySection";
import { failureText, getJson } from "./settings-fetch";
import styles from "./settings.module.css";

const ROLE_LABELS: Record<string, string> = {
  ORG_ADMIN: "Organization admin",
  MEMBER: "Member",
  BUSINESS_ADMIN: "Business admin",
  LEDGER_LOGGER: "Ledger logger",
  LEDGER_VIEWER: "Ledger viewer",
};

function roleLabel(role: string | null): string {
  return role ? (ROLE_LABELS[role] ?? role) : "";
}

/**
 * Settings for whoever is signed in. Everyone manages their own account, sign-in methods and reminders.
 * Organization configuration appears only for an organization admin of the organization in scope.
 */
export function SettingsPage() {
  const { accessContext, organizationId } = useShellScope();
  const [account, setAccount] = useState<AccountView | null>(null);
  const [loadError, setLoadError] = useState<string | null>(null);
  const [refreshKey, setRefreshKey] = useState(0);
  const [active, setActive] = useState("account");

  useEffect(() => {
    let cancelled = false;
    void getJson<AccountView>("/api/bff/account/profile").then((result) => {
      if (cancelled) {
        return;
      }
      if (result.ok) {
        setAccount(result.data);
        setLoadError(null);
      } else {
        setLoadError(failureText(result, "Your account could not be loaded. Refresh to try again."));
      }
    });
    return () => {
      cancelled = true;
    };
  }, [refreshKey]);

  const scopedOrganization = accessContext.organizations.find((org) => org.organizationId === organizationId) ?? null;
  const isOrganizationAdmin = scopedOrganization?.orgRole === "ORG_ADMIN";
  const isAnyOrganizationAdmin = accessContext.organizations.some((org) => org.orgRole === "ORG_ADMIN");

  const access = accessContext.organizations.map((org) => ({
    organization: org.name,
    role: roleLabel(org.orgRole),
    // Organization admins can work in every business of their organization without a per-business role.
    businesses:
      org.orgRole === "ORG_ADMIN"
        ? org.businesses.map((business) => business.name)
        : org.businesses
            .filter((business) => business.businessRole)
            .map((business) => `${business.name}: ${roleLabel(business.businessRole)}`),
    allBusinesses: org.orgRole === "ORG_ADMIN",
  }));

  const sections = [
    { id: "account", label: "My account" },
    { id: "security", label: "Sign-in & security" },
    { id: "preferences", label: "Preferences" },
    ...(isOrganizationAdmin ? [{ id: "organization", label: "Organization", admin: true }] : []),
  ];

  // Highlights the section in view as the page scrolls.
  useEffect(() => {
    if (!account || typeof IntersectionObserver === "undefined") {
      return;
    }
    const observer = new IntersectionObserver(
      (entries) => {
        const visible = entries.filter((entry) => entry.isIntersecting).sort((a, b) => a.boundingClientRect.top - b.boundingClientRect.top);
        if (visible[0]) {
          setActive(visible[0].target.id);
        }
      },
      { rootMargin: "0px 0px -60% 0px" },
    );
    for (const id of ["account", "security", "preferences", "organization"]) {
      const element = document.getElementById(id);
      if (element) {
        observer.observe(element);
      }
    }
    return () => observer.disconnect();
  }, [account, isOrganizationAdmin]);

  return (
    <main className={styles.page}>
      <header className={styles.header}>
        <h1>Settings</h1>
        <p>
          {isOrganizationAdmin
            ? `Your account, and configuration for ${scopedOrganization?.name ?? "this organization"}.`
            : "Your account, sign-in methods and reminders."}
        </p>
      </header>
      {loadError ? <p className={styles.error} role="alert">{loadError}</p> : null}
      {!account && !loadError ? <p className={styles.muted}>Loading settings…</p> : null}
      {account ? (
        <div className={styles.layout}>
          <nav aria-label="Settings sections">
            <ul className={styles.index}>
              {sections.map((section) => (
                <li key={section.id} className={active === section.id ? styles.indexActive : undefined}>
                  <a href={`#${section.id}`} aria-current={active === section.id ? "location" : undefined} onClick={() => setActive(section.id)}>
                    {section.label}
                    {"admin" in section ? <span className={styles.adminTag}>Admin</span> : null}
                  </a>
                </li>
              ))}
            </ul>
          </nav>
          <div className={styles.sections}>
            <AccountSection account={account} onSaved={setAccount} access={access} />
            <SecuritySection hasPassword={account.hasPassword} onChanged={() => setRefreshKey((key) => key + 1)} />
            <PreferencesSection showWalkthrough={isAnyOrganizationAdmin} refreshKey={refreshKey} />
            {isOrganizationAdmin && scopedOrganization ? (
              <OrganizationSection
                key={scopedOrganization.organizationId}
                organizationId={scopedOrganization.organizationId}
                organizationName={scopedOrganization.name}
              />
            ) : null}
          </div>
        </div>
      ) : null}
    </main>
  );
}

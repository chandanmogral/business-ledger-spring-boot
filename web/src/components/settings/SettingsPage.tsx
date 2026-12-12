"use client";

import { useEffect, useRef, useState, type MouseEvent } from "react";
import { useShellScope } from "@/components/shell/ShellScopeProvider";
import { AccountSection, type AccountView } from "./AccountSection";
import { ConfigurationSection } from "./ConfigurationSection";
import { NotificationsSection } from "./NotificationsSection";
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
  // While a menu click scrolls the page, scroll tracking must not move the highlight elsewhere.
  const scrollingTo = useRef<string | null>(null);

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
    ...(isOrganizationAdmin
      ? [
          { id: "organization", label: "Organization", admin: true },
          { id: "configuration", label: "Configuration", admin: true },
        ]
      : []),
  ];

  // Highlights the section in view as the page scrolls.
  useEffect(() => {
    if (!account || typeof IntersectionObserver === "undefined") {
      return;
    }
    const observer = new IntersectionObserver(
      (entries) => {
        const visible = entries.filter((entry) => entry.isIntersecting).sort((a, b) => a.boundingClientRect.top - b.boundingClientRect.top);
        if (visible[0] && scrollingTo.current === null) {
          setActive(visible[0].target.id);
        }
      },
      { rootMargin: "0px 0px -60% 0px" },
    );
    for (const id of ["account", "security", "preferences", "organization", "configuration"]) {
      const element = document.getElementById(id);
      if (element) {
        observer.observe(element);
      }
    }
    // A scroll the user starts themselves (wheel, touch, keys) hands the highlight back to scroll tracking.
    const release = () => {
      scrollingTo.current = null;
    };
    window.addEventListener("wheel", release, { passive: true });
    window.addEventListener("touchmove", release, { passive: true });
    window.addEventListener("keydown", release);
    return () => {
      observer.disconnect();
      window.removeEventListener("wheel", release);
      window.removeEventListener("touchmove", release);
      window.removeEventListener("keydown", release);
    };
  }, [account, isOrganizationAdmin]);

  // Classes for the highlighted section card.
  useEffect(() => {
    const element = document.getElementById(active);
    element?.classList.add(styles.cardActive);
    return () => element?.classList.remove(styles.cardActive);
  }, [active, account, isOrganizationAdmin]);

  function openSection(event: MouseEvent<HTMLAnchorElement>, id: string) {
    const element = document.getElementById(id);
    if (!element) {
      return;
    }
    event.preventDefault();
    scrollingTo.current = id;
    setActive(id);
    const reduceMotion = window.matchMedia("(prefers-reduced-motion: reduce)").matches;
    element.scrollIntoView({ behavior: reduceMotion ? "auto" : "smooth", block: "start" });
    history.replaceState(null, "", `${location.pathname}${location.search}#${id}`);
    // Move keyboard focus to the section without scrolling again.
    element.setAttribute("tabindex", "-1");
    element.focus({ preventScroll: true });
  }

  return (
    <main className={styles.page}>
      <div className={styles.layout}>
        {/* Heading and menu stay pinned on the left while the sections scroll on the right. */}
        <div className={styles.indexNav}>
          <h1 className={styles.title}>Settings</h1>
          {account ? (
            <nav aria-label="Settings sections">
              <ul className={styles.index}>
                {sections.map((section) => (
                  <li key={section.id} className={active === section.id ? styles.indexActive : undefined}>
                    <a
                      href={`#${section.id}`}
                      aria-current={active === section.id ? "location" : undefined}
                      onClick={(event) => openSection(event, section.id)}
                    >
                      {section.label}
                      {"admin" in section ? <span className={styles.adminTag}>Admin</span> : null}
                    </a>
                  </li>
                ))}
              </ul>
            </nav>
          ) : null}
        </div>
        <div className={styles.sections}>
          {loadError ? <p className={styles.error} role="alert">{loadError}</p> : null}
          {!account && !loadError ? <p className={styles.muted}>Loading settings…</p> : null}
          {account ? (
            <>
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
              {isOrganizationAdmin && scopedOrganization ? (
                <ConfigurationSection key={`cfg-${scopedOrganization.organizationId}`} organizationId={scopedOrganization.organizationId} />
              ) : null}
              {isOrganizationAdmin && scopedOrganization ? (
                <NotificationsSection key={`ntf-${scopedOrganization.organizationId}`} organizationId={scopedOrganization.organizationId} />
              ) : null}
            </>
          ) : null}
        </div>
      </div>
    </main>
  );
}

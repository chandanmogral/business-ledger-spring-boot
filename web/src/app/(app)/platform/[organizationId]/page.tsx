"use client";

import Link from "next/link";
import { useParams } from "next/navigation";
import { useCallback, useEffect, useState } from "react";
import { OrganizationStatusPanel } from "@/components/platform/OrganizationStatusPanel";
import { RegistrationForm } from "@/components/platform/RegistrationForm";
import styles from "@/components/platform/platform.module.css";
import { describePlatformError, type PlatformOrganizationDetail } from "@/lib/platform-organizations";

type LoadResult = { ok: true; detail: PlatformOrganizationDetail } | { ok: false; error: string };

async function fetchDetail(organizationId: string): Promise<LoadResult> {
  try {
    const response = await fetch(`/api/bff/platform/organizations/${encodeURIComponent(organizationId)}`, {
      credentials: "same-origin",
      cache: "no-store",
    });
    const body = (await response.json().catch(() => null)) as ({ code?: string } & Partial<PlatformOrganizationDetail>) | null;
    if (response.ok && body?.organization) {
      return { ok: true, detail: body as PlatformOrganizationDetail };
    }
    if (response.status === 403 || response.status === 400) {
      return { ok: false, error: "This organization was not found, or you are not allowed to manage it." };
    }
    return { ok: false, error: describePlatformError(body?.code, "The organization could not be loaded. Try again.") };
  } catch {
    return { ok: false, error: describePlatformError("UPSTREAM_UNAVAILABLE", "The organization could not be loaded.") };
  }
}

export default function EditPlatformOrganizationPage() {
  const { organizationId } = useParams<{ organizationId: string }>();
  const [detail, setDetail] = useState<PlatformOrganizationDetail | null>(null);
  const [loadError, setLoadError] = useState<string | null>(null);
  // Remounts the form when the organization becomes blocked, so it locks at once. Suspending keeps unsaved edits.
  const [version, setVersion] = useState(0);

  const apply = useCallback((result: LoadResult) => {
    if (result.ok) {
      setLoadError(null);
      setDetail(result.detail);
      if (result.detail.organization.status === "PERMANENTLY_BLOCKED") {
        setVersion((current) => current + 1);
      }
    } else {
      setLoadError(result.error);
    }
  }, []);

  const reload = useCallback(async () => {
    apply(await fetchDetail(organizationId));
  }, [apply, organizationId]);

  useEffect(() => {
    let cancelled = false;
    void fetchDetail(organizationId).then((result) => {
      if (!cancelled) {
        apply(result);
      }
    });
    return () => {
      cancelled = true;
    };
  }, [apply, organizationId]);

  const name = detail?.organization.name ?? "Organization";
  const blocked = detail?.organization.status === "PERMANENTLY_BLOCKED";

  return (
    <main className={styles.page}>
      <nav aria-label="Breadcrumb" className={styles.breadcrumb}>
        <Link href="/platform">Organizations</Link>
        <span aria-hidden="true"> / </span>
        <span aria-current="page">{blocked ? name : `Edit ${name}`}</span>
      </nav>
      <header className={styles.pageHeader}>
        <p className={styles.eyebrow}>Platform administration</p>
        <h1>{detail ? (blocked ? name : `Edit ${name}`) : "Edit Organization"}</h1>
        {detail ? (
          <p>
            <span className={styles.slug}>{detail.organization.slug}</span> · The organization name, slug and administrator username
            cannot be changed.
          </p>
        ) : null}
      </header>

      {loadError ? <p className={styles.errorBanner} role="alert">{loadError}</p> : null}
      {!detail && !loadError ? <p className={styles.muted}>Loading organization…</p> : null}

      {detail ? (
        <>
          <OrganizationStatusPanel
            organization={detail.organization}
            onChanged={reload}
          />
          <RegistrationForm
            key={version}
            mode="edit"
            detail={detail}
            cancelHref="/platform"
            onSaved={(saved) => setDetail(saved)}
          />
        </>
      ) : null}
    </main>
  );
}

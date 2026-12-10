"use client";

import Link from "next/link";
import { useCallback, useEffect, useState } from "react";
import { takeCreatedFlash } from "@/components/platform/created-flash";
import { OrganizationList } from "@/components/platform/OrganizationList";
import type { PlatformOrganization } from "@/lib/platform-organizations";
import styles from "@/components/platform/platform.module.css";

async function fetchOrganizations(): Promise<PlatformOrganization[] | null> {
  try {
    const response = await fetch("/api/bff/platform/organizations", { credentials: "same-origin", cache: "no-store" });
    return response.ok ? ((await response.json()) as PlatformOrganization[]) : null;
  } catch {
    return null;
  }
}

const LOAD_ERROR = "Organizations could not be loaded. Refresh the page to try again.";

export default function PlatformPage() {
  const [rows, setRows] = useState<PlatformOrganization[]>([]);
  const [loading, setLoading] = useState(true);
  const [loadError, setLoadError] = useState<string | null>(null);
  const [created, setCreated] = useState<string | null>(null);

  const load = useCallback(async () => {
    const result = await fetchOrganizations();
    if (result) {
      setRows(result);
      setLoadError(null);
    } else {
      setLoadError(LOAD_ERROR);
    }
    setLoading(false);
  }, []);

  useEffect(() => {
    let cancelled = false;
    const flash = takeCreatedFlash();
    void fetchOrganizations().then((result) => {
      if (cancelled) {
        return;
      }
      if (result) {
        setRows(result);
      } else {
        setLoadError(LOAD_ERROR);
      }
      setCreated(flash);
      setLoading(false);
    });
    return () => {
      cancelled = true;
    };
  }, []);

  return (
    <main className={styles.page}>
      <header className={`${styles.pageHeader} ${styles.pageHeaderWithAction}`}>
        <div>
          <p className={styles.eyebrow}>Platform administration</p>
          <h1>Customer organizations</h1>
          <p>
            Manage access status and track billing. This workspace shows organization metadata only — never ledgers, balances,
            reports or exports.
          </p>
        </div>
        <Link href="/platform/new" className={styles.primaryButton}>
          <span aria-hidden="true">+</span>Add Organization
        </Link>
      </header>
      {created ? (
        <p className={styles.successBanner} role="status">
          <strong>Organization created.</strong> {created}
        </p>
      ) : null}
      <OrganizationList rows={rows} loading={loading} loadError={loadError} onChanged={load} />
    </main>
  );
}

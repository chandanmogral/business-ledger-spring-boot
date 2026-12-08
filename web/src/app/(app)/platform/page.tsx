"use client";

import { FormEvent, useEffect, useState } from "react";
import { getCsrfToken } from "@/lib/client/session-client";
import styles from "./platform.module.css";

type OrganizationRow = {
  id: string;
  name: string;
  slug: string;
  status: "ACTIVE" | "SUSPENDED";
};

export default function PlatformPage() {
  const [rows, setRows] = useState<OrganizationRow[]>([]);
  const [message, setMessage] = useState<string | null>(null);
  const [acceptancePath, setAcceptancePath] = useState<string | null>(null);
  const [name, setName] = useState("");
  const [slug, setSlug] = useState("");
  const [adminEmail, setAdminEmail] = useState("");
  const [adminDisplayName, setAdminDisplayName] = useState("");

  async function load() {
    const response = await fetch("/api/bff/platform/organizations", { credentials: "same-origin" });
    if (!response.ok) {
      setMessage("Platform organizations are unavailable.");
      return;
    }
    setRows((await response.json()) as OrganizationRow[]);
  }

  useEffect(() => {
    let cancelled = false;
    void (async () => {
      const response = await fetch("/api/bff/platform/organizations", { credentials: "same-origin" });
      if (cancelled) {
        return;
      }
      if (!response.ok) {
        setMessage("Platform organizations are unavailable.");
        return;
      }
      setRows((await response.json()) as OrganizationRow[]);
    })();
    return () => {
      cancelled = true;
    };
  }, []);

  async function onCreate(event: FormEvent) {
    event.preventDefault();
    const csrf = getCsrfToken();
    if (!csrf) {
      setMessage("Refresh the page and try again.");
      return;
    }
    setAcceptancePath(null);
    const response = await fetch("/api/bff/platform/organizations", {
      method: "POST",
      credentials: "same-origin",
      headers: { "Content-Type": "application/json", "X-CSRF-Token": csrf },
      body: JSON.stringify({ name, slug, adminEmail, adminDisplayName }),
    });
    if (!response.ok) {
      setMessage("Organization was not created.");
      return;
    }
    const created = (await response.json()) as { acceptancePath?: string };
    setAcceptancePath(created.acceptancePath ?? null);
    setMessage("Organization created. Copy the invitation link now. It is not shown again.");
    setName("");
    setSlug("");
    setAdminEmail("");
    setAdminDisplayName("");
    await load();
  }

  async function updateRow(row: OrganizationRow, patch: { name?: string; status?: string }) {
    const csrf = getCsrfToken();
    if (!csrf) {
      return;
    }
    const response = await fetch(`/api/bff/platform/organizations/${row.id}`, {
      method: "PATCH",
      credentials: "same-origin",
      headers: { "Content-Type": "application/json", "X-CSRF-Token": csrf },
      body: JSON.stringify(patch),
    });
    setMessage(response.ok ? "Organization updated." : "Organization was not updated.");
    await load();
  }

  return (
    <main className={styles.page}>
      <h1>Platform organizations</h1>
      <p>Customer metadata only. This workspace does not open ledgers, balances, reports, or exports.</p>
      {message ? <p role="status">{message}</p> : null}
      {acceptancePath ? (
        <p>
          Invitation link: <code>{acceptancePath}</code>
        </p>
      ) : null}
      <form className={styles.form} onSubmit={(event) => void onCreate(event)}>
        <label>
          Organization name
          <input value={name} onChange={(event) => setName(event.target.value)} required />
        </label>
        <label>
          Slug
          <input value={slug} onChange={(event) => setSlug(event.target.value)} required />
        </label>
        <label>
          First admin email
          <input type="email" value={adminEmail} onChange={(event) => setAdminEmail(event.target.value)} required />
        </label>
        <label>
          First admin name
          <input value={adminDisplayName} onChange={(event) => setAdminDisplayName(event.target.value)} required />
        </label>
        <button type="submit">Create organization</button>
      </form>
      <ul className={styles.list}>
        {rows.map((row) => (
          <li key={row.id}>
            <strong>{row.name}</strong> ({row.slug}) {row.status}
            <button
              type="button"
              onClick={() =>
                void updateRow(row, {
                  name: row.name,
                  status: row.status === "ACTIVE" ? "SUSPENDED" : "ACTIVE",
                })
              }
            >
              {row.status === "ACTIVE" ? "Suspend" : "Activate"}
            </button>
          </li>
        ))}
      </ul>
    </main>
  );
}

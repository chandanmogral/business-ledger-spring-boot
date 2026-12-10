"use client";

import Link from "next/link";
import { useRouter } from "next/navigation";
import { storeCreatedFlash } from "@/components/platform/created-flash";
import { RegistrationForm } from "@/components/platform/RegistrationForm";
import styles from "@/components/platform/platform.module.css";

export default function NewPlatformOrganizationPage() {
  const router = useRouter();

  return (
    <main className={styles.page}>
      <nav aria-label="Breadcrumb" className={styles.breadcrumb}>
        <Link href="/platform">Organizations</Link>
        <span aria-hidden="true"> / </span>
        <span aria-current="page">Add Organization</span>
      </nav>
      <header className={styles.pageHeader}>
        <p className={styles.eyebrow}>Platform administration</p>
        <h1>Add Organization</h1>
        <p>
          Creates the customer organization and its first administrator in one step. Address and billing details are platform
          records only and never appear in the organization’s ledgers or reports.
        </p>
      </header>
      <RegistrationForm
        cancelHref="/platform"
        onCreated={(created) => {
          storeCreatedFlash(created);
          router.push("/platform");
        }}
      />
    </main>
  );
}

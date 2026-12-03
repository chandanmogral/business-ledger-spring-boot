"use client";

import { useShellScope } from "@/components/shell/ShellScopeProvider";
import styles from "./FinancialLayout.module.css";

export function ScopeContextBanner() {
  const { accessContext, organizationId, businessIds } = useShellScope();
  const org = accessContext.organizations.find((item) => item.organizationId === organizationId);
  if (!org) {
    return null;
  }
  const businessLabels =
    businessIds.length === 0
      ? "All businesses you can access"
      : org.businesses
          .filter((business) => businessIds.includes(business.businessId))
          .map((business) => business.name)
          .join(", ");
  return (
    <p className={styles.contextBanner} role="status">
      <strong>{org.name}</strong> — {businessLabels}
    </p>
  );
}
"use client";

import styles from "./ScopeSelectors.module.css";

export type ScopeOrgOption = {
  organizationId: string;
  name: string;
  slug: string;
};

export type ScopeBusinessOption = {
  businessId: string;
  name: string;
};

type ScopeSelectorsProps = {
  organizations: ScopeOrgOption[];
  businesses: ScopeBusinessOption[];
  organizationId: string | null;
  businessIds: string[];
  disabled?: boolean;
  onOrganizationChange: (organizationId: string) => void;
  onBusinessChange: (businessIds: string[]) => void;
};

export function ScopeSelectors({
  organizations,
  businesses,
  organizationId,
  businessIds,
  disabled,
  onOrganizationChange,
  onBusinessChange,
}: ScopeSelectorsProps) {
  const orgValue = organizationId ?? "";
  return (
    <div className={styles.row} aria-label="Workspace scope">
      <label className={styles.field}>
        <span className={styles.label}>Organization</span>
        <select
          className={styles.select}
          value={orgValue}
          disabled={disabled || organizations.length === 0}
          onChange={(event) => onOrganizationChange(event.target.value)}
        >
          {organizations.length === 0 ? <option value="">No organizations</option> : null}
          {organizations.map((org) => (
            <option key={org.organizationId} value={org.organizationId}>
              {org.name}
            </option>
          ))}
        </select>
      </label>
      <fieldset className={styles.businessFieldset} disabled={disabled || businesses.length === 0}>
        <legend className={styles.label}>Businesses</legend>
        {businesses.length === 0 ? (
          <p className={styles.empty} role="status">
            No businesses in this organization yet.
          </p>
        ) : (
          <ul className={styles.businessList}>
            {businesses.map((business) => {
              const checked = businessIds.includes(business.businessId);
              return (
                <li key={business.businessId}>
                  <label className={styles.checkboxLabel}>
                    <input
                      type="checkbox"
                      checked={checked}
                      onChange={(event) => {
                        const next = new Set(businessIds);
                        if (event.target.checked) {
                          next.add(business.businessId);
                        } else {
                          next.delete(business.businessId);
                        }
                        onBusinessChange([...next]);
                      }}
                    />
                    <span>{business.name}</span>
                  </label>
                </li>
              );
            })}
          </ul>
        )}
      </fieldset>
    </div>
  );
}
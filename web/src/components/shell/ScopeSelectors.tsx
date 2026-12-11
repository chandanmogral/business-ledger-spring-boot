"use client";

import { toggleBusinessSelection } from "./business-toggle";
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

/**
 * Organization picker plus business chips. "All businesses" shows every business; each business chip toggles on
 * and off, so several can be selected with one click each. Selection only narrows the view; it never grants access.
 */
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
  const allIds = businesses.map((business) => business.businessId);
  const selectedIds = businessIds.filter((id) => allIds.includes(id));
  const allSelected = selectedIds.length === 0;
  const selectedNames = businesses.filter((business) => selectedIds.includes(business.businessId)).map((b) => b.name);

  return (
    <div className={styles.wrap}>
      {organizations.length > 1 ? (
        <label className={styles.orgField}>
          <span className="bl-sr-only">Organization</span>
          <select
            className={styles.select}
            aria-label="Organization"
            value={orgValue}
            disabled={disabled || organizations.length === 0}
            onChange={(event) => onOrganizationChange(event.target.value)}
          >
            {organizations.map((org) => (
              <option key={org.organizationId} value={org.organizationId}>
                {org.name}
              </option>
            ))}
          </select>
        </label>
      ) : null}

      <div className={styles.businessBlock}>
        {businesses.length === 0 ? (
          <p className={styles.empty} role="status">
            No businesses in this organization yet.
          </p>
        ) : (
          <div className={styles.businessRow}>
            <span className={styles.businessLabel} id="business-scope-label">
              Business
            </span>
            <div
              className={styles.segment}
              role="group"
              aria-labelledby="business-scope-label"
              aria-describedby="business-scope-help"
            >
              <button
                type="button"
                aria-pressed={allSelected}
                className={styles.option}
                disabled={disabled}
                onClick={() => onBusinessChange([])}
              >
                All businesses
              </button>
              {businesses.map((business) => (
                <button
                  key={business.businessId}
                  type="button"
                  aria-pressed={selectedIds.includes(business.businessId)}
                  className={styles.option}
                  disabled={disabled}
                  onClick={() => onBusinessChange(toggleBusinessSelection(selectedIds, business.businessId, allIds))}
                >
                  {business.name}
                </button>
              ))}
            </div>
            <span id="business-scope-help" className="bl-sr-only">
              Select one or more businesses; select a business again to remove it.
            </span>
            <span className="bl-sr-only" role="status">
              {allSelected ? "Showing all businesses." : `Showing ${selectedNames.join(", ")}.`}
            </span>
          </div>
        )}
      </div>
    </div>
  );
}

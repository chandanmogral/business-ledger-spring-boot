"use client";

import { useState, type FormEvent, type KeyboardEvent } from "react";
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
  const [multiError, setMultiError] = useState<string | null>(null);
  const orgValue = organizationId ?? "";
  const allowedIds = new Set(businesses.map((business) => business.businessId));
  const selectedIds = businessIds.filter((id) => allowedIds.has(id));
  const singleId = selectedIds.length === 1 ? selectedIds[0] : null;
  const allSelected = selectedIds.length === 0;
  const multiSelected = selectedIds.length > 1;
  const options = ["all", ...businesses.map((business) => business.businessId)];

  function selectSingle(choice: string) {
    setMultiError(null);
    if (choice === "all") {
      onBusinessChange([]);
      return;
    }
    if (!allowedIds.has(choice)) {
      return;
    }
    onBusinessChange([choice]);
  }

  function onRadioKeyDown(event: KeyboardEvent<HTMLDivElement>) {
    const current = singleId ?? "all";
    const index = Math.max(0, options.indexOf(current));
    let next = index;
    if (event.key === "ArrowRight" || event.key === "ArrowDown") {
      next = (index + 1) % options.length;
    } else if (event.key === "ArrowLeft" || event.key === "ArrowUp") {
      next = (index - 1 + options.length) % options.length;
    } else if (event.key === "Home") {
      next = 0;
    } else if (event.key === "End") {
      next = options.length - 1;
    } else {
      return;
    }
    event.preventDefault();
    const button = event.currentTarget.querySelectorAll<HTMLButtonElement>('[role="radio"]')[next];
    selectSingle(options[next] ?? "all");
    button?.focus();
  }

  function onApplyMultiple(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    const selected = new FormData(event.currentTarget)
      .getAll("businessId")
      .map(String)
      .filter((id) => allowedIds.has(id));
    if (selected.length === businesses.length) {
      setMultiError(null);
      onBusinessChange([]);
      return;
    }
    if (selected.length < 2) {
      setMultiError("Choose at least two businesses, or use the row above for one business or all businesses.");
      return;
    }
    setMultiError(null);
    onBusinessChange(selected);
  }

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
            role="radiogroup"
            aria-labelledby="business-scope-label"
            aria-describedby={multiSelected ? "business-scope-multi" : undefined}
            onKeyDown={onRadioKeyDown}
          >
            <button
              type="button"
              role="radio"
              aria-checked={allSelected}
              tabIndex={allSelected || multiSelected ? 0 : -1}
              className={styles.option}
              disabled={disabled}
              onClick={() => selectSingle("all")}
            >
              All businesses
            </button>
            {businesses.map((business) => {
              const checked = singleId === business.businessId;
              return (
                <button
                  key={business.businessId}
                  type="button"
                  role="radio"
                  aria-checked={checked}
                  tabIndex={checked ? 0 : -1}
                  className={styles.option}
                  disabled={disabled}
                  onClick={() => selectSingle(business.businessId)}
                >
                  {business.name}
                </button>
              );
            })}
          </div>
          </div>
        )}
        {multiSelected ? (
          <p id="business-scope-multi" className={styles.multiStatus} role="status">
            {selectedIds.length} businesses selected. All businesses means every business you can access.
          </p>
        ) : null}
        {businesses.length > 2 ? (
          <details className={styles.multi}>
            <summary className={multiSelected ? styles.summaryActive : undefined}>Select multiple businesses</summary>
            <form className={styles.multiForm} key={selectedIds.join("|")} onSubmit={onApplyMultiple}>
              <p className={styles.multiHelp}>
                Choose two or more businesses you can access. This limits the current view. It does not grant access to
                any other business.
              </p>
              <ul className={styles.multiList}>
                {businesses.map((business) => (
                  <li key={business.businessId}>
                    <label className={styles.check}>
                      <input
                        type="checkbox"
                        name="businessId"
                        value={business.businessId}
                        defaultChecked={selectedIds.includes(business.businessId)}
                      />
                      <span>{business.name}</span>
                    </label>
                  </li>
                ))}
              </ul>
              {multiError ? (
                <p className={styles.multiError} role="alert">
                  {multiError}
                </p>
              ) : null}
              <button type="submit" className={styles.apply} disabled={disabled}>
                Apply businesses
              </button>
            </form>
          </details>
        ) : null}
      </div>
    </div>
  );
}

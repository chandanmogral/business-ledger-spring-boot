"use client";

import { BUSINESS_ACCESS_ROLES, type BusinessAccessRole, type ProvisionAssignment } from "@/lib/admin/provision-user";
import type { AdminBusiness, AdminLedger } from "./admin-types";
import styles from "./Admin.module.css";

/**
 * Per-business access: switch a business on, pick the access level, and give every ledger or only some.
 * Businesses not in `editable` are shown read-only (for example a business admin of another business).
 */
export function AccessEditor(props: {
  businesses: AdminBusiness[];
  ledgers: AdminLedger[];
  value: Record<string, ProvisionAssignment>;
  onChange: (next: Record<string, ProvisionAssignment>) => void;
  canGrantBusinessAdmin: boolean;
  editable: (businessId: string) => boolean;
}) {
  const { value, onChange } = props;

  function update(businessId: string, patch: Partial<ProvisionAssignment> | null) {
    const next = { ...value };
    if (patch === null) {
      delete next[businessId];
    } else {
      next[businessId] = {
        ...(value[businessId] ?? { businessId, role: "LEDGER_VIEWER", allLedgers: true, ledgerIds: [] }),
        ...patch,
      };
    }
    onChange(next);
  }

  if (props.businesses.length === 0) {
    return <p className={styles.muted}>Add a business first, on the Businesses &amp; ledgers tab.</p>;
  }

  return (
    <div className={styles.accessList}>
      {props.businesses.map((business) => {
        const choice = value[business.businessId];
        const editable = props.editable(business.businessId);
        const businessLedgers = props.ledgers.filter((ledger) => ledger.businessId === business.businessId);
        const roles = BUSINESS_ACCESS_ROLES.filter(
          (role) => role.value !== "BUSINESS_ADMIN" || props.canGrantBusinessAdmin || choice?.role === "BUSINESS_ADMIN",
        );
        const checkboxId = `access-${business.businessId}`;
        return (
          <div key={business.businessId} className={`${styles.accessRow} ${choice ? styles.accessRowOn : ""}`}>
            <div className={styles.accessHead}>
              <label htmlFor={checkboxId}>
                <input
                  id={checkboxId}
                  type="checkbox"
                  checked={Boolean(choice)}
                  disabled={!editable}
                  onChange={(event) => update(business.businessId, event.target.checked ? {} : null)}
                />
                {business.name}
              </label>
              {choice ? (
                <select
                  className={styles.select}
                  aria-label={`Access level for ${business.name}`}
                  value={choice.role}
                  disabled={!editable}
                  onChange={(event) => update(business.businessId, { role: event.target.value as BusinessAccessRole })}
                >
                  {roles.map((role) => (
                    <option key={role.value} value={role.value} title={role.hint}>
                      {role.label}
                    </option>
                  ))}
                </select>
              ) : null}
            </div>
            {choice && choice.role !== "BUSINESS_ADMIN" ? (
              <div className={styles.accessBody}>
                <div className={styles.segmented} role="group" aria-label={`Ledgers in ${business.name}`}>
                  <button
                    type="button"
                    aria-pressed={choice.allLedgers}
                    disabled={!editable}
                    onClick={() => update(business.businessId, { allLedgers: true })}
                  >
                    All ledgers
                  </button>
                  <button
                    type="button"
                    aria-pressed={!choice.allLedgers}
                    disabled={!editable || businessLedgers.length === 0}
                    onClick={() => update(business.businessId, { allLedgers: false })}
                  >
                    Choose ledgers
                  </button>
                </div>
                {!choice.allLedgers ? (
                  <div className={styles.ledgerPick}>
                    {businessLedgers.map((ledger) => (
                      <label key={ledger.id}>
                        <input
                          type="checkbox"
                          checked={choice.ledgerIds.includes(ledger.id)}
                          disabled={!editable}
                          onChange={(event) =>
                            update(business.businessId, {
                              ledgerIds: event.target.checked
                                ? [...choice.ledgerIds, ledger.id]
                                : choice.ledgerIds.filter((id) => id !== ledger.id),
                            })
                          }
                        />
                        {ledger.displayName}
                      </label>
                    ))}
                  </div>
                ) : businessLedgers.length === 0 ? (
                  <span className={styles.muted}>No ledgers yet. New ledgers will be included.</span>
                ) : null}
              </div>
            ) : null}
            {choice?.role === "BUSINESS_ADMIN" ? (
              <div className={styles.accessBody}>
                <span className={styles.muted}>Business admins see every ledger and manage this business.</span>
              </div>
            ) : null}
          </div>
        );
      })}
    </div>
  );
}

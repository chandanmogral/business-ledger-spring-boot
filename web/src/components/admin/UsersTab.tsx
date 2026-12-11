"use client";

import { useMemo, useState } from "react";
import { businessRoleLabel } from "@/lib/admin/provision-user";
import type { AdminBusiness, AdminLedger, AdminUser } from "./admin-types";
import styles from "./Admin.module.css";

const PAGE_SIZE = 25;

export function UsersTab(props: {
  users: AdminUser[];
  businesses: AdminBusiness[];
  ledgers: AdminLedger[];
  canCreate: boolean;
  onAdd: () => void;
  onOpen: (user: AdminUser) => void;
}) {
  const [query, setQuery] = useState("");
  const [businessFilter, setBusinessFilter] = useState("");
  const [page, setPage] = useState(0);

  const ledgerNames = useMemo(() => new Map(props.ledgers.map((l) => [l.id, l.displayName])), [props.ledgers]);

  const filtered = useMemo(() => {
    const needle = query.trim().toLowerCase();
    return props.users
      .filter((user) => {
        if (businessFilter === "__admins") return user.orgRole === "ORG_ADMIN";
        if (businessFilter && !user.assignments.some((a) => a.businessId === businessFilter)) return false;
        if (!needle) return true;
        return [user.displayName, user.username ?? "", user.loginEmail].some((text) => text.toLowerCase().includes(needle));
      })
      .sort((a, b) => a.displayName.localeCompare(b.displayName));
  }, [businessFilter, props.users, query]);

  const pageCount = Math.max(1, Math.ceil(filtered.length / PAGE_SIZE));
  const currentPage = Math.min(page, pageCount - 1);
  const visible = filtered.slice(currentPage * PAGE_SIZE, (currentPage + 1) * PAGE_SIZE);

  return (
    <section className={styles.section} aria-label="Users">
      <div className={styles.toolbar}>
        <input
          className={`${styles.input} ${styles.search}`}
          type="search"
          placeholder="Search name, username or email"
          aria-label="Search users"
          value={query}
          onChange={(event) => {
            setQuery(event.target.value);
            setPage(0);
          }}
        />
        <select
          className={styles.select}
          aria-label="Filter by business"
          value={businessFilter}
          onChange={(event) => {
            setBusinessFilter(event.target.value);
            setPage(0);
          }}
        >
          <option value="">All businesses</option>
          {props.businesses.map((business) => (
            <option key={business.businessId} value={business.businessId}>
              {business.name}
            </option>
          ))}
          <option value="__admins">Organization admins</option>
        </select>
        <span className={styles.toolbarSpacer} />
        <span className={styles.count}>
          {filtered.length} of {props.users.length} {props.users.length === 1 ? "user" : "users"}
        </span>
        {props.canCreate ? (
          <button type="button" className={styles.primary} onClick={props.onAdd}>
            + Add user
          </button>
        ) : null}
      </div>

      <div className={styles.tableWrap}>
        <table className={styles.table}>
          <thead>
            <tr>
              <th scope="col">Name</th>
              <th scope="col">Username</th>
              <th scope="col">Role</th>
              <th scope="col">Access</th>
              <th scope="col" className={styles.actionsCell}>
                <span className="bl-sr-only">Actions</span>
              </th>
            </tr>
          </thead>
          <tbody>
            {visible.map((user) => (
              <tr key={user.userId} className={styles.clickRow} onClick={() => props.onOpen(user)}>
                <td>
                  <div className={styles.person}>
                    <strong>{user.displayName}</strong>
                    <span className={styles.muted}>{user.loginEmail}</span>
                  </div>
                </td>
                <td className={styles.mono}>{user.username ?? "—"}</td>
                <td>
                  {user.orgRole === "ORG_ADMIN" ? (
                    <span className={`${styles.badge} ${styles.badgeAdmin}`}>Org admin</span>
                  ) : (
                    <span className={styles.badge}>Member</span>
                  )}
                </td>
                <td>
                  {user.orgRole === "ORG_ADMIN" ? (
                    <span className={styles.muted}>Every business</span>
                  ) : user.assignments.length === 0 ? (
                    <span className={styles.muted}>No access yet</span>
                  ) : (
                    <div className={styles.chips}>
                      {user.assignments.map((a) => {
                        const names = a.ledgerIds.map((id) => ledgerNames.get(id) ?? "Ledger");
                        const scope =
                          a.role === "BUSINESS_ADMIN" || a.ledgerScope !== "SELECTED"
                            ? "all ledgers"
                            : names.length === 1
                              ? names[0]
                              : `${names.length} ledgers`;
                        return (
                          <span key={a.businessId} className={styles.chip} title={names.join(", ") || undefined}>
                            <b>{a.businessName}</b> {businessRoleLabel(a.role)} · {scope}
                          </span>
                        );
                      })}
                    </div>
                  )}
                </td>
                <td className={styles.actionsCell}>
                  <button
                    type="button"
                    className={styles.ghost}
                    onClick={(event) => {
                      event.stopPropagation();
                      props.onOpen(user);
                    }}
                  >
                    {user.orgRole === "ORG_ADMIN" ? "View" : "Edit"}
                  </button>
                </td>
              </tr>
            ))}
          </tbody>
        </table>
        {visible.length === 0 ? (
          <div className={styles.empty}>
            {props.users.length === 0 ? (
              <>
                <strong>No users yet</strong>
                <span>{props.canCreate ? "Use Add user to create the first one." : "No one has access to your businesses yet."}</span>
              </>
            ) : (
              <>
                <strong>No matching users</strong>
                <span>Try a different name or business.</span>
              </>
            )}
          </div>
        ) : null}
      </div>

      {pageCount > 1 ? (
        <div className={styles.pager}>
          <button type="button" className={styles.secondary} disabled={currentPage === 0} onClick={() => setPage(currentPage - 1)}>
            Previous
          </button>
          <span>
            Page {currentPage + 1} of {pageCount}
          </span>
          <button
            type="button"
            className={styles.secondary}
            disabled={currentPage >= pageCount - 1}
            onClick={() => setPage(currentPage + 1)}
          >
            Next
          </button>
        </div>
      ) : null}
    </section>
  );
}

"use client";

import { FormEvent, useState } from "react";
import { useRouter } from "next/navigation";
import { failureText, sendJson } from "./settings-fetch";
import styles from "./settings.module.css";

export type AccountView = {
  userId: string;
  loginEmail: string;
  username: string | null;
  displayName: string;
  firstName: string | null;
  lastName: string | null;
  phonePrimary: string | null;
  phoneSecondary: string | null;
  addressLine1: string | null;
  addressLine2: string | null;
  city: string | null;
  stateRegion: string | null;
  postalCode: string | null;
  hasPassword: boolean;
  passkeyCount: number;
};

type EditableField =
  | "firstName"
  | "lastName"
  | "phonePrimary"
  | "phoneSecondary"
  | "addressLine1"
  | "addressLine2"
  | "city"
  | "stateRegion"
  | "postalCode";

type FormState = Record<EditableField, string>;

const LABELS: Record<EditableField, string> = {
  firstName: "First name",
  lastName: "Last name",
  phonePrimary: "Phone",
  phoneSecondary: "Second phone",
  addressLine1: "Address line 1",
  addressLine2: "Address line 2",
  city: "City",
  stateRegion: "State / province",
  postalCode: "Postal code",
};

const REQUIRED: EditableField[] = ["firstName", "lastName", "phonePrimary"];

function toForm(account: AccountView): FormState {
  return {
    firstName: account.firstName ?? "",
    lastName: account.lastName ?? "",
    phonePrimary: account.phonePrimary ?? "",
    phoneSecondary: account.phoneSecondary ?? "",
    addressLine1: account.addressLine1 ?? "",
    addressLine2: account.addressLine2 ?? "",
    city: account.city ?? "",
    stateRegion: account.stateRegion ?? "",
    postalCode: account.postalCode ?? "",
  };
}

/** Browser-side checks that mirror the API; the API validates again. */
function validate(form: FormState): Partial<Record<EditableField, string>> {
  const errors: Partial<Record<EditableField, string>> = {};
  for (const field of REQUIRED) {
    if (!form[field].trim()) {
      errors[field] = `${LABELS[field]} is required.`;
    }
  }
  for (const field of ["phonePrimary", "phoneSecondary"] as const) {
    const value = form[field].trim();
    if (value && (!/^[0-9+().\- ]{7,20}$/.test(value) || value.replace(/\D/g, "").length < 7)) {
      errors[field] = "Enter a phone number with at least 7 digits.";
    }
  }
  const postal = form.postalCode.trim();
  if (postal && !/^[A-Za-z0-9][A-Za-z0-9 -]{1,10}[A-Za-z0-9]$/.test(postal)) {
    errors.postalCode = "Enter 3–12 letters, digits, spaces or hyphens.";
  }
  return errors;
}

type Props = {
  account: AccountView;
  onSaved: (account: AccountView) => void;
  access: { organization: string; role: string; businesses: string[]; allBusinesses: boolean }[];
};

export function AccountSection({ account, onSaved, access }: Props) {
  const router = useRouter();
  const [form, setForm] = useState<FormState>(() => toForm(account));
  const [errors, setErrors] = useState<Partial<Record<EditableField, string>>>({});
  const [saving, setSaving] = useState(false);
  const [message, setMessage] = useState<{ kind: "success" | "error"; text: string } | null>(null);
  const dirty = JSON.stringify(form) !== JSON.stringify(toForm(account));

  function set(field: EditableField, value: string) {
    setForm((current) => ({ ...current, [field]: value }));
    setErrors((current) => ({ ...current, [field]: undefined }));
    setMessage(null);
  }

  async function onSubmit(event: FormEvent) {
    event.preventDefault();
    const found = validate(form);
    setErrors(found);
    if (Object.keys(found).length > 0) {
      setMessage({ kind: "error", text: "Fix the highlighted fields to save." });
      return;
    }
    setSaving(true);
    const blank = (value: string) => (value.trim() ? value.trim() : null);
    const result = await sendJson<AccountView>("/api/bff/account/profile", "PUT", {
      firstName: form.firstName.trim(),
      lastName: form.lastName.trim(),
      phonePrimary: form.phonePrimary.trim(),
      phoneSecondary: blank(form.phoneSecondary),
      addressLine1: blank(form.addressLine1),
      addressLine2: blank(form.addressLine2),
      city: blank(form.city),
      stateRegion: blank(form.stateRegion),
      postalCode: blank(form.postalCode),
    });
    setSaving(false);
    if (!result.ok) {
      setMessage({ kind: "error", text: failureText(result, "Your details were not saved. Try again.") });
      return;
    }
    setForm(toForm(result.data));
    onSaved(result.data);
    setMessage({ kind: "success", text: "Your details were saved." });
    // The header shows the display name, which follows first and last name.
    router.refresh();
  }

  function input(field: EditableField, options: { type?: string; autoComplete?: string; wide?: boolean } = {}) {
    const id = `account-${field}`;
    const error = errors[field];
    const required = REQUIRED.includes(field);
    return (
      <div className={options.wide ? `${styles.field} ${styles.wide}` : styles.field}>
        <label htmlFor={id}>
          {LABELS[field]}
          {required ? null : <span className={styles.optional}> (optional)</span>}
        </label>
        <input
          id={id}
          type={options.type ?? "text"}
          autoComplete={options.autoComplete}
          value={form[field]}
          onChange={(event) => set(field, event.target.value)}
          required={required}
          aria-invalid={error ? true : undefined}
          aria-describedby={error ? `${id}-error` : undefined}
          disabled={saving}
        />
        {error ? (
          <p id={`${id}-error`} className={styles.fieldError}>
            {error}
          </p>
        ) : null}
      </div>
    );
  }

  return (
    <section id="account" className={styles.card} aria-labelledby="account-heading">
      <header className={styles.cardHeader}>
        <div>
          <h2 id="account-heading">My account</h2>
          <p>Your name and contact details. Only you can change them here.</p>
        </div>
      </header>

      {message ? (
        <p className={message.kind === "success" ? styles.success : styles.error} role={message.kind === "success" ? "status" : "alert"}>
          {message.text}
        </p>
      ) : null}

      <form onSubmit={(event) => void onSubmit(event)} noValidate className={styles.grid}>
        <div className={styles.field}>
          <label htmlFor="account-email">Sign-in email</label>
          <input id="account-email" value={account.loginEmail} readOnly aria-describedby="account-fixed-hint" />
        </div>
        <div className={styles.field}>
          <label htmlFor="account-username">Username</label>
          <input id="account-username" value={account.username ?? "Not set"} readOnly aria-describedby="account-fixed-hint" />
        </div>
        <p id="account-fixed-hint" className={`${styles.hint} ${styles.wide}`}>
          <span aria-hidden="true">🔒 </span>Email and username decide how you sign in. Ask your organization admin to change them.
        </p>
        {input("firstName", { autoComplete: "given-name" })}
        {input("lastName", { autoComplete: "family-name" })}
        {input("phonePrimary", { type: "tel", autoComplete: "tel" })}
        {input("phoneSecondary", { type: "tel" })}
        {input("addressLine1", { autoComplete: "address-line1", wide: true })}
        {input("addressLine2", { autoComplete: "address-line2", wide: true })}
        {input("city", { autoComplete: "address-level2" })}
        {input("stateRegion", { autoComplete: "address-level1" })}
        {input("postalCode", { autoComplete: "postal-code" })}
        <div className={`${styles.actions} ${styles.wide}`}>
          <button
            type="button"
            className={styles.secondary}
            onClick={() => {
              setForm(toForm(account));
              setErrors({});
              setMessage(null);
            }}
            disabled={!dirty || saving}
          >
            Discard changes
          </button>
          <button type="submit" className={styles.primary} disabled={!dirty || saving}>
            {saving ? "Saving…" : "Save details"}
          </button>
        </div>
      </form>

      {access.length > 0 ? (
        <>
          <hr className={styles.divider} />
          <h3 className={styles.subheading}>Your access</h3>
          <p className={styles.muted}>Roles are assigned by your organization admin.</p>
          <ul className={styles.list}>
            {access.map((row) => (
              <li key={row.organization} className={styles.row}>
                <span className={styles.rowMain}>
                  <strong>{row.organization}</strong>
                  <span>
                    {row.allBusinesses
                      ? row.businesses.length > 0
                        ? `All businesses: ${row.businesses.join(" · ")}`
                        : "All businesses (none created yet)"
                      : row.businesses.length > 0
                        ? row.businesses.join(" · ")
                        : "No businesses assigned"}
                  </span>
                </span>
                <span className={styles.pill}>{row.role}</span>
              </li>
            ))}
          </ul>
        </>
      ) : null}
    </section>
  );
}

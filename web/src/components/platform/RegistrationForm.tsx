"use client";

import Link from "next/link";
import { FormEvent, useRef, useState } from "react";
import {
  BILLING_CURRENCIES,
  PASSWORD_MIN_LENGTH,
  buildCreatePayload,
  buildUpdatePayload,
  describePlatformError,
  emptyRegistrationForm,
  formFromDetail,
  suggestSlug,
  validateRegistration,
  type CreatedOrganization,
  type FieldErrors,
  type PlatformOrganizationDetail,
  type RegistrationField,
  type RegistrationForm as FormState,
} from "@/lib/platform-organizations";
import { platformWrite } from "./platform-fetch";
import styles from "./platform.module.css";

const FIELD_LABELS: Record<RegistrationField, string> = {
  name: "Organization name",
  slug: "Slug",
  addressLine1: "Address line 1",
  addressLine2: "Address line 2",
  city: "City",
  stateRegion: "State / province",
  postalCode: "Postal code",
  country: "Country",
  billDate: "Bill date",
  billingEmail: "Billing email",
  paidThroughDate: "Paid through",
  billingAmount: "Billing amount",
  pendingAmount: "Pending amount",
  currency: "Currency",
  managerName: "Manager name",
  adminFirstName: "First name",
  adminLastName: "Last name",
  adminPhone: "Phone",
  adminEmail: "Email",
  adminUsername: "Username",
  adminPassword: "Temporary password",
  adminPasswordConfirm: "Confirm password",
};

/** Fixed after registration: shown read-only when editing. */
const FIXED_FIELDS: RegistrationField[] = ["name", "slug", "adminUsername"];
const FIXED_HINT = "Cannot be changed after registration.";

const FIELD_ORDER = Object.keys(FIELD_LABELS) as RegistrationField[];

/** "City is required." stays as is; "Enter a valid email address." becomes "Email: Enter a valid email address." */
function summaryLine(field: RegistrationField, message: string): string {
  const label = FIELD_LABELS[field];
  return message.toLowerCase().startsWith(label.toLowerCase()) ? message : `${label}: ${message}`;
}

type Props =
  | {
      mode?: "create";
      /** Called once after the server confirms creation; the form stays locked so it cannot be submitted twice. */
      onCreated: (created: CreatedOrganization) => Promise<void> | void;
      cancelHref: string;
    }
  | {
      mode: "edit";
      detail: PlatformOrganizationDetail;
      /** Called with the saved organization after the server accepts the change. */
      onSaved: (saved: PlatformOrganizationDetail) => Promise<void> | void;
      cancelHref: string;
    };

export function RegistrationForm(props: Props) {
  const editing = props.mode === "edit";
  const detail = props.mode === "edit" ? props.detail : null;
  const hasAdmin = !editing || detail?.primaryAdmin != null;
  const locked = detail?.organization.status === "PERMANENTLY_BLOCKED";
  const { cancelHref } = props;
  const [form, setForm] = useState<FormState>(() => (detail ? formFromDetail(detail) : emptyRegistrationForm()));
  const [errors, setErrors] = useState<FieldErrors>({});
  const [formError, setFormError] = useState<string | null>(null);
  const [created, setCreated] = useState(false);
  const [saved, setSaved] = useState(false);
  const [submitting, setSubmitting] = useState(false);
  const [slugEdited, setSlugEdited] = useState(false);
  const inFlight = useRef(false);
  const summaryRef = useRef<HTMLDivElement>(null);

  function set<K extends RegistrationField>(field: K, value: FormState[K]) {
    if (field === "slug") {
      setSlugEdited(String(value).trim() !== "");
    }
    setForm((current) => {
      const next = { ...current, [field]: value };
      if (field === "name" && !slugEdited) {
        next.slug = suggestSlug(String(value));
      }
      return next;
    });
    if (errors[field]) {
      setErrors((current) => ({ ...current, [field]: undefined }));
    }
  }

  function focusSummary() {
    requestAnimationFrame(() => summaryRef.current?.focus());
  }

  async function onSubmit(event: FormEvent) {
    event.preventDefault();
    if (inFlight.current || created) {
      return;
    }
    setFormError(null);
    setSaved(false);
    const found = validateRegistration(form, editing ? "edit" : "create", hasAdmin);
    setErrors(found);
    if (Object.keys(found).length > 0) {
      focusSummary();
      return;
    }
    inFlight.current = true;
    setSubmitting(true);
    try {
      if (props.mode === "edit") {
        const result = await platformWrite<PlatformOrganizationDetail>(
          `/api/bff/platform/organizations/${props.detail.organization.id}`,
          "PUT",
          buildUpdatePayload(form, hasAdmin),
        );
        if (!result.ok) {
          setErrors(result.code === "ADMIN_IDENTITY_TAKEN" ? { adminEmail: "This email is already used by another account." } : {});
          setFormError(
            describePlatformError(
              result.code === "ADMIN_IDENTITY_TAKEN" ? "ADMIN_EMAIL_TAKEN" : result.code,
              result.message ?? "The changes were not saved. Check the details and try again.",
            ),
          );
          focusSummary();
          return;
        }
        setForm(formFromDetail(result.data));
        setErrors({});
        setSaved(true);
        await props.onSaved(result.data);
        return;
      }
      const result = await platformWrite<CreatedOrganization>(
        "/api/bff/platform/organizations",
        "POST",
        buildCreatePayload(form),
      );
      if (!result.ok) {
        const serverErrors: FieldErrors = {};
        if (result.code === "SLUG_TAKEN") {
          serverErrors.slug = "This slug is already in use.";
        } else if (result.code === "ADMIN_IDENTITY_TAKEN") {
          serverErrors.adminEmail = "This email already belongs to an account.";
        } else if (result.code === "PASSWORD_POLICY") {
          serverErrors.adminPassword = "This password does not meet the policy.";
        }
        setErrors(serverErrors);
        setFormError(
          describePlatformError(
            result.code,
            result.message ?? "The organization was not created. Check the details and try again.",
          ),
        );
        focusSummary();
        return;
      }
      // Clear the password from memory and lock the form before leaving the page.
      setCreated(true);
      setForm(emptyRegistrationForm());
      setSlugEdited(false);
      setErrors({});
      await props.onCreated(result.data);
    } finally {
      inFlight.current = false;
      setSubmitting(false);
    }
  }

  const errorEntries = FIELD_ORDER.filter((field) => errors[field]);
  const showSummary = formError !== null || errorEntries.length > 0;

  function field(
    name: RegistrationField,
    options: {
      type?: string;
      required?: boolean;
      autoComplete?: string;
      hint?: string;
      inputMode?: "decimal" | "email" | "tel" | "text";
      wide?: boolean;
      prefix?: string;
    } = {},
  ) {
    const id = `org-${name}`;
    const error = errors[name];
    if (editing && FIXED_FIELDS.includes(name)) {
      const value = String(form[name]);
      return (
        <div className={options.wide ? `${styles.field} ${styles.fieldWide}` : styles.field}>
          <label htmlFor={id}>{FIELD_LABELS[name]}</label>
          <input
            id={id}
            className={styles.fixedInput}
            value={value || "Not set"}
            readOnly
            aria-readonly="true"
            aria-describedby={`${id}-hint`}
          />
          <p id={`${id}-hint`} className={styles.hint}>
            <span aria-hidden="true">🔒 </span>
            {FIXED_HINT}
          </p>
        </div>
      );
    }
    const describedBy = [options.hint ? `${id}-hint` : null, error ? `${id}-error` : null].filter(Boolean).join(" ");
    return (
      <div className={options.wide ? `${styles.field} ${styles.fieldWide}` : styles.field}>
        <label htmlFor={id}>
          {FIELD_LABELS[name]}
          {options.required ? <span className={styles.required} aria-hidden="true"> *</span> : <span className={styles.optional}> (optional)</span>}
        </label>
        <div className={options.prefix ? styles.affixed : undefined}>
          {options.prefix ? <span className={styles.affix} aria-hidden="true">{options.prefix}</span> : null}
          <input
            id={id}
            name={name}
            type={options.type ?? "text"}
            inputMode={options.inputMode}
            autoComplete={options.autoComplete ?? "off"}
            value={String(form[name])}
            onChange={(event) => set(name, event.target.value as never)}
            required={options.required}
            aria-required={options.required}
            aria-invalid={error ? true : undefined}
            aria-describedby={describedBy || undefined}
            disabled={submitting || created || locked}
          />
        </div>
        {options.hint ? <p id={`${id}-hint`} className={styles.hint}>{options.hint}</p> : null}
        {error ? <p id={`${id}-error`} className={styles.fieldError}><span aria-hidden="true">! </span>{error}</p> : null}
      </div>
    );
  }

  return (
    <section className={styles.card} aria-label={editing ? "Organization details" : "New organization details"}>
      {locked ? (
        <p className={styles.errorBanner} role="status">
          This organization is permanently blocked. Its details can be viewed but not changed.
        </p>
      ) : null}
      {saved ? (
        <p className={styles.successBanner} role="status">
          Changes saved.
        </p>
      ) : null}
      {created ? (
        <p className={styles.successBanner} role="status">
          Organization created. Returning to the organization list…
        </p>
      ) : null}

      {showSummary ? (
        <div className={styles.errorSummary} role="alert" tabIndex={-1} ref={summaryRef} aria-labelledby="register-error-title">
          <strong id="register-error-title">
            {formError ?? `Fix ${errorEntries.length} ${errorEntries.length === 1 ? "field" : "fields"} to continue.`}
          </strong>
          {errorEntries.length > 0 ? (
            <ul>
              {errorEntries.map((name) => (
                <li key={name}>
                  <a href={`#org-${name}`}>{summaryLine(name, errors[name] ?? "")}</a>
                </li>
              ))}
            </ul>
          ) : null}
        </div>
      ) : null}

      <form className={styles.registerForm} onSubmit={(event) => void onSubmit(event)} noValidate aria-busy={submitting}>
        <div className={styles.sectionGrid}>
          <fieldset className={styles.group}>
            <legend><span className={styles.step} aria-hidden="true">1</span> Organization</legend>
            <div className={styles.fieldGrid}>
              {field("name", { required: true, autoComplete: "organization", wide: true, hint: "Cannot be changed later." })}
              {field("slug", {
                required: true,
                wide: true,
                hint: "Used at sign-in. Lowercase letters, digits and hyphens. Cannot be changed later.",
              })}
            </div>
          </fieldset>

          <fieldset className={styles.group}>
            <legend><span className={styles.step} aria-hidden="true">2</span> Address</legend>
            <div className={styles.fieldGrid}>
              {field("addressLine1", { required: true, autoComplete: "address-line1", wide: true })}
              {field("addressLine2", { autoComplete: "address-line2", wide: true })}
              {field("city", { required: true, autoComplete: "address-level2" })}
              {field("stateRegion", { required: true, autoComplete: "address-level1" })}
              {field("postalCode", { required: true, autoComplete: "postal-code" })}
              {field("country", { required: true, autoComplete: "country-name" })}
            </div>
          </fieldset>

          <fieldset className={styles.group}>
            <legend><span className={styles.step} aria-hidden="true">3</span> Billing</legend>
            <p className={styles.groupHint}>All optional. Platform billing records only; not part of the organization’s ledgers or reports.</p>
            <div className={styles.fieldGrid}>
              {field("billDate", { type: "date" })}
              {field("paidThroughDate", { type: "date", hint: "Leave empty if nothing is paid yet." })}
              <div className={styles.field}>
                <label htmlFor="org-currency">
                  Currency<span className={styles.optional}> (optional)</span>
                </label>
                <select
                  id="org-currency"
                  value={form.currency}
                  onChange={(event) => set("currency", event.target.value)}
                  aria-invalid={errors.currency ? true : undefined}
                  aria-describedby={errors.currency ? "org-currency-error" : undefined}
                  disabled={submitting || created || locked}
                >
                  <option value="">Not set</option>
                  {BILLING_CURRENCIES.map((code) => (
                    <option key={code} value={code}>{code}</option>
                  ))}
                </select>
                {errors.currency ? <p id="org-currency-error" className={styles.fieldError}>{errors.currency}</p> : null}
              </div>
              {field("billingEmail", { type: "email", inputMode: "email", autoComplete: "email" })}
              {field("billingAmount", { inputMode: "decimal", prefix: form.currency || undefined, hint: "Up to two decimals. Needs a currency." })}
              {field("pendingAmount", { inputMode: "decimal", prefix: form.currency || undefined, hint: "Entered separately; not calculated." })}
              {field("managerName", { wide: true, hint: "Account manager responsible for this customer." })}
            </div>
          </fieldset>

          <fieldset className={styles.group}>
            <legend>
              <span className={styles.step} aria-hidden="true">4</span> {editing ? "Administrator" : "First administrator"}
            </legend>
            {editing ? (
              hasAdmin ? (
                <p className={styles.groupHint}>The organization’s primary administrator. Their password is not shown or changed here.</p>
              ) : (
                <p className={styles.groupHint}>No primary administrator is on record for this organization.</p>
              )
            ) : (
              <p className={styles.groupHint}>
                Gets the organization admin role. Share the username and temporary password privately; they must change it at first sign-in.
              </p>
            )}
            {hasAdmin ? (
              <div className={styles.fieldGrid}>
                {field("adminFirstName", { required: true, autoComplete: "off" })}
                {field("adminLastName", { required: true, autoComplete: "off" })}
                {field("adminPhone", { type: "tel", required: true, inputMode: "tel" })}
                {field("adminEmail", { type: "email", required: true, inputMode: "email" })}
                {field("adminUsername", { required: true, wide: true, hint: "2–32 lowercase letters, digits, dots, hyphens or underscores. Must be unique within this organization; other organizations may use the same username." })}
                {editing ? null : (
                  <>
                    {field("adminPassword", {
                      type: "password",
                      required: true,
                      autoComplete: "new-password",
                      hint: `At least ${PASSWORD_MIN_LENGTH} characters.`,
                    })}
                    {field("adminPasswordConfirm", { type: "password", required: true, autoComplete: "new-password" })}
                  </>
                )}
              </div>
            ) : null}
          </fieldset>
        </div>

        <div className={styles.formFooter}>
          <p>
            {editing
              ? "Fields marked * are required. Nothing is saved until you select Save changes."
              : "Fields marked * are required. Nothing is saved until you create the organization."}
          </p>
          <div className={styles.footerActions}>
          <Link href={cancelHref} className={styles.secondaryButton}>
            {locked ? "Back to list" : "Cancel"}
          </Link>
          {locked ? null : (
            <button
              type="submit"
              className={styles.primaryButton}
              disabled={submitting || created}
              aria-disabled={submitting || created}
            >
              {editing ? (submitting ? "Saving…" : "Save changes") : submitting || created ? "Creating…" : "Create organization"}
            </button>
          )}
          </div>
        </div>
      </form>
    </section>
  );
}

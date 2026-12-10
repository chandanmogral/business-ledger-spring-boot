import type { CreatedOrganization } from "@/lib/platform-organizations";

const KEY = "bl.platform.createdOrganization";

/**
 * Carries the "organization created" confirmation from the add page to the list page in sessionStorage (not the
 * URL). It holds only the organization name, slug, status and admin username — never the password.
 */
export function storeCreatedFlash(created: CreatedOrganization): void {
  const blocked = created.organization.status === "PERMANENTLY_BLOCKED";
  const text =
    `${created.organization.name} (${created.organization.slug}) was created${blocked ? " and permanently blocked" : ""}. ` +
    `Administrator username: ${created.firstAdmin.username}.` +
    (created.firstAdmin.passwordChangeRequired ? " They must change the temporary password at first sign-in." : "");
  try {
    sessionStorage.setItem(KEY, text);
  } catch {
    // Storage unavailable: the list still shows the new organization.
  }
}

/** Returns the pending confirmation once and removes it. */
export function takeCreatedFlash(): string | null {
  try {
    const text = sessionStorage.getItem(KEY);
    sessionStorage.removeItem(KEY);
    return text;
  } catch {
    return null;
  }
}

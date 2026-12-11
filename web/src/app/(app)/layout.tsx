import { headers } from "next/headers";
import { redirect } from "next/navigation";
import { Suspense } from "react";
import { SessionAccountBar } from "@/components/auth/SessionAccountBar";
import { ShellScopeProvider } from "@/components/shell/ShellScopeProvider";
import { resolveSessionView } from "@/lib/server/bff-session-service";
import { getSessionTokenOrNull } from "@/lib/server/http/bff-route";
import { loadAccessContextForSession } from "@/lib/server/load-access-context";
import {
  parseScopeFromSearch,
  scopeExplicitInUrl,
  validateScopeSelection,
  capabilitiesWhileScopePending,
} from "@/lib/server/access-context";
import { shouldForcePasswordChange } from "@/lib/auth/password-reminder";
import { showPasskeyPrompt, showWalkthrough } from "@/lib/auth/onboarding";
import { OnboardingFlow } from "@/components/onboarding/OnboardingFlow";

function buildScopeQuery(scope: { organizationId: string | null; businessIds: string[] }): string {
  const params = new URLSearchParams();
  if (scope.organizationId) {
    params.set("org", scope.organizationId);
  }
  if (scope.businessIds.length > 0) {
    params.set("business", scope.businessIds.join(","));
  }
  const query = params.toString();
  return query ? `?${query}` : "";
}

export default async function AuthenticatedAppLayout({
  children,
}: Readonly<{
  children: React.ReactNode;
}>) {
  const sessionToken = await getSessionTokenOrNull();
  if (!sessionToken) {
    redirect("/sign-in");
  }
  const { view } = await resolveSessionView(sessionToken, false);
  if (!view.authenticated || !view.user) {
    redirect("/sign-in?expired=1");
  }
  const accessContext = await loadAccessContextForSession(sessionToken);
  if (!accessContext) {
    redirect("/sign-in?expired=1");
  }

  const headerStore = await headers();
  const pathname = headerStore.get("x-pathname") ?? "/";
  const search = headerStore.get("x-search") ?? "";
  if (shouldForcePasswordChange(view) && pathname !== "/account/password") {
    redirect("/account/password");
  }
  const requestedScope = parseScopeFromSearch(search);
  const validated = validateScopeSelection(accessContext, requestedScope);

  if (scopeExplicitInUrl(search) && !validated.ok) {
    const fallback = validateScopeSelection(accessContext, { organizationId: null, businessIds: [] });
    if (fallback.ok) {
      redirect(`${pathname}${buildScopeQuery(fallback.scope)}`);
    }
    redirect("/sign-in?expired=1");
  }

  const platformOnly = view.realm === "platform" && accessContext.organizations.length === 0;
  const initialScope = validated.ok ? validated.scope : { organizationId: null, businessIds: [] };
  const initialScopeStatus = platformOnly ? ("ok" as const) : validated.ok ? ("ok" as const) : ("forbidden" as const);
  // Platform admins see only the organization control plane; the BFF and API still enforce the platform realm.
  const initialCapabilities = platformOnly
    ? ["nav.platform", "nav.more"]
    : validated.ok
      ? validated.effectiveCapabilities
      : capabilitiesWhileScopePending();

  // Prompts after sign-in: passkey setup, then (organization admins, first time) a short walkthrough.
  const onPasswordPage = pathname === "/account/password";
  const isOrganizationAdmin = accessContext.organizations.some((org) => org.orgRole === "ORG_ADMIN");
  const promptPasskey = !onPasswordPage && showPasskeyPrompt(view.onboarding);
  const promptTour = !onPasswordPage && !platformOnly && showWalkthrough(view.onboarding, isOrganizationAdmin);

  return (
    <Suspense fallback={null}>
      <ShellScopeProvider
        accessContext={accessContext}
        initialScope={initialScope}
        initialScopeStatus={initialScopeStatus}
        initialCapabilities={initialCapabilities}
        account={
          <SessionAccountBar
            displayName={view.user.displayName}
            loginEmail={view.user.loginEmail}
            idleExpiresAt={view.idleExpiresAt}
            absoluteExpiresAt={view.absoluteExpiresAt}
            platform={view.realm === "platform"}
          />
        }
      >
        {children}
        {promptPasskey || promptTour ? (
          <OnboardingFlow
            passkey={promptPasskey}
            tour={promptTour}
            firstName={view.user.displayName.split(" ")[0] ?? ""}
          />
        ) : null}
      </ShellScopeProvider>
    </Suspense>
  );
}
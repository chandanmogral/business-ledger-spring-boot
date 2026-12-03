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
  const requestedScope = parseScopeFromSearch(search);
  const validated = validateScopeSelection(accessContext, requestedScope);

  if (scopeExplicitInUrl(search) && !validated.ok) {
    const fallback = validateScopeSelection(accessContext, { organizationId: null, businessIds: [] });
    if (fallback.ok) {
      redirect(`${pathname}${buildScopeQuery(fallback.scope)}`);
    }
    redirect("/sign-in?expired=1");
  }

  const initialScope = validated.ok ? validated.scope : { organizationId: null, businessIds: [] };
  const initialScopeStatus = validated.ok ? ("ok" as const) : ("forbidden" as const);
  const initialCapabilities = validated.ok
    ? validated.effectiveCapabilities
    : capabilitiesWhileScopePending();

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
          />
        }
      >
        {children}
      </ShellScopeProvider>
    </Suspense>
  );
}
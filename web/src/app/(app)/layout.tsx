import { redirect } from "next/navigation";
import { AppShell } from "@/components/shell/AppShell";
import { SessionAccountBar } from "@/components/auth/SessionAccountBar";
import { resolveSessionView } from "@/lib/server/bff-session-service";
import { getSessionTokenOrNull } from "@/lib/server/http/bff-route";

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

  return (
    <AppShell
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
    </AppShell>
  );
}
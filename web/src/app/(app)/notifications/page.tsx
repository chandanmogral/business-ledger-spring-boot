import { Suspense } from "react";
import { NotificationsWorkspace } from "@/components/notifications/NotificationsWorkspace";

export default function NotificationsPage() {
  return (
    <Suspense fallback={null}>
      <NotificationsWorkspace />
    </Suspense>
  );
}

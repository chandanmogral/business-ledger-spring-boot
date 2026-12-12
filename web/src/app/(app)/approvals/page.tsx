import { Suspense } from "react";
import { ApprovalsWorkspace } from "@/components/approvals/ApprovalsWorkspace";

export default function ApprovalsPage() {
  return (
    <Suspense fallback={null}>
      <ApprovalsWorkspace />
    </Suspense>
  );
}

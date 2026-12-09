import { Suspense } from "react";
import { OverviewWorkspace } from "@/components/financial/OverviewWorkspace";

export default function OverviewPage() {
  return (
    <Suspense fallback={null}>
      <OverviewWorkspace />
    </Suspense>
  );
}

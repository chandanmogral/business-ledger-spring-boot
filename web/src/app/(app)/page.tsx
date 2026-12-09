import { Suspense } from "react";
import { OverviewWorkspace } from "@/components/financial/OverviewWorkspace";

export default function HomePage() {
  return (
    <Suspense fallback={null}>
      <OverviewWorkspace />
    </Suspense>
  );
}

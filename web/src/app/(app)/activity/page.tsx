import { Suspense } from "react";
import { ActivityWorkspace } from "@/components/financial/ActivityWorkspace";

export default function ActivityPage() {
  return (
    <Suspense fallback={null}>
      <ActivityWorkspace />
    </Suspense>
  );
}
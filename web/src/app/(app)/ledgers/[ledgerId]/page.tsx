import { Suspense } from "react";
import { LedgerDetailWorkspace } from "@/components/financial/LedgerDetailWorkspace";

type PageProps = {
  params: Promise<{ ledgerId: string }>;
};

export default async function LedgerDetailPage({ params }: PageProps) {
  const { ledgerId } = await params;
  return (
    <Suspense fallback={null}>
      <LedgerDetailWorkspace ledgerId={ledgerId} />
    </Suspense>
  );
}
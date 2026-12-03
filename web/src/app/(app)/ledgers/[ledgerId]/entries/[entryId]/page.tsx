import { EntryDetailWorkspace } from "@/components/financial/EntryDetailWorkspace";

type PageProps = {
  params: Promise<{ ledgerId: string; entryId: string }>;
};

export default async function EntryDetailPage({ params }: PageProps) {
  const { ledgerId, entryId } = await params;
  return <EntryDetailWorkspace ledgerId={ledgerId} entryId={entryId} />;
}
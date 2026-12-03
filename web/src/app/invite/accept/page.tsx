import type { Metadata } from "next";
import { InvitationAcceptForm } from "@/components/auth/InvitationAcceptForm";

export const metadata: Metadata = {
  title: "Accept invitation · Business Ledger",
};

export default function InvitationAcceptPage() {
  return (
    <main
      style={{
        minHeight: "100dvh",
        display: "grid",
        placeItems: "center",
        padding: "1.5rem",
      }}
    >
      <InvitationAcceptForm />
    </main>
  );
}
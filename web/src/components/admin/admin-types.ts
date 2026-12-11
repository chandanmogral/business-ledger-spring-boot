import type { DirectoryAssignment } from "@/lib/admin/access-diff";
import type { LedgerDirection } from "@/lib/financial/ledger-purpose";

export type AdminBusiness = { businessId: string; name: string; status: string };

export type AdminLedger = { id: string; displayName: string; businessId: string; direction: LedgerDirection | null };

export type AdminUser = {
  userId: string;
  displayName: string;
  loginEmail: string;
  username: string | null;
  orgRole: string;
  firstName?: string | null;
  lastName?: string | null;
  phonePrimary?: string | null;
  phoneSecondary?: string | null;
  assignments: DirectoryAssignment[];
};

export type Notify = (message: string, tone?: "success" | "error") => void;

"use client";

import { formatInrFromPaise } from "@/lib/money";
import type { PaiseString } from "@/lib/financial/types";

type MoneyTextProps = {
  paise: PaiseString | number | null | undefined;
};

export function MoneyText({ paise }: MoneyTextProps) {
  if (paise == null) {
    return <span aria-label="No amount">—</span>;
  }
  const label = formatInrFromPaise(paise);
  return <span aria-label={label}>{label}</span>;
}
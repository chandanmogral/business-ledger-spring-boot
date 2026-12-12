import type { ReactNode } from "react";

type IconProps = { className?: string };

function MaterialIcon({ codePoint, className }: { codePoint: number; className?: string }) {
  return (
    <span className={className} aria-hidden="true">
      {String.fromCodePoint(codePoint)}
    </span>
  );
}

function Svg({ className, children }: IconProps & { children: ReactNode }) {
  return (
    <svg className={className} viewBox="0 0 24 24" width="18" height="18" aria-hidden="true" fill="none">
      {children}
    </svg>
  );
}

const stroke = {
  stroke: "currentColor",
  strokeWidth: 1.75,
  strokeLinecap: "round" as const,
  strokeLinejoin: "round" as const,
};

export function NavIcon({ id, active = false }: { id: string; active?: boolean }) {
  const glyphs: Record<string, number> = {
    overview: active ? 0xe5da : 0xf3bd, // space_dashboard / space_dashboard_outlined
    ledgers: active ? 0xe041 : 0xee33, // account_balance_wallet / outlined
    "new-entry": 0xe047, // add
    activity: active ? 0xe50d : 0xf2ef, // receipt_long / receipt_long_outlined
    more: active ? 0xe08f : 0xee80, // apps / apps_outlined
    reports: 0xf132, // insights_outlined
    admin: 0xf0d9, // group_outlined
    approvals: active ? 0xe256 : 0xf045, // fact_check / fact_check_outlined
    reminders: active ? 0xe072 : 0xee66, // alarm / alarm_outlined
    settings: 0xf36e, // settings_outlined
    "platform-organizations": 0xe11b, // business (Flutter MaterialIcons code point)
    "platform-new-organization": 0xe04c, // add_business (Flutter MaterialIcons code point)
  };
  const codePoint = glyphs[id];
  return codePoint ? <MaterialIcon codePoint={codePoint} className="bl-material-icon" /> : null;
}

export function MetricIcon({ name }: { name: "receivable" | "payable" | "net" | "entries" | "ledgers" }) {
  if (name === "receivable") {
    return <MaterialIcon codePoint={0xe5d7} className="bl-material-icon" />; // south_west
  }
  if (name === "payable") {
    return <MaterialIcon codePoint={0xe443} className="bl-material-icon" />; // north_east
  }
  if (name === "net") {
    return (
      <Svg>
        <path {...stroke} d="M12 4v16M8 8h6.5a2.5 2.5 0 0 1 0 5H9.5a2.5 2.5 0 0 0 0 5H17" />
      </Svg>
    );
  }
  if (name === "ledgers") {
    return (
      <Svg>
        <path {...stroke} d="M12 4.5 4.5 8 12 11.5 19.5 8 12 4.5Z" />
        <path {...stroke} d="M4.5 12 12 15.5 19.5 12" />
        <path {...stroke} d="M4.5 16 12 19.5 19.5 16" />
      </Svg>
    );
  }
  return (
    <Svg>
      <path {...stroke} d="M7 4.5h7l3 3V19.5H7v-15Z" />
      <path {...stroke} d="M14 4.5V8h3.5M9 12h6M9 15.5h4" />
    </Svg>
  );
}

export function EntryEventIcon({ eventType }: { eventType: string }) {
  if (eventType === "RECEIPT") {
    return (
      <Svg>
        <path {...stroke} d="M7 4.5h10v15l-2.2-1.4L12.5 19.5 10.2 18.1 8 19.5v-15Z" />
        <path {...stroke} d="M9.5 9h5M9.5 12h5" />
      </Svg>
    );
  }
  if (eventType === "BILL") {
    return (
      <Svg>
        <path {...stroke} d="M4.5 8.5 12 5l7.5 3.5L12 12 4.5 8.5Z" />
        <path {...stroke} d="M4.5 8.5V15.5L12 19l7.5-3.5V8.5" />
        <path {...stroke} d="M12 12v7" />
      </Svg>
    );
  }
  if (eventType === "PAYMENT" || eventType === "DEBIT_NOTE") {
    return (
      <Svg>
        <rect {...stroke} x="3.5" y="6" width="17" height="12" rx="2" />
        <path {...stroke} d="M3.5 10h17" />
      </Svg>
    );
  }
  if (eventType === "CREDIT_NOTE") {
    return (
      <Svg>
        <path {...stroke} d="M7 4.5h7l3.5 3.5V19.5H7v-15Z" />
        <path {...stroke} d="M14 4.5V8h3.5M9.5 13h5" />
      </Svg>
    );
  }
  if (eventType === "OPENING") {
    return (
      <Svg>
        <circle {...stroke} cx="12" cy="12" r="7" />
        <path {...stroke} d="M12 9v3.5l2.5 1.5" />
      </Svg>
    );
  }
  return (
    <Svg>
      <path {...stroke} d="M7 4.5h7l3.5 3.5V19.5H7v-15Z" />
      <path {...stroke} d="M14 4.5V8h3.5M9.5 12h5M9.5 15h3.5" />
    </Svg>
  );
}

export function BellIcon() {
  return (
    <svg viewBox="0 0 24 24" width="20" height="20" aria-hidden="true" fill="none">
      <path d="M6 9.5a6 6 0 0 1 12 0c0 4.2 1.6 6 2.5 6.8H3.5C4.4 15.5 6 13.7 6 9.5Z" {...stroke} />
      <path d="M10 19.5a2.1 2.1 0 0 0 4 0" {...stroke} />
    </svg>
  );
}

export function LedgerMark() {
  return (
    <svg viewBox="0 0 24 24" width="18" height="18" aria-hidden="true" fill="none">
      <path
        d="M6 4.5h9.2A2.3 2.3 0 0 1 17.5 6.8V19.5H8.2A2.2 2.2 0 0 1 6 17.3V4.5Z"
        stroke="currentColor"
        strokeWidth="1.75"
      />
      <path d="M6 17.2h11.5M9 8.5h5.5M9 11.5h5.5" stroke="currentColor" strokeWidth="1.75" strokeLinecap="round" />
    </svg>
  );
}

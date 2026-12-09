import type { ReactNode } from "react";

type IconProps = { className?: string };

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

export function NavIcon({ id }: { id: string }) {
  switch (id) {
    case "overview":
      return (
        <Svg>
          <path {...stroke} d="M4 10.5 12 4l8 6.5V20a1 1 0 0 1-1 1h-5v-6H10v6H5a1 1 0 0 1-1-1v-9.5Z" />
        </Svg>
      );
    case "ledgers":
      return (
        <Svg>
          <path {...stroke} d="M6 4.5h9.5A2.5 2.5 0 0 1 18 7v12.5H8.5A2.5 2.5 0 0 1 6 17V4.5Z" />
          <path {...stroke} d="M6 17h12M9 8h6M9 11.5h6" />
        </Svg>
      );
    case "new-entry":
      return (
        <Svg>
          <path {...stroke} d="M12 5v14M5 12h14" />
        </Svg>
      );
    case "activity":
      return (
        <Svg>
          <path {...stroke} d="M4 16.5 9 11l3.5 3.5L20 7" />
          <path {...stroke} d="M15 7h5v5" />
        </Svg>
      );
    case "reports":
      return (
        <Svg>
          <path {...stroke} d="M5 19V5h10l4 4v10H5Z" />
          <path {...stroke} d="M15 5v4h4M8 13h8M8 16.5h5" />
        </Svg>
      );
    case "admin":
      return (
        <Svg>
          <path {...stroke} d="M12 4.5 18.5 7v5.2c0 3.4-2.4 5.7-6.5 7.3-4.1-1.6-6.5-3.9-6.5-7.3V7L12 4.5Z" />
        </Svg>
      );
    case "settings":
      return (
        <Svg>
          <circle {...stroke} cx="12" cy="12" r="3" />
          <path
            {...stroke}
            d="M12 4.5v1.8M12 17.7V19.5M4.5 12h1.8M17.7 12h1.8M6.7 6.7l1.3 1.3M16 16l1.3 1.3M17.3 6.7 16 8M8 16l-1.3 1.3"
          />
        </Svg>
      );
    default:
      return null;
  }
}

export function MetricIcon({ name }: { name: "receivable" | "payable" | "net" | "entries" }) {
  if (name === "receivable") {
    return (
      <Svg>
        <path {...stroke} d="M12 5v10M8 11l4 4 4-4" />
        <path {...stroke} d="M5 19h14" />
      </Svg>
    );
  }
  if (name === "payable") {
    return (
      <Svg>
        <path {...stroke} d="M12 19V9M8 13l4-4 4 4" />
        <path {...stroke} d="M5 5h14" />
      </Svg>
    );
  }
  if (name === "net") {
    return (
      <Svg>
        <path {...stroke} d="M12 4v16M8 8h6.5a2.5 2.5 0 0 1 0 5H9.5a2.5 2.5 0 0 0 0 5H17" />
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

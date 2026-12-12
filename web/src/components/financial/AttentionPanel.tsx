import Link from "next/link";
import { progressSummary, type Submission } from "@/lib/approvals/types";
import type { LedgerSummary } from "@/lib/financial/types";
import { formatDateOnly } from "@/lib/dates";
import { paiseToBigInt } from "@/lib/money";
import { MoneyText } from "./MoneyText";
import styles from "./Overview.module.css";

export type ApprovalsLoad = { status: "loading" } | { status: "hidden" } | { status: "error"; message: string } | { status: "ready"; data: Submission[] };

type Props = {
  approvals: ApprovalsLoad;
  ledgers: LedgerSummary[] | null;
  ledgersLoading: boolean;
};

/**
 * Things a person should act on: entries waiting for their approval, entries sent back to them,
 * their own entries still waiting, and ledgers whose balance has flipped (an advance or overpayment).
 */
export function AttentionPanel({ approvals, ledgers, ledgersLoading }: Props) {
  const submissions = approvals.status === "ready" ? approvals.data : [];
  const toApprove = submissions.filter(
    (row) => row.status === "PENDING" && (row.viewer.canApprove || row.viewer.canReject || row.viewer.canReview),
  );
  const sentBack = submissions.filter((row) => row.status === "CHANGES_REQUESTED" && row.viewer.canResubmit);
  const waitingOnOthers = submissions.filter(
    (row) => row.status === "PENDING" && !toApprove.includes(row) && row.viewer.canWithdraw,
  );
  const flipped = (ledgers ?? []).filter((ledger) => ledger.direction && paiseToBigInt(ledger.balancePaise) < BigInt(0));
  const loading = approvals.status === "loading" || ledgersLoading;
  const total = toApprove.length + sentBack.length + waitingOnOthers.length + flipped.length;

  return (
    <section className={styles.panel} aria-labelledby="attention-heading">
      <div className={styles.panelHead}>
        <h2 id="attention-heading" className={styles.panelTitle}>
          Needs attention
        </h2>
        {!loading && total > 0 ? <span className={styles.countBadge}>{total}</span> : null}
      </div>

      {loading ? <div className={styles.skeletonBlock} aria-busy="true" aria-label="Loading items that need attention" /> : null}
      {approvals.status === "error" ? (
        <p className={styles.inlineError} role="alert">
          {approvals.message}
        </p>
      ) : null}

      {!loading && total === 0 ? (
        <div className={styles.allClear}>
          <span className={styles.allClearIcon} aria-hidden="true">
            ✓
          </span>
          <p>All clear</p>
          <span>No approvals waiting and no ledger balances that need a look.</span>
        </div>
      ) : null}

      {!loading && total > 0 ? (
        <div className={styles.attentionGroups}>
          {toApprove.length > 0 ? (
            <AttentionGroup
              tone="action"
              title={`${toApprove.length} ${toApprove.length === 1 ? "entry" : "entries"} waiting for your approval`}
              href="/approvals"
              cta="Review"
            >
              {toApprove.slice(0, 3).map((row) => (
                <SubmissionRow key={row.id} submission={row} detail={progressSummary(row)} />
              ))}
            </AttentionGroup>
          ) : null}

          {sentBack.length > 0 ? (
            <AttentionGroup
              tone="warn"
              title={`${sentBack.length} sent back to you for changes`}
              href="/approvals"
              cta="Fix"
            >
              {sentBack.slice(0, 3).map((row) => (
                <SubmissionRow key={row.id} submission={row} detail={row.decidedByDisplayName ? `Sent back by ${row.decidedByDisplayName}` : "Edit and send it again"} />
              ))}
            </AttentionGroup>
          ) : null}

          {waitingOnOthers.length > 0 ? (
            <AttentionGroup
              tone="info"
              title={`${waitingOnOthers.length} of your ${waitingOnOthers.length === 1 ? "entry is" : "entries are"} awaiting approval`}
              href="/approvals"
              cta="Track"
            >
              {waitingOnOthers.slice(0, 2).map((row) => (
                <SubmissionRow key={row.id} submission={row} detail={progressSummary(row)} />
              ))}
            </AttentionGroup>
          ) : null}

          {flipped.length > 0 ? (
            <AttentionGroup
              tone="warn"
              title={`${flipped.length} ${flipped.length === 1 ? "ledger has" : "ledgers have"} a reversed balance`}
              href="/ledgers"
              cta="Ledgers"
            >
              {flipped.slice(0, 3).map((ledger) => (
                <li key={ledger.id} className={styles.attentionRow}>
                  <div>
                    <Link href={`/ledgers/${ledger.id}`} className={styles.rowLink}>
                      {ledger.displayName}
                    </Link>
                    <span className={styles.rowMeta}>
                      {ledger.direction === "RECEIVABLE" ? "Customer paid in advance" : "Supplier overpaid"}
                    </span>
                  </div>
                  <span className={styles.rowAmount}>
                    <MoneyText paise={ledger.balancePaise} />
                  </span>
                </li>
              ))}
            </AttentionGroup>
          ) : null}
        </div>
      ) : null}
    </section>
  );
}

function AttentionGroup({
  tone,
  title,
  href,
  cta,
  children,
}: {
  tone: "action" | "warn" | "info";
  title: string;
  href: string;
  cta: string;
  children: React.ReactNode;
}) {
  const toneClass = tone === "action" ? styles.toneAction : tone === "warn" ? styles.toneWarn : styles.toneInfo;
  return (
    <div className={`${styles.attentionGroup} ${toneClass}`}>
      <div className={styles.attentionGroupHead}>
        <p>{title}</p>
        <Link href={href} className={styles.ctaLink}>
          {cta} →
        </Link>
      </div>
      <ul className={styles.attentionRows}>{children}</ul>
    </div>
  );
}

function SubmissionRow({ submission, detail }: { submission: Submission; detail: string }) {
  const who = submission.submittedByDisplayName ?? "Someone";
  return (
    <li className={styles.attentionRow}>
      <div>
        <Link href={`/ledgers/${submission.ledgerId}`} className={styles.rowLink}>
          {submission.description}
        </Link>
        <span className={styles.rowMeta}>
          {submission.ledgerName} · {who} · {formatDateOnly(submission.entryDate)}
        </span>
        {detail ? <span className={styles.rowMeta}>{detail}</span> : null}
      </div>
      <span className={styles.rowAmount}>
        <MoneyText paise={String(submission.amountPaise)} />
      </span>
    </li>
  );
}

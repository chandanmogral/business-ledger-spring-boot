import { ACTIVITY_LABELS, type SubmissionActivity } from "@/lib/approvals/types";
import styles from "./Approvals.module.css";

function formatWhen(iso: string): string {
  const date = new Date(iso);
  return Number.isNaN(date.getTime())
    ? ""
    : date.toLocaleString("en-IN", { day: "numeric", month: "short", year: "numeric", hour: "numeric", minute: "2-digit" });
}

const ICONS: Record<SubmissionActivity["kind"], string> = {
  SUBMITTED: "↗",
  REVIEWED: "✓",
  CHANGES_REQUESTED: "↩",
  RESUBMITTED: "✎",
  APPROVED: "✓",
  REJECTED: "✕",
  WITHDRAWN: "⨯",
};

type Props = {
  steps: SubmissionActivity[];
  /** Tag each step with its version once the entry has been resent. */
  showVersions?: boolean;
};

/** A submission's history: who did what and when, what a resend changed, and any comment. */
export function ApprovalTimeline({ steps, showVersions = false }: Props) {
  if (steps.length === 0) {
    return <p className={styles.note}>No activity yet.</p>;
  }
  return (
    <ol className={styles.timeline}>
      {steps.map((step, index) => {
        const changes = step.changeSummary ? step.changeSummary.split("; ") : [];
        return (
          <li key={`${step.kind}-${step.userId}-${step.at}-${index}`} className={styles.timelineItem} data-kind={step.kind}>
            <span className={styles.timelineDot} aria-hidden="true">
              {ICONS[step.kind]}
            </span>
            <div className={styles.timelineBody}>
              <p className={styles.timelineTitle}>
                <strong>{step.displayName ?? "Someone"}</strong> {ACTIVITY_LABELS[step.kind]}
              </p>
              <p className={styles.timelineMeta}>
                <time dateTime={step.at}>{formatWhen(step.at)}</time>
                {showVersions ? <span className={styles.versionTag}>v{step.revision}</span> : null}
              </p>
              {changes.length > 0 ? (
                <div className={styles.timelineChanges}>
                  <span className={styles.timelineMeta}>Changed</span>
                  <ul>
                    {changes.map((change) => (
                      <li key={change}>{change}</li>
                    ))}
                  </ul>
                </div>
              ) : null}
              {step.note ? <blockquote className={styles.timelineNote}>{step.note}</blockquote> : null}
            </div>
          </li>
        );
      })}
    </ol>
  );
}

import styles from "./PhasePlaceholder.module.css";

export function PhasePlaceholder({
  title,
  detail,
}: {
  title: string;
  detail: string;
}) {
  return (
    <section className={styles.card} aria-labelledby="phase-placeholder-title">
      <h1 id="phase-placeholder-title" className={styles.title}>
        {title}
      </h1>
      <p className={styles.detail}>{detail}</p>
      <p className={styles.note} role="status">
        This area is reserved for a later release. No financial data or actions are available here yet.
      </p>
    </section>
  );
}
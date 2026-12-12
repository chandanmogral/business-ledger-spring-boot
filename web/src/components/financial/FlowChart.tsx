"use client";

import { useEffect, useRef, useState } from "react";
import {
  compactInr,
  niceCeil,
  paiseToRupeeNumber,
  percentOf,
  type FlowBucket,
  type FlowSeries,
} from "@/lib/financial/flow-series";
import { formatInrFromPaise } from "@/lib/money";
import styles from "./Overview.module.css";

type Mode = "cash" | "billing";

const MODE_COPY: Record<
  Mode,
  {
    up: { key: "collected" | "invoiced"; label: string; hint: string };
    down: { key: "paid" | "billed"; label: string; hint: string };
    net: string;
    caption: string;
  }
> = {
  cash: {
    up: { key: "collected", label: "Money in", hint: "Receipts from customers" },
    down: { key: "paid", label: "Money out", hint: "Payments to suppliers" },
    net: "Net cash flow",
    caption: "Receipts collected against payments made.",
  },
  billing: {
    up: { key: "invoiced", label: "Invoiced", hint: "Invoices raised to customers" },
    down: { key: "billed", label: "Bills received", hint: "Bills from suppliers" },
    net: "Net billed",
    caption: "Invoices raised against supplier bills received.",
  },
};

const HEIGHT = 240;
const MARGIN = { top: 12, right: 12, bottom: 28, left: 56 };

export function FlowChart({ series }: { series: FlowSeries }) {
  const [mode, setMode] = useState<Mode>("cash");
  const [hover, setHover] = useState<number | null>(null);
  const wrapRef = useRef<HTMLDivElement>(null);
  const [width, setWidth] = useState(640);

  useEffect(() => {
    const node = wrapRef.current;
    if (!node) return;
    const observer = new ResizeObserver(([item]) => setWidth(Math.max(280, Math.floor(item.contentRect.width))));
    observer.observe(node);
    return () => observer.disconnect();
  }, []);

  const copy = MODE_COPY[mode];
  const { totals, buckets } = series;
  const upTotal = totals[copy.up.key];
  const downTotal = totals[copy.down.key];
  const netTotal = upTotal - downTotal;
  const hasData = upTotal > BigInt(0) || downTotal > BigInt(0);

  const ups = buckets.map((b) => paiseToRupeeNumber(b[copy.up.key]));
  const downs = buckets.map((b) => paiseToRupeeNumber(b[copy.down.key]));
  const running = runningTotals(ups, downs);
  // The running total shares the rupee axis, so the scale covers it too.
  const rawUp = Math.max(0, ...ups, ...running);
  const rawDown = Math.max(0, ...downs, ...running.map((value) => -value));
  // One even step for both sides (about four gridlines in all); each side gets at least one step,
  // so the zero line never sits on the edge.
  const step = niceCeil(Math.max(rawUp + rawDown, 1) / 4);
  const maxUp = Math.max(1, Math.ceil(rawUp / step)) * step;
  const maxDown = Math.max(1, Math.ceil(rawDown / step)) * step;

  const plotW = width - MARGIN.left - MARGIN.right;
  const plotH = HEIGHT - MARGIN.top - MARGIN.bottom;
  const y = (value: number) => MARGIN.top + ((maxUp - value) / (maxUp + maxDown)) * plotH;
  const zeroY = y(0);
  const band = plotW / Math.max(1, buckets.length);
  const barW = Math.max(3, Math.min(26, band * 0.62));
  const cx = (index: number) => MARGIN.left + band * index + band / 2;

  const ticks: number[] = [];
  for (let tick = maxUp; tick >= -maxDown - step / 2; tick -= step) ticks.push(Math.round(tick * 100) / 100);
  const labelEvery = Math.max(1, Math.ceil(buckets.length / Math.max(2, Math.floor(plotW / 64))));

  const netPoints = running.map((value, index) => ({ x: cx(index), y: y(value), value }));
  const netPath = netPoints.map((p, i) => `${i === 0 ? "M" : "L"}${p.x.toFixed(1)},${p.y.toFixed(1)}`).join(" ");

  const hovered = hover != null ? buckets[hover] : null;
  const rate = mode === "cash" ? percentOf(totals.collected, totals.invoiced) : null;
  const granularityWord = series.granularity === "day" ? "Daily" : series.granularity === "week" ? "Weekly" : "Monthly";

  return (
    <div className={styles.flow}>
      <div className={styles.flowHeader}>
        <div className={styles.segmented} role="tablist" aria-label="Chart view">
          {(["cash", "billing"] as Mode[]).map((value) => (
            <button
              key={value}
              type="button"
              role="tab"
              aria-selected={mode === value}
              className={mode === value ? styles.segmentActive : styles.segment}
              onClick={() => setMode(value)}
            >
              {value === "cash" ? "Cash flow" : "Billing"}
            </button>
          ))}
        </div>
        <span className={styles.flowGranularity}>{granularityWord} totals</span>
      </div>

      <dl className={styles.flowStats}>
        <div>
          <dt>
            <i className={styles.swatchIn} aria-hidden="true" /> {copy.up.label}
          </dt>
          <dd>{formatInrFromPaise(upTotal.toString())}</dd>
          <span>{copy.up.hint}</span>
        </div>
        <div>
          <dt>
            <i className={styles.swatchOut} aria-hidden="true" /> {copy.down.label}
          </dt>
          <dd>{formatInrFromPaise(downTotal.toString())}</dd>
          <span>{copy.down.hint}</span>
        </div>
        <div>
          <dt>
            <i className={styles.swatchNet} aria-hidden="true" /> {copy.net}
          </dt>
          <dd className={netTotal < BigInt(0) ? styles.negative : netTotal > BigInt(0) ? styles.positive : undefined}>
            {netTotal < BigInt(0) ? "−" : netTotal > BigInt(0) ? "+" : ""}
            {formatInrFromPaise((netTotal < BigInt(0) ? -netTotal : netTotal).toString())}
          </dd>
          <span>
            {rate != null ? `Collected ${rate}% of the amount invoiced` : "Running total shown as a line"}
          </span>
        </div>
      </dl>

      <div ref={wrapRef} className={styles.flowPlot} onMouseLeave={() => setHover(null)}>
        {!hasData ? (
          <div className={styles.flowEmpty}>
            <p>No {mode === "cash" ? "receipts or payments" : "invoices or bills"} in this period.</p>
            <span>Try a longer date range{mode === "cash" ? " or switch to Billing" : " or switch to Cash flow"}.</span>
          </div>
        ) : null}
        <svg
          width={width}
          height={HEIGHT}
          role="img"
          aria-label={`${copy.net}: ${copy.up.label} ${formatInrFromPaise(upTotal.toString())}, ${copy.down.label} ${formatInrFromPaise(downTotal.toString())}.`}
          className={hasData ? undefined : styles.flowSvgMuted}
        >
          {ticks.map((tick) => (
            <g key={tick}>
              <line
                x1={MARGIN.left}
                x2={width - MARGIN.right}
                y1={y(tick)}
                y2={y(tick)}
                className={tick === 0 ? styles.axisZero : styles.gridLine}
              />
              <text x={MARGIN.left - 8} y={y(tick)} className={styles.axisLabel} textAnchor="end" dominantBaseline="middle">
                {tick === 0 ? "₹0" : compactInr(tick)}
              </text>
            </g>
          ))}

          {hover != null ? (
            <rect x={cx(hover) - band / 2} y={MARGIN.top} width={band} height={plotH} className={styles.hoverBand} />
          ) : null}

          {buckets.map((bucket, index) => {
            const upH = zeroY - y(ups[index]);
            const downH = y(-downs[index]) - zeroY;
            const x = cx(index) - barW / 2;
            const dim = hover != null && hover !== index;
            return (
              <g key={bucket.key} opacity={dim ? 0.45 : 1}>
                {upH > 0.5 ? <path d={roundedBar(x, zeroY - 1, barW, Math.max(2, upH - 1), "up")} className={styles.barIn} /> : null}
                {downH > 0.5 ? <path d={roundedBar(x, zeroY + 1, barW, Math.max(2, downH - 1), "down")} className={styles.barOut} /> : null}
              </g>
            );
          })}

          {buckets.length > 1 ? <path d={netPath} className={styles.netLine} /> : null}
          {buckets.length > 0 ? (
            <circle
              cx={netPoints[hover ?? netPoints.length - 1].x}
              cy={netPoints[hover ?? netPoints.length - 1].y}
              r={4.5}
              className={styles.netDot}
            />
          ) : null}

          {buckets.map((bucket, index) =>
            index % labelEvery === 0 ? (
              <text key={bucket.key} x={cx(index)} y={HEIGHT - 8} className={styles.axisLabel} textAnchor="middle">
                {bucket.label}
              </text>
            ) : null,
          )}

          {buckets.map((bucket, index) => (
            <rect
              key={bucket.key}
              x={cx(index) - band / 2}
              y={MARGIN.top}
              width={band}
              height={plotH}
              fill="transparent"
              onMouseEnter={() => setHover(index)}
              onFocus={() => setHover(index)}
            />
          ))}
        </svg>

        {hovered && hover != null ? (
          <Tooltip
            bucket={hovered}
            left={cx(hover)}
            width={width}
            mode={mode}
            unit={series.granularity}
            running={netPoints[hover].value}
          />
        ) : null}
      </div>

      <div className={styles.flowFooter}>
        <span className={styles.legendItem}>
          <i className={styles.swatchIn} aria-hidden="true" /> {copy.up.label} (above zero)
        </span>
        <span className={styles.legendItem}>
          <i className={styles.swatchOut} aria-hidden="true" /> {copy.down.label} (below zero)
        </span>
        <span className={styles.legendItem}>
          <i className={styles.swatchNetLine} aria-hidden="true" /> Running {copy.net.toLowerCase()}
        </span>
      </div>
      <p className={styles.flowNote}>
        {copy.caption} Openings, transfers and reversals are left out
        {totals.adjustments > 0 ? `; ${totals.adjustments} credit/debit note${totals.adjustments === 1 ? "" : "s"} not plotted` : ""}.
      </p>

      <details className={styles.flowTable}>
        <summary>Show as table</summary>
        <table>
          <thead>
            <tr>
              <th scope="col">Period</th>
              <th scope="col">{copy.up.label}</th>
              <th scope="col">{copy.down.label}</th>
              <th scope="col">Net</th>
            </tr>
          </thead>
          <tbody>
            {buckets
              .filter((b) => b[copy.up.key] > BigInt(0) || b[copy.down.key] > BigInt(0))
              .map((b) => (
                <tr key={b.key}>
                  <th scope="row">{b.longLabel}</th>
                  <td>{formatInrFromPaise(b[copy.up.key].toString())}</td>
                  <td>{formatInrFromPaise(b[copy.down.key].toString())}</td>
                  <td>{signed(b[copy.up.key] - b[copy.down.key])}</td>
                </tr>
              ))}
          </tbody>
        </table>
      </details>
    </div>
  );
}

function Tooltip({
  bucket,
  left,
  width,
  mode,
  unit,
  running,
}: {
  bucket: FlowBucket;
  left: number;
  width: number;
  mode: Mode;
  unit: FlowSeries["granularity"];
  running: number;
}) {
  const copy = MODE_COPY[mode];
  const up = bucket[copy.up.key];
  const down = bucket[copy.down.key];
  const flip = left > width * 0.6;
  return (
    <div
      className={styles.tooltip}
      style={flip ? { right: width - left + 12 } : { left: left + 12 }}
      role="status"
      aria-live="polite"
    >
      <p className={styles.tooltipTitle}>{bucket.longLabel}</p>
      <p>
        <i className={styles.swatchIn} aria-hidden="true" /> {copy.up.label}
        <strong>{formatInrFromPaise(up.toString())}</strong>
      </p>
      <p>
        <i className={styles.swatchOut} aria-hidden="true" /> {copy.down.label}
        <strong>{formatInrFromPaise(down.toString())}</strong>
      </p>
      <p className={styles.tooltipNet}>
        Net this {unit}
        <strong>{signed(up - down)}</strong>
      </p>
      <p className={styles.tooltipMuted}>
        Running total <strong>{running < 0 ? "−" : running > 0 ? "+" : ""}{compactInr(Math.abs(running))}</strong>
      </p>
      <p className={styles.tooltipMuted}>
        {bucket.entryCount} {bucket.entryCount === 1 ? "entry" : "entries"}
      </p>
    </div>
  );
}

function runningTotals(ups: number[], downs: number[]): number[] {
  const out: number[] = [];
  for (let i = 0; i < ups.length; i += 1) {
    out.push((out[i - 1] ?? 0) + ups[i] - downs[i]);
  }
  return out;
}

function signed(value: bigint): string {
  if (value === BigInt(0)) return formatInrFromPaise("0");
  return `${value < BigInt(0) ? "−" : "+"}${formatInrFromPaise((value < BigInt(0) ? -value : value).toString())}`;
}

/** A bar with 4px rounded corners on its data end and a square end on the zero line. */
function roundedBar(x: number, baseY: number, w: number, h: number, dir: "up" | "down"): string {
  const r = Math.min(4, w / 2, h);
  if (dir === "up") {
    const top = baseY - h;
    return `M${x},${baseY} V${top + r} Q${x},${top} ${x + r},${top} H${x + w - r} Q${x + w},${top} ${x + w},${top + r} V${baseY} Z`;
  }
  const bottom = baseY + h;
  return `M${x},${baseY} V${bottom - r} Q${x},${bottom} ${x + r},${bottom} H${x + w - r} Q${x + w},${bottom} ${x + w},${bottom - r} V${baseY} Z`;
}

import "server-only";
import { Pool } from "pg";
import { getBffServerConfig } from "./env";

let pool: Pool | null = null;

export function getDbPool(): Pool {
  if (!pool) {
    const config = getBffServerConfig();
    pool = new Pool({
      connectionString: config.databaseUrl,
      max: 10,
      idleTimeoutMillis: 30_000,
      connectionTimeoutMillis: 10_000,
    });
  }
  return pool;
}
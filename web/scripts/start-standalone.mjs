/**
 * Start the Next.js standalone server produced by `next build` with `output: "standalone"`.
 * Copies `public/` and `.next/static` into the traced output (same layout as the Docker image).
 */
import { spawn } from "node:child_process";
import { cpSync, existsSync } from "node:fs";
import { dirname, join } from "node:path";
import { fileURLToPath } from "node:url";

const webRoot = join(dirname(fileURLToPath(import.meta.url)), "..");
const standaloneDir = join(webRoot, ".next", "standalone");
const serverJs = join(standaloneDir, "server.js");

if (!existsSync(serverJs)) {
  console.error(
    "Standalone server not found. Run `npm run build` first (requires output: 'standalone' in next.config).",
  );
  process.exit(1);
}

cpSync(join(webRoot, "public"), join(standaloneDir, "public"), {
  recursive: true,
  force: true,
});
cpSync(join(webRoot, ".next", "static"), join(standaloneDir, ".next", "static"), {
  recursive: true,
  force: true,
});

const port = process.env.PORT ?? "3000";
/** Do not use process.env.HOSTNAME — Docker sets it to the container hostname. */
const bindHost = process.env.BIND_HOST ?? "0.0.0.0";

const child = spawn(process.execPath, [serverJs], {
  cwd: standaloneDir,
  stdio: "inherit",
  env: {
    ...process.env,
    NODE_ENV: "production",
    PORT: port,
    HOSTNAME: bindHost,
  },
});

child.on("exit", (code, signal) => {
  if (signal) {
    process.kill(process.pid, signal);
    return;
  }
  process.exit(code ?? 0);
});
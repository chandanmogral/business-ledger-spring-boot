import { NextResponse } from "next/server";

/** Local/Compose health probe — no auth, no backend calls, no secrets. */
export function GET() {
  return NextResponse.json({ status: "ok" });
}
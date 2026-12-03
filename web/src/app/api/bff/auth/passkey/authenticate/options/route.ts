import { NextResponse } from "next/server";
import { assertBrowserOrigin } from "@/lib/server/http/bff-route";
import { springPasskeyAuthenticateOptions } from "@/lib/server/spring-api";

export async function POST(request: Request) {
  const origin = assertBrowserOrigin(request);
  if (origin instanceof NextResponse) {
    return origin;
  }
  try {
    const options = await springPasskeyAuthenticateOptions(origin);
    return NextResponse.json(options);
  } catch {
    return NextResponse.json({ error: "Authentication failed" }, { status: 401 });
  }
}
import { NextResponse } from "next/server";
import { assertBrowserOrigin, readJsonBody } from "@/lib/server/http/bff-route";
import { springInvitationOnboardOptions } from "@/lib/server/spring-api";

type Body = { label?: string };

export async function POST(request: Request) {
  const origin = assertBrowserOrigin(request);
  if (origin instanceof NextResponse) {
    return origin;
  }
  const invitationToken = request.headers.get("x-invitation-token");
  if (!invitationToken?.trim()) {
    return NextResponse.json({ error: "Invalid invitation" }, { status: 400 });
  }
  let body: Body = {};
  try {
    body = (await readJsonBody(request)) as Body;
  } catch {
    return NextResponse.json({ error: "Invalid request" }, { status: 400 });
  }
  try {
    const options = await springInvitationOnboardOptions(origin, invitationToken.trim(), body.label);
    return NextResponse.json(options, {
      headers: {
        "Cache-Control": "no-store",
        "Referrer-Policy": "no-referrer",
      },
    });
  } catch {
    return NextResponse.json({ error: "Invalid invitation" }, { status: 401 });
  }
}
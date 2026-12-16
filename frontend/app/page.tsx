import { cookies } from "next/headers";
import { redirect } from "next/navigation";

// Session presence decides the initial destination, so never prerender this route.
export const dynamic = "force-dynamic";

export default async function HomePage() {
  const cookieStore = await cookies();
  redirect(cookieStore.has("nexora_session") ? "/app" : "/login");
}

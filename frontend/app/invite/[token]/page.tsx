import type { Metadata } from "next";
import { InviteView } from "@/features/auth/invite-view";

export const metadata: Metadata = { title: "Organization invitation" };

export default function InvitePage() {
  return <InviteView />;
}

import { AppShell } from "@/components/layout/app-shell";

// Dashboard routes depend on the signed-in session and must never be statically prerendered.
export const dynamic = "force-dynamic";

export default function AppLayout({ children }: { children: React.ReactNode }) {
  return <AppShell>{children}</AppShell>;
}

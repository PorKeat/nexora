import Link from "next/link";
import { ArrowLeft } from "lucide-react";
import { Button } from "@/components/ui/button";
import { Logo } from "@/components/logo";

export default function NotFound() {
  return (
    <div className="flex min-h-screen flex-col items-center justify-center bg-background px-6 text-center">
      <Logo href="/login" />
      <p className="mt-8 font-mono text-xs text-muted-foreground">404</p>
      <h1 className="mt-2 text-2xl font-semibold tracking-tight">Page not found</h1>
      <p className="mt-2 max-w-md text-[13px] text-muted-foreground">
        The page may have been moved, or you may not have access to it. Check the address or head back to your workspace.
      </p>
      <Button asChild className="mt-6">
        <Link href="/app"><ArrowLeft /> Back to overview</Link>
      </Button>
    </div>
  );
}

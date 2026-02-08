import Link from "next/link";
import { ArrowLeft } from "lucide-react";
import { Button } from "@/components/ui/button";
import { Logo } from "@/components/logo";

export default function NotFound() {
  return (
    <div className="flex min-h-screen flex-col items-center justify-center bg-background px-6 text-center">
      <Logo />
      <p className="mt-10 font-mono text-xs font-semibold uppercase tracking-[0.2em] text-primary">404</p>
      <h1 className="mt-3 text-2xl font-semibold tracking-tight sm:text-3xl">This page doesn&apos;t exist</h1>
      <p className="mt-2 max-w-md text-sm text-muted-foreground">
        The page may have been moved, or you may not have access to it. Check the address or head back to your workspace.
      </p>
      <Button asChild className="mt-6">
        <Link href="/app"><ArrowLeft /> Back to dashboard</Link>
      </Button>
    </div>
  );
}

import { ShieldAlert } from "lucide-react";
import Link from "next/link";
import { Button } from "@/components/ui/button";

export function AdminRequired({ title = "Administrator access required" }: { title?: string }) {
  return (
    <div className="flex flex-col items-center justify-center rounded-lg border border-dashed bg-card/50 px-6 py-16 text-center">
      <div className="mb-4 flex h-11 w-11 items-center justify-center rounded-lg border bg-background text-muted-foreground shadow-sm">
        <ShieldAlert className="h-5 w-5" aria-hidden />
      </div>
      <h2 className="text-sm font-semibold">{title}</h2>
      <p className="mt-1.5 max-w-md text-sm text-muted-foreground">
        This area is available to organization owners and admins. Ask an administrator if you need access or a report from this page.
      </p>
      <Button asChild variant="outline" size="sm" className="mt-5">
        <Link href="/app">Back to overview</Link>
      </Button>
    </div>
  );
}

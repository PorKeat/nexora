import Link from "next/link";
import { cn } from "@/lib/utils";

export function LogoMark({ className }: { className?: string }) {
  return (
    // The ribbon mark is a transparent PNG with no background tile or container.
    <img
      src="/brand/nexora-mark.png"
      alt=""
      aria-hidden
      width={32}
      height={32}
      className={cn("inline-block h-7 w-7 shrink-0 object-contain", className)}
    />
  );
}

export function Logo({ href = "/", className, compact = false }: { href?: string; className?: string; compact?: boolean }) {
  return (
    <Link
      href={href}
      className={cn(
        "inline-flex items-center gap-2 rounded-md focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ring",
        className,
      )}
    >
      <LogoMark />
      {!compact ? <span className="text-[15px] font-semibold tracking-tight">Nexora</span> : null}
    </Link>
  );
}

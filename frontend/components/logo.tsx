import Link from "next/link";
import { cn } from "@/lib/utils";

export function LogoMark({ className }: { className?: string }) {
  return (
    <span
      aria-hidden
      className={cn(
        "inline-flex h-7 w-7 shrink-0 overflow-hidden rounded-[7px] bg-[#070707] ring-1 ring-white/10",
        className,
      )}
    >
      <img src="/brand/nexora-mark.png" alt="" width={28} height={28} className="h-full w-full object-cover" />
    </span>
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

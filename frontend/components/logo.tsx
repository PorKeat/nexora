import Link from "next/link";
import { cn } from "@/lib/utils";

export function LogoMark({ className }: { className?: string }) {
  return (
    <span
      aria-hidden
      className={cn(
        "inline-flex h-8 w-8 shrink-0 overflow-hidden rounded-[9px] bg-[#040404] shadow-[0_0_0_1px_rgba(255,255,255,0.09),0_6px_18px_-8px_rgba(249,115,22,0.65)]",
        className,
      )}
    >
      <img src="/brand/nexora-mark.png" alt="" width={32} height={32} className="h-full w-full object-cover" />
    </span>
  );
}

export function Logo({ href = "/", className, compact = false }: { href?: string; className?: string; compact?: boolean }) {
  return (
    <Link href={href} className={cn("inline-flex items-center gap-2.5 rounded-md focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ring", className)}>
      <LogoMark />
      {!compact ? <span className="text-[16px] font-semibold tracking-tight">Nexora</span> : null}
    </Link>
  );
}

export function BrandHeroImage({ className }: { className?: string }) {
  return (
    <img
      src="/brand/nexora-hero.webp"
      alt="Nexora"
      width={1280}
      height={853}
      className={cn(
        "select-none rounded-2xl object-cover [mask-image:radial-gradient(ellipse_70%_66%_at_50%_50%,black_56%,transparent_100%)]",
        className,
      )}
    />
  );
}

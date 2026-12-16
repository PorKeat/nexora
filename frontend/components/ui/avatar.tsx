import { cn, initials } from "@/lib/utils";

export function Avatar({
  name,
  className,
  size = "md",
}: {
  name: string;
  className?: string;
  size?: "sm" | "md" | "lg";
}) {
  const sizes = { sm: "h-6 w-6 text-[9px]", md: "h-7 w-7 text-[10px]", lg: "h-9 w-9 text-[11px]" };
  return (
    <span
      aria-hidden
      className={cn(
        "inline-flex shrink-0 items-center justify-center rounded-full border border-border bg-secondary font-semibold text-secondary-foreground",
        sizes[size],
        className,
      )}
    >
      {initials(name || "?")}
    </span>
  );
}

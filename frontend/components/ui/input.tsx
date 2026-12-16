import * as React from "react";
import { cn } from "@/lib/utils";

const fieldBase =
  "w-full rounded-md border border-input bg-background text-[13px] text-foreground shadow-[0_1px_2px_0_rgb(0_0_0/0.04)] transition-[border-color,box-shadow,background-color] duration-150 placeholder:text-muted-foreground/60 hover:border-border focus-visible:border-ring focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ring/25 disabled:cursor-not-allowed disabled:border-border/70 disabled:bg-muted/40 disabled:opacity-65 read-only:bg-muted/30 aria-invalid:border-destructive aria-invalid:ring-destructive/20";

const Input = React.forwardRef<HTMLInputElement, React.InputHTMLAttributes<HTMLInputElement>>(
  ({ className, type, ...props }, ref) => (
    <input
      type={type}
      className={cn(
        fieldBase,
        "flex h-9 px-3 py-1 file:border-0 file:bg-transparent file:text-[13px] file:font-medium",
        className,
      )}
      ref={ref}
      {...props}
    />
  ),
);
Input.displayName = "Input";

const Textarea = React.forwardRef<HTMLTextAreaElement, React.TextareaHTMLAttributes<HTMLTextAreaElement>>(
  ({ className, ...props }, ref) => (
    <textarea
      className={cn(fieldBase, "flex min-h-[88px] resize-y px-3 py-2 leading-relaxed", className)}
      ref={ref}
      {...props}
    />
  ),
);
Textarea.displayName = "Textarea";

export { Input, Textarea };

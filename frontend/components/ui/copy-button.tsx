"use client";

import * as React from "react";
import { Check, Copy } from "lucide-react";
import { toast } from "sonner";
import { Button } from "@/components/ui/button";
import { copyToClipboard, cn } from "@/lib/utils";

export function CopyButton({
  value,
  label = "Copy",
  className,
  variant = "ghost",
  size = "icon-sm",
  toastLabel,
}: {
  value: string;
  label?: string;
  className?: string;
  variant?: "ghost" | "outline" | "secondary" | "default";
  size?: "icon-sm" | "sm" | "icon" | "default";
  toastLabel?: string;
}) {
  const [copied, setCopied] = React.useState(false);
  const timer = React.useRef<ReturnType<typeof setTimeout> | null>(null);

  React.useEffect(() => () => {
    if (timer.current) clearTimeout(timer.current);
  }, []);

  async function onCopy() {
    const ok = await copyToClipboard(value);
    if (!ok) {
      toast.error("Could not copy to clipboard");
      return;
    }
    setCopied(true);
    toast.success(toastLabel ?? "Copied to clipboard");
    if (timer.current) clearTimeout(timer.current);
    timer.current = setTimeout(() => setCopied(false), 1800);
  }

  return (
    <Button
      type="button"
      variant={variant}
      size={size}
      onClick={onCopy}
      aria-label={copied ? "Copied" : label}
      className={cn(className)}
    >
      {copied ? <Check className="text-success" /> : <Copy />}
      {size !== "icon-sm" && size !== "icon" ? <span>{copied ? "Copied" : label}</span> : null}
    </Button>
  );
}

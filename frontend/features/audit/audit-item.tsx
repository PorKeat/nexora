import * as React from "react";
import Link from "next/link";
import { ArrowUpRight } from "lucide-react";
import { Avatar } from "@/components/ui/avatar";
import { Badge, type BadgeProps } from "@/components/ui/badge";
import { auditMeta, describeAudit } from "@/lib/audit";
import { formatDate, formatRelative } from "@/lib/utils";
import type { AuditLog } from "@/types/api";

function toneVariant(tone: ReturnType<typeof auditMeta>["tone"]): BadgeProps["variant"] {
  switch (tone) {
    case "orange":
      return "orange";
    case "green":
      return "success";
    case "red":
      return "danger";
    case "amber":
      return "warning";
    case "blue":
      return "blue";
    default:
      return "neutral";
  }
}

export function AuditActionBadge({ action }: { action: string }) {
  const meta = auditMeta(action);
  return <Badge variant={toneVariant(meta.tone)}>{meta.label}</Badge>;
}

export function AuditItem({
  log,
  projectNames,
  environmentNames,
  href,
  showIp = false,
}: {
  log: AuditLog;
  projectNames?: Record<string, string>;
  environmentNames?: Record<string, string>;
  href?: string;
  showIp?: boolean;
}) {
  const actor = log.actorName || log.actorEmail || "System";
  const description = describeAudit(log, projectNames, environmentNames);
  const meta = auditMeta(log.action);
  return (
    <div className="flex items-start gap-3 py-3">
      <Avatar name={actor} size="sm" className="mt-0.5" />
      <div className="min-w-0 flex-1">
        <div className="flex flex-wrap items-center gap-x-2 gap-y-1">
          <span className="text-[13px] font-medium">{actor}</span>
          <Badge variant={toneVariant(meta.tone)}>{meta.label}</Badge>
          <span className="text-xs text-muted-foreground" title={formatDate(log.createdAt)}>{formatRelative(log.createdAt)}</span>
        </div>
        <p className="mt-0.5 break-words text-[13px] text-muted-foreground">{description}</p>
        {showIp && log.ipAddress ? <p className="mt-0.5 font-mono text-[11px] text-muted-foreground/70">{log.ipAddress}</p> : null}
      </div>
      {href ? (
        <Link href={href} className="mt-0.5 rounded p-1 text-muted-foreground hover:bg-accent hover:text-foreground" aria-label="Open resource">
          <ArrowUpRight className="h-3.5 w-3.5" />
        </Link>
      ) : null}
    </div>
  );
}
